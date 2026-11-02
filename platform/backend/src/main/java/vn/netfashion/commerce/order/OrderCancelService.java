package vn.netfashion.commerce.order;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import java.sql.Timestamp;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.netfashion.commerce.account.AccountService;
import vn.netfashion.commerce.auth.AuthPrincipal;
import vn.netfashion.commerce.auth.JwtService;
import vn.netfashion.commerce.common.ApiException;
import vn.netfashion.commerce.common.Maps;
import vn.netfashion.commerce.promotion.PromotionService;
import vn.netfashion.commerce.refund.RefundService;

@Service
public class OrderCancelService {
    private final JdbcClient jdbc;
    private final AccountService accounts;
    private final JwtService jwtService;
    private final ObjectMapper objectMapper;
    private final ObjectProvider<PromotionService> promotionProvider;
    private final ObjectProvider<RefundService> refundProvider;
    private final ObjectProvider<CacheManager> cacheManagerProvider;

    public OrderCancelService(
        JdbcClient jdbc,
        AccountService accounts,
        JwtService jwtService,
        ObjectMapper objectMapper
    ) {
        this(jdbc, accounts, jwtService, objectMapper, null, null, null);
    }

    @Autowired
    public OrderCancelService(
        JdbcClient jdbc,
        AccountService accounts,
        JwtService jwtService,
        ObjectMapper objectMapper,
        ObjectProvider<PromotionService> promotionProvider,
        ObjectProvider<RefundService> refundProvider,
        ObjectProvider<CacheManager> cacheManagerProvider
    ) {
        this.jdbc = jdbc;
        this.accounts = accounts;
        this.jwtService = jwtService;
        this.objectMapper = objectMapper;
        this.promotionProvider = promotionProvider;
        this.refundProvider = refundProvider;
        this.cacheManagerProvider = cacheManagerProvider;
    }

    @Transactional
    public Map<String, Object> requestCancel(
        String orderId,
        String reasonRaw,
        AuthPrincipal principal,
        String guestToken,
        String correlationId
    ) {
        String reason = reasonRaw == null ? "" : reasonRaw.trim();
        if (reason.length() < 3) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "REASON_REQUIRED", "Vui lòng nêu rõ lý do hủy đơn (tối thiểu 3 ký tự).");
        }

        OrderRow order = jdbc.sql("""
            select id,order_number,user_id,email,status,payment_status,fulfillment_status,grand_total_cents
            from customer_orders
            where id=:id
            for update
            """).param("id", orderId).query((rs, rowNum) -> new OrderRow(
                rs.getString("id"), rs.getString("order_number"), rs.getString("user_id"),
                rs.getString("email"), rs.getString("status"), rs.getString("payment_status"),
                rs.getString("fulfillment_status"), rs.getLong("grand_total_cents")
            )).optional().orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "ORDER_NOT_FOUND", "Không tìm thấy đơn hàng."));

        authorizeCustomer(order, principal, guestToken);

        if ("cancelled".equals(order.status())) {
            throw new ApiException(HttpStatus.CONFLICT, "ALREADY_CANCELLED", "Đơn hàng này đã được hủy trước đó.");
        }

        long shippedCount = jdbc.sql("""
            select count(*) from fulfillments
            where order_id=:oid and status in ('shipped','delivered','returned')
            """).param("oid", orderId).query(Long.class).single();

        if (shippedCount > 0 || Set.of("shipped", "delivered", "returned").contains(order.status())) {
            throw new ApiException(
                HttpStatus.CONFLICT,
                "CANCEL_NOT_ALLOWED_SHIPPED",
                "Đơn hàng đã bàn giao cho đơn vị vận chuyển hoặc đã giao. Vui lòng sử dụng quy trình đổi trả 30 ngày sau khi nhận hàng."
            );
        }

        long existingPending = jdbc.sql("""
            select count(*) from order_cancel_requests
            where order_id=:oid and status='pending_review'
            """).param("oid", orderId).query(Long.class).single();
        if (existingPending > 0) {
            throw new ApiException(HttpStatus.CONFLICT, "CANCEL_ALREADY_PENDING", "Đơn hàng đã có yêu cầu hủy đang chờ nhân viên xử lý.");
        }

        String requestId = UUID.randomUUID().toString();
        boolean immediate = Set.of("pending_payment", "confirmed").contains(order.status());

        if (immediate) {
            jdbc.sql("""
                insert into order_cancel_requests(
                  id,order_id,requested_by_user_id,requester_email,reason,status,decision_note,decided_at
                ) values(
                  :id,:oid,:uid,:email,:reason,'auto_approved','Tự động chấp nhận vì kho chưa đóng gói xuất hàng',now()
                )
                """).params(Maps.of(
                    "id", requestId, "oid", orderId,
                    "uid", principal == null ? null : principal.id(),
                    "email", order.email(),
                    "reason", reason
                )).update();

            String refundId = executeCancellation(order, reason, principal == null ? null : principal.id(), correlationId);
            return Maps.of(
                "id", requestId,
                "orderId", orderId,
                "status", "auto_approved",
                "orderStatus", "cancelled",
                "refundId", refundId,
                "message", refundId != null
                    ? "Yêu cầu hủy đơn đã được chấp nhận ngay. Hệ thống đã dừng chuẩn bị hàng, nhả giữ tồn và tạo yêu cầu hoàn tiền."
                    : "Yêu cầu hủy đơn đã được chấp nhận ngay. Tồn kho và mã ưu đãi (nếu có) đã được hoàn lại."
            );
        }

        jdbc.sql("""
            insert into order_cancel_requests(
              id,order_id,requested_by_user_id,requester_email,reason,status
            ) values(
              :id,:oid,:uid,:email,:reason,'pending_review'
            )
            """).params(Maps.of(
                "id", requestId, "oid", orderId,
                "uid", principal == null ? null : principal.id(),
                "email", order.email(),
                "reason", reason
            )).update();

        enqueueOutbox(orderId, "order.cancel_requested", Maps.of(
            "orderNumber", order.orderNumber(),
            "email", order.email(),
            "reason", reason
        ));

        return Maps.of(
            "id", requestId,
            "orderId", orderId,
            "status", "pending_review",
            "orderStatus", order.status(),
            "message", "Đơn hàng đang được chuẩn bị tại kho. Yêu cầu hủy đã chuyển tới nhân viên xử lý và sẽ có phản hồi qua email."
        );
    }

    @Transactional(readOnly = true)
    public Map<String, Object> listAdmin(String statusFilter) {
        String normStatus = statusFilter == null || statusFilter.isBlank() ? null : statusFilter.trim().toLowerCase(Locale.ROOT);
        List<Map<String, Object>> items = jdbc.sql("""
            select cr.id,cr.order_id,o.order_number,o.status order_status,o.payment_status,o.grand_total_cents,
              cr.requester_email,cr.reason,cr.status,cr.decision_note,u.full_name decided_by_name,
              extract(epoch from cr.decided_at)*1000 decided_ms,
              extract(epoch from cr.created_at)*1000 created_ms
            from order_cancel_requests cr
            join customer_orders o on o.id=cr.order_id
            left join users u on u.id=cr.decided_by
            where (cast(:status as text) is null or cr.status=cast(:status as text))
            order by case when cr.status='pending_review' then 0 else 1 end, cr.created_at desc
            limit 150
            """).param("status", normStatus).query((rs, rowNum) -> Maps.of(
                "id", rs.getString("id"),
                "orderId", rs.getString("order_id"),
                "orderNumber", rs.getString("order_number"),
                "orderStatus", rs.getString("order_status"),
                "paymentStatus", rs.getString("payment_status"),
                "grandTotalCents", rs.getLong("grand_total_cents"),
                "requesterEmail", rs.getString("requester_email"),
                "reason", rs.getString("reason"),
                "status", rs.getString("status"),
                "decisionNote", rs.getString("decision_note"),
                "decidedByName", rs.getString("decided_by_name"),
                "decidedAt", number(rs, "decided_ms"),
                "createdAt", number(rs, "created_ms")
            )).list();
        return Maps.of("items", items, "total", items.size());
    }

    @Transactional
    public Map<String, Object> decide(String requestId, boolean approve, String decisionNote, AuthPrincipal actor, String correlationId) {
        accounts.ensure(actor);
        CancelReqRow req = jdbc.sql("""
            select cr.id,cr.order_id,cr.reason,cr.status
            from order_cancel_requests cr
            where cr.id=:id
            for update
            """).param("id", requestId).query((rs, rowNum) -> new CancelReqRow(
                rs.getString("id"), rs.getString("order_id"), rs.getString("reason"), rs.getString("status")
            )).optional().orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "CANCEL_REQUEST_NOT_FOUND", "Không tìm thấy yêu cầu hủy đơn."));

        if (!"pending_review".equals(req.status())) {
            throw new ApiException(HttpStatus.CONFLICT, "CANCEL_ALREADY_DECIDED", "Yêu cầu hủy này đã được xử lý trước đó.");
        }

        OrderRow order = jdbc.sql("""
            select id,order_number,user_id,email,status,payment_status,fulfillment_status,grand_total_cents
            from customer_orders where id=:id for update
            """).param("id", req.orderId()).query((rs, rowNum) -> new OrderRow(
                rs.getString("id"), rs.getString("order_number"), rs.getString("user_id"),
                rs.getString("email"), rs.getString("status"), rs.getString("payment_status"),
                rs.getString("fulfillment_status"), rs.getLong("grand_total_cents")
            )).single();

        String note = decisionNote == null || decisionNote.isBlank()
            ? (approve ? "Nhân viên duyệt hủy theo yêu cầu khách hàng" : "Không thể hủy vì kiện hàng đã bàn giao vận chuyển")
            : decisionNote.trim();

        if (!approve) {
            jdbc.sql("""
                update order_cancel_requests
                set status='rejected',decision_note=:note,decided_by=:actor,decided_at=now(),updated_at=now()
                where id=:id
                """).params(Map.of("note", note, "actor", actor.id(), "id", requestId)).update();
            enqueueOutbox(order.id(), "order.cancel_rejected", Maps.of(
                "orderNumber", order.orderNumber(),
                "email", order.email(),
                "reason", note
            ));
            audit(actor.id(), "order.cancel_request.reject", requestId, Maps.of("status", "pending_review"), Maps.of("status", "rejected", "note", note), correlationId);
            return Maps.of("id", requestId, "status", "rejected", "orderStatus", order.status());
        }

        long shippedCount = jdbc.sql("""
            select count(*) from fulfillments where order_id=:oid and status in ('shipped','delivered','returned')
            """).param("oid", order.id()).query(Long.class).single();
        if (shippedCount > 0) {
            throw new ApiException(HttpStatus.CONFLICT, "ALREADY_SHIPPED", "Kiện hàng đã bàn giao vận chuyển, không thể duyệt hủy.");
        }

        jdbc.sql("""
            update order_cancel_requests
            set status='approved',decision_note=:note,decided_by=:actor,decided_at=now(),updated_at=now()
            where id=:id
            """).params(Map.of("note", note, "actor", actor.id(), "id", requestId)).update();

        String refundId = executeCancellation(order, req.reason(), actor.id(), correlationId);
        audit(actor.id(), "order.cancel_request.approve", requestId, Maps.of("status", "pending_review"), Maps.of("status", "approved", "refundId", refundId), correlationId);
        return Maps.of("id", requestId, "status", "approved", "orderStatus", "cancelled", "refundId", refundId);
    }

    private String executeCancellation(OrderRow order, String reason, String actorId, String correlationId) {
        List<ReservationRow> activeRes = jdbc.sql("""
            select ir.id,ir.inventory_item_id,ir.quantity,ii.on_hand,ii.reserved
            from inventory_reservations ir
            join inventory_items ii on ii.id=ir.inventory_item_id
            where ir.order_id=:oid and ir.status='active'
            order by ii.id,ir.id for update of ir,ii
            """).param("oid", order.id()).query((rs, rowNum) -> new ReservationRow(
                rs.getString("id"), rs.getString("inventory_item_id"), rs.getInt("quantity"),
                rs.getInt("on_hand"), rs.getInt("reserved")
            )).list();

        for (ReservationRow res : activeRes) {
            jdbc.sql("update inventory_items set reserved=greatest(0,reserved-:q),version=version+1,updated_at=now() where id=:id")
                .params(Map.of("q", res.quantity(), "id", res.itemId())).update();
            jdbc.sql("update inventory_reservations set status='released',released_at=now() where id=:id")
                .param("id", res.id()).update();
            jdbc.sql("""
                insert into inventory_movements(id,inventory_item_id,type,quantity_delta,balance_after,reference_type,reference_id,reason,idempotency_key,actor_user_id)
                values(:id,:item,'release',0,:bal,'order',:oid,:reason,:key,:actor)
                """).params(Maps.of(
                    "id", UUID.randomUUID().toString(),
                    "item", res.itemId(),
                    "bal", res.onHand(),
                    "oid", order.id(),
                    "reason", "Nhả tồn do khách hủy đơn: " + reason,
                    "key", "cancel-req:" + res.id(),
                    "actor", actorId
                )).update();
        }

        jdbc.sql("""
            update fulfillments
            set status='cancelled',version=version+1,updated_at=now()
            where order_id=:oid and status in ('pending','processing','ready_to_ship','failed')
            """).param("oid", order.id()).update();

        jdbc.sql("""
            update fulfillment_items fi
            set item_status='cancelled'
            from fulfillments f
            where fi.fulfillment_id=f.id and f.order_id=:oid and f.status='cancelled'
            """).param("oid", order.id()).update();

        PromotionService promo = promotionProvider == null ? null : promotionProvider.getIfAvailable();
        if (promo != null) promo.releaseOrderPromotions(order.id());

        String refundId = null;
        boolean needsRefund = Set.of("paid", "authorized", "partially_refunded").contains(order.paymentStatus());
        String nextPayStatus;
        if (needsRefund) {
            nextPayStatus = "refund_pending";
            RefundService refunds = refundProvider == null ? null : refundProvider.getIfAvailable();
            if (refunds != null) {
                refundId = refunds.createSystemRefundRequest(
                    order.id(),
                    null,
                    null,
                    order.grandTotalCents(),
                    "Hoàn tiền do hủy đơn hàng theo yêu cầu: " + reason,
                    actorId
                );
            }
        } else {
            nextPayStatus = "cancelled";
            jdbc.sql("update payments set status='cancelled',updated_at=now() where order_id=:oid and status in ('pending','failed')")
                .param("oid", order.id()).update();
        }

        jdbc.sql("""
            update customer_orders
            set status='cancelled',payment_status=:payStatus,fulfillment_status='cancelled',cancelled_at=now(),updated_at=now()
            where id=:oid
            """).params(Map.of("payStatus", nextPayStatus, "oid", order.id())).update();

        jdbc.sql("""
            insert into order_status_history(id,order_id,from_status,to_status,reason,actor_user_id)
            values(:id,:oid,:fromStatus,'cancelled',:reason,:actor)
            """).params(Maps.of(
                "id", UUID.randomUUID().toString(),
                "oid", order.id(),
                "fromStatus", order.status(),
                "reason", reason,
                "actor", actorId
            )).update();

        enqueueOutbox(order.id(), "order.cancelled", Maps.of(
            "orderNumber", order.orderNumber(),
            "email", order.email(),
            "reason", reason,
            "refundRequested", needsRefund
        ));
        evictCatalogCache();
        return refundId;
    }

    private void authorizeCustomer(OrderRow order, AuthPrincipal principal, String guestToken) {
        boolean isMemberOwner = principal != null && order.userId() != null && principal.id().equals(order.userId());
        if (isMemberOwner) return;
        if (guestToken != null && !guestToken.isBlank()) {
            if (jwtService.verifyGuestOrderToken(order.id(), order.email(), guestToken)) return;
            String hash = jwtService.hash(guestToken);
            Boolean validDbToken = jdbc.sql("""
                select exists(select 1 from guest_order_access_tokens
                where order_id=:oid and token_hash=:hash and revoked_at is null and expires_at>now())
                """).params(Map.of("oid", order.id(), "hash", hash)).query(Boolean.class).single();
            if (Boolean.TRUE.equals(validDbToken)) return;
        }
        throw new ApiException(HttpStatus.NOT_FOUND, "ORDER_NOT_FOUND", "Không tìm thấy đơn hàng hoặc bạn không có quyền thực hiện thao tác này.");
    }

    private void enqueueOutbox(String orderId, String eventType, Map<String, Object> payload) {
        jdbc.sql("""
            insert into outbox_events(id,aggregate_type,aggregate_id,event_type,payload_json)
            values(:id,'order',:oid,:type,cast(:payload as jsonb))
            """).params(Map.of("id", UUID.randomUUID().toString(), "oid", orderId, "type", eventType, "payload", toJson(payload))).update();
    }

    private void audit(String actorId, String action, String entityId, Object before, Object after, String correlationId) {
        jdbc.sql("""
            insert into audit_logs(id,actor_user_id,action,entity_type,entity_id,before_json,after_json,correlation_id)
            values(:id,:actor,:action,'order_cancel_request',:entityId,cast(:before as jsonb),cast(:after as jsonb),:corr)
            """).params(Maps.of(
                "id", UUID.randomUUID().toString(),
                "actor", actorId,
                "action", action,
                "entityId", entityId,
                "before", before == null ? null : toJson(before),
                "after", toJson(after),
                "corr", correlationId == null || correlationId.isBlank() ? UUID.randomUUID().toString() : correlationId
            )).update();
    }

    private void evictCatalogCache() {
        CacheManager cm = cacheManagerProvider == null ? null : cacheManagerProvider.getIfAvailable();
        if (cm == null) return;
        Cache cache = cm.getCache("catalog");
        if (cache != null) cache.clear();
    }

    private String toJson(Object val) {
        try { return objectMapper.writeValueAsString(val); }
        catch (JacksonException e) { return "{}"; }
    }

    private Long number(java.sql.ResultSet rs, String col) throws java.sql.SQLException {
        java.math.BigDecimal v = rs.getBigDecimal(col);
        return v == null ? null : v.longValue();
    }

    private record OrderRow(String id, String orderNumber, String userId, String email, String status, String paymentStatus, String fulfillmentStatus, long grandTotalCents) {}
    private record CancelReqRow(String id, String orderId, String reason, String status) {}
    private record ReservationRow(String id, String itemId, int quantity, int onHand, int reserved) {}
}
