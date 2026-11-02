package vn.netfashion.commerce.returns;

import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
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
import vn.netfashion.commerce.refund.RefundService;
import vn.netfashion.commerce.settings.StoreSettingsService;

@Service
public class ReturnService {
    private static final Set<String> STORE_FAULT_HINTS = Set.of("defective", "wrong_item", "damaged", "lỗi", "nhầm", "rách");

    private final JdbcClient jdbc;
    private final AccountService accounts;
    private final JwtService jwtService;
    private final ObjectMapper objectMapper;
    private final StoreSettingsService settings;
    private final ObjectProvider<RefundService> refundProvider;
    private final ObjectProvider<CacheManager> cacheManagerProvider;

    public ReturnService(
        JdbcClient jdbc,
        AccountService accounts,
        JwtService jwtService,
        ObjectMapper objectMapper,
        StoreSettingsService settings
    ) {
        this(jdbc, accounts, jwtService, objectMapper, settings, null, null);
    }

    @Autowired
    public ReturnService(
        JdbcClient jdbc,
        AccountService accounts,
        JwtService jwtService,
        ObjectMapper objectMapper,
        StoreSettingsService settings,
        ObjectProvider<RefundService> refundProvider,
        ObjectProvider<CacheManager> cacheManagerProvider
    ) {
        this.jdbc = jdbc;
        this.accounts = accounts;
        this.jwtService = jwtService;
        this.objectMapper = objectMapper;
        this.settings = settings;
        this.refundProvider = refundProvider;
        this.cacheManagerProvider = cacheManagerProvider;
    }

    @Transactional(readOnly = true)
    public Map<String, Object> eligibility(String orderId, AuthPrincipal principal, String guestToken) {
        OrderRow order = loadAuthorizedOrder(orderId, principal, guestToken);
        int windowDays = policyReturnWindowDays(order.policyJson());

        Timestamp latestDelivered = jdbc.sql("""
            select max(delivered_at) from fulfillments where order_id=:oid and status='delivered'
            """).param("oid", orderId).query(Timestamp.class).optional().orElse(null);

        boolean hasDelivered = "delivered".equals(order.status()) || latestDelivered != null;
        Instant anchor = latestDelivered != null ? latestDelivered.toInstant() : order.updatedAt();
        long elapsedDays = Math.max(0L, Duration.between(anchor, Instant.now()).toDays());
        long daysRemaining = Math.max(0L, windowDays - elapsedDays);
        boolean withinWindow = elapsedDays <= windowDays;
        boolean eligible = hasDelivered && withinWindow;

        List<Map<String, Object>> eligibleItems = new ArrayList<>();
        List<OrderItemRow> items = loadOrderItems(orderId);
        for (OrderItemRow item : items) {
            int deliveredQty = jdbc.sql("""
                select coalesce(sum(case when fi.delivered_quantity>0 then fi.delivered_quantity
                  when f.status='delivered' then fi.quantity else 0 end),0)
                from fulfillment_items fi join fulfillments f on f.id=fi.fulfillment_id
                where fi.order_item_id=:oiId
                """).param("oiId", item.id()).query(Integer.class).single();
            int usedQty = jdbc.sql("""
                select coalesce(sum(rri.quantity),0)
                from return_request_items rri
                join return_requests rr on rr.id=rri.return_request_id
                where rri.order_item_id=:oiId and rr.status not in ('rejected','cancelled')
                """).param("oiId", item.id()).query(Integer.class).single();
            int remaining = Math.max(0, deliveredQty - usedQty);

            List<Map<String, Object>> replacementOptions = item.productId() == null ? List.of() : jdbc.sql("""
                select pv.id,pv.sku,pv.color,pv.size,pv.price_cents,
                  coalesce(sum(greatest(ii.on_hand-ii.reserved-ii.safety_stock,0)),0) available
                from product_variants pv
                left join inventory_items ii on ii.variant_id=pv.id
                where pv.product_id=:pid and pv.status='active' and pv.id<>:vid
                group by pv.id
                having coalesce(sum(greatest(ii.on_hand-ii.reserved-ii.safety_stock,0)),0)>0
                order by pv.color,pv.size
                """).params(Map.of("pid", item.productId(), "vid", item.variantId() == null ? "" : item.variantId()))
                .query((rs, rowNum) -> Maps.of(
                    "variantId", rs.getString("id"),
                    "sku", rs.getString("sku"),
                    "color", rs.getString("color"),
                    "size", rs.getString("size"),
                    "priceCents", rs.getLong("price_cents"),
                    "available", rs.getInt("available")
                )).list();

            eligibleItems.add(Maps.of(
                "orderItemId", item.id(),
                "variantId", item.variantId(),
                "sku", item.sku(),
                "productName", item.productName(),
                "variantName", item.variantName(),
                "imageUrl", item.imageUrl(),
                "unitNetCents", item.unitNetCents(),
                "orderedQuantity", item.quantity(),
                "deliveredQuantity", deliveredQty,
                "alreadyRequestedQuantity", usedQty,
                "returnableQuantity", remaining,
                "replacementOptions", replacementOptions
            ));
        }

        String reason = !hasDelivered
            ? "Chỉ có thể gửi yêu cầu đổi trả sau khi có kiện hàng đã giao thành công."
            : !withinWindow
                ? "Đơn hàng đã quá thời hạn đổi trả " + windowDays + " ngày kể từ khi nhận hàng."
                : eligibleItems.stream().allMatch(m -> ((Integer) m.get("returnableQuantity")) == 0)
                    ? "Tất cả sản phẩm đã giao trong đơn đều đã được yêu cầu đổi trả."
                    : "Đủ điều kiện gửi yêu cầu đổi size hoặc trả hàng hoàn tiền.";

        return Maps.of(
            "eligible", eligible && eligibleItems.stream().anyMatch(m -> ((Integer) m.get("returnableQuantity")) > 0),
            "returnWindowDays", windowDays,
            "daysRemaining", daysRemaining,
            "reason", reason,
            "items", eligibleItems
        );
    }

    @Transactional(readOnly = true)
    public Map<String, Object> listCustomerReturns(String orderId, AuthPrincipal principal, String guestToken) {
        loadAuthorizedOrder(orderId, principal, guestToken);
        List<Map<String, Object>> items = queryReturns(orderId, null, null);
        return Maps.of("items", items, "total", items.size());
    }

    @Transactional
    public Map<String, Object> createCustomerReturn(
        String orderId,
        CreateReturnCommand cmd,
        AuthPrincipal principal,
        String guestToken
    ) {
        OrderRow order = loadAuthorizedOrder(orderId, principal, guestToken);
        String type = cmd.type().trim().toLowerCase(Locale.ROOT);
        if (!Set.of("exchange", "return_refund").contains(type)) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "RETURN_TYPE_INVALID", "Loại yêu cầu phải là đổi hàng (exchange) hoặc trả hàng hoàn tiền (return_refund).");
        }
        if (cmd.items() == null || cmd.items().isEmpty()) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "RETURN_ITEMS_EMPTY", "Cần chọn ít nhất một mặt hàng cần đổi trả.");
        }

        Map<String, Object> elig = eligibility(orderId, principal, guestToken);
        if (!Boolean.TRUE.equals(elig.get("eligible"))) {
            throw new ApiException(HttpStatus.CONFLICT, "RETURN_NOT_ELIGIBLE", String.valueOf(elig.get("reason")));
        }

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> eligItems = (List<Map<String, Object>>) elig.get("items");
        Map<String, Map<String, Object>> eligMap = new LinkedHashMap<>();
        for (Map<String, Object> e : eligItems) eligMap.put(String.valueOf(e.get("orderItemId")), e);

        String returnId = UUID.randomUUID().toString();
        String rmaNumber = "RMA-" + DateTimeFormatter.ofPattern("yyMMdd").withZone(ZoneOffset.UTC).format(Instant.now())
            + "-" + UUID.randomUUID().toString().substring(0, 5).toUpperCase(Locale.ROOT);

        long totalRefundCents = 0L;
        List<ResolvedReturnLine> resolvedLines = new ArrayList<>();
        for (ReturnLineInput line : cmd.items()) {
            if (line.quantity() <= 0) {
                throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "INVALID_QTY", "Số lượng đổi trả phải lớn hơn 0.");
            }
            Map<String, Object> eligItem = eligMap.get(line.orderItemId());
            if (eligItem == null) {
                throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "ORDER_ITEM_NOT_FOUND", "Mặt hàng không thuộc đơn hàng này.");
            }
            int remaining = (Integer) eligItem.get("returnableQuantity");
            if (line.quantity() > remaining) {
                throw new ApiException(
                    HttpStatus.CONFLICT,
                    "RETURN_QTY_EXCEEDED",
                    "Sản phẩm " + eligItem.get("productName") + " chỉ còn tối đa " + remaining + " sản phẩm có thể đổi trả."
                );
            }
            String exVariantId = line.exchangeVariantId();
            if ("exchange".equals(type)) {
                if (exVariantId == null || exVariantId.isBlank()) {
                    throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "EXCHANGE_VARIANT_REQUIRED", "Vui lòng chọn size/màu thay thế cho yêu cầu đổi hàng.");
                }
                int stockAvail = jdbc.sql("""
                    select coalesce(sum(greatest(ii.on_hand-ii.reserved-ii.safety_stock,0)),0)
                    from inventory_items ii join warehouses w on w.id=ii.warehouse_id and w.status='active'
                    where ii.variant_id=:vid
                    """).param("vid", exVariantId).query(Integer.class).single();
                if (stockAvail < line.quantity()) {
                    throw new ApiException(HttpStatus.CONFLICT, "EXCHANGE_OUT_OF_STOCK", "Size/màu muốn đổi hiện không còn đủ tồn khả dụng.");
                }
            }
            long unitNet = ((Number) eligItem.get("unitNetCents")).longValue();
            long lineRefund = unitNet * line.quantity();
            if ("return_refund".equals(type)) totalRefundCents += lineRefund;
            resolvedLines.add(new ResolvedReturnLine(
                line.orderItemId(),
                (String) eligItem.get("variantId"),
                line.quantity(),
                "exchange".equals(type) ? exVariantId : null,
                unitNet,
                "return_refund".equals(type) ? lineRefund : 0L
            ));
        }

        StoreSettingsService.StoreSettings store = settings.current();
        boolean storeFault = "exchange".equals(type) || isStoreFault(cmd.reason());
        String feePayer = storeFault ? "store" : "customer";
        long returnFee = storeFault ? 0L : store.returnShippingFeeCents();
        long netEstimatedRefund = "return_refund".equals(type)
            ? Math.max(0L, totalRefundCents - ("customer".equals(feePayer) ? returnFee : 0L))
            : 0L;

        jdbc.sql("""
            insert into return_requests(
              id,rma_number,order_id,user_id,email,type,reason,customer_note,status,
              fee_payer,return_shipping_fee_cents,refund_amount_cents
            ) values(
              :id,:rma,:oid,:uid,:email,:type,:reason,:note,'requested',:feePayer,:retFee,:refundAmt
            )
            """).params(Maps.of(
                "id", returnId,
                "rma", rmaNumber,
                "oid", orderId,
                "uid", principal == null ? order.userId() : principal.id(),
                "email", order.email(),
                "type", type,
                "reason", cmd.reason().trim(),
                "note", cmd.customerNote(),
                "feePayer", feePayer,
                "retFee", returnFee,
                "refundAmt", netEstimatedRefund
            )).update();

        for (ResolvedReturnLine line : resolvedLines) {
            jdbc.sql("""
                insert into return_request_items(
                  id,return_request_id,order_item_id,variant_id,quantity,exchange_variant_id,unit_net_cents,line_refund_cents
                ) values(
                  :id,:retId,:oiId,:vid,:qty,:exVid,:unitNet,:lineRefund
                )
                """).params(Maps.of(
                    "id", UUID.randomUUID().toString(),
                    "retId", returnId,
                    "oiId", line.orderItemId(),
                    "vid", line.variantId(),
                    "qty", line.quantity(),
                    "exVid", line.exchangeVariantId(),
                    "unitNet", line.unitNetCents(),
                    "lineRefund", line.lineRefundCents()
                )).update();
        }

        enqueueOutbox(orderId, "return.requested", Maps.of(
            "rmaNumber", rmaNumber,
            "orderNumber", order.orderNumber(),
            "email", order.email(),
            "type", type,
            "reason", cmd.reason().trim()
        ));
        return detailAdmin(returnId);
    }

    @Transactional(readOnly = true)
    public Map<String, Object> listAdmin(String statusFilter, String search) {
        List<Map<String, Object>> items = queryReturns(null, statusFilter, search);
        return Maps.of("items", items, "total", items.size());
    }

    @Transactional(readOnly = true)
    public Map<String, Object> detailAdmin(String returnId) {
        List<Map<String, Object>> list = jdbc.sql("""
            select rr.*,o.order_number,o.status order_status,o.payment_status,
              u_app.full_name approved_by_name,u_rcv.full_name received_by_name,
              u_ins.full_name inspected_by_name,u_cmp.full_name completed_by_name,
              extract(epoch from rr.created_at)*1000 created_ms,
              extract(epoch from rr.updated_at)*1000 updated_ms
            from return_requests rr
            join customer_orders o on o.id=rr.order_id
            left join users u_app on u_app.id=rr.approved_by
            left join users u_rcv on u_rcv.id=rr.received_by
            left join users u_ins on u_ins.id=rr.inspected_by
            left join users u_cmp on u_cmp.id=rr.completed_by
            where rr.id=:id
            """).param("id", returnId).query(this::mapReturnHeader).list();
        if (list.isEmpty()) throw new ApiException(HttpStatus.NOT_FOUND, "RETURN_NOT_FOUND", "Không tìm thấy yêu cầu đổi trả.");
        Map<String, Object> row = list.get(0);
        row.put("items", returnItems(returnId));
        return row;
    }

    @Transactional
    public Map<String, Object> approve(String returnId, ApproveCommand cmd, AuthPrincipal actor, String correlationId) {
        accounts.ensure(actor);
        ReturnRow req = lockReturn(returnId);
        if (!"requested".equals(req.status())) {
            throw new ApiException(HttpStatus.CONFLICT, "RETURN_INVALID_STATE", "Chỉ có thể duyệt yêu cầu ở trạng thái chờ duyệt.");
        }
        String feePayer = cmd.feePayer() != null && Set.of("store", "customer", "carrier").contains(cmd.feePayer())
            ? cmd.feePayer()
            : req.feePayer();
        long retFee = cmd.returnShippingFeeCents() == null ? req.returnShippingFeeCents() : Math.max(0L, cmd.returnShippingFeeCents());

        jdbc.sql("""
            update return_requests
            set status='approved',fee_payer=:feePayer,return_shipping_fee_cents=:retFee,
                inspection_note=coalesce(:note,inspection_note),approved_by=:actor,approved_at=now(),updated_at=now()
            where id=:id
            """).params(Maps.of(
                "feePayer", feePayer, "retFee", retFee, "note", cmd.note(), "actor", actor.id(), "id", returnId
            )).update();
        enqueueOutbox(req.orderId(), "return.approved", Maps.of("rmaNumber", req.rmaNumber(), "email", req.email(), "feePayer", feePayer, "returnShippingFeeCents", retFee));
        audit(actor.id(), "return.approve", returnId, Maps.of("status", req.status()), Maps.of("status", "approved", "feePayer", feePayer), correlationId);
        return detailAdmin(returnId);
    }

    @Transactional
    public Map<String, Object> reject(String returnId, String reason, AuthPrincipal actor, String correlationId) {
        accounts.ensure(actor);
        ReturnRow req = lockReturn(returnId);
        if (!Set.of("requested", "approved").contains(req.status())) {
            throw new ApiException(HttpStatus.CONFLICT, "RETURN_INVALID_STATE", "Không thể từ chối yêu cầu ở trạng thái hiện tại.");
        }
        jdbc.sql("""
            update return_requests
            set status='rejected',inspection_note=:reason,completed_by=:actor,completed_at=now(),updated_at=now()
            where id=:id
            """).params(Maps.of("reason", reason, "actor", actor.id(), "id", returnId)).update();
        enqueueOutbox(req.orderId(), "return.rejected", Maps.of("rmaNumber", req.rmaNumber(), "email", req.email(), "reason", reason));
        audit(actor.id(), "return.reject", returnId, Maps.of("status", req.status()), Maps.of("status", "rejected", "reason", reason), correlationId);
        return detailAdmin(returnId);
    }

    @Transactional
    public Map<String, Object> receive(String returnId, String note, AuthPrincipal actor, String correlationId) {
        accounts.ensure(actor);
        ReturnRow req = lockReturn(returnId);
        if (!"approved".equals(req.status())) {
            throw new ApiException(HttpStatus.CONFLICT, "RETURN_INVALID_STATE", "Yêu cầu đổi trả phải được duyệt trước khi xác nhận nhận lại hàng.");
        }
        jdbc.sql("""
            update return_requests
            set status='received',inspection_note=coalesce(:note,inspection_note),received_by=:actor,received_at=now(),updated_at=now()
            where id=:id
            """).params(Maps.of("note", note, "actor", actor.id(), "id", returnId)).update();
        audit(actor.id(), "return.receive", returnId, Maps.of("status", req.status()), Maps.of("status", "received"), correlationId);
        return detailAdmin(returnId);
    }

    @Transactional
    public Map<String, Object> inspect(String returnId, InspectCommand cmd, AuthPrincipal actor, String correlationId) {
        accounts.ensure(actor);
        ReturnRow req = lockReturn(returnId);
        if (!Set.of("received", "approved").contains(req.status())) {
            throw new ApiException(HttpStatus.CONFLICT, "RETURN_INVALID_STATE", "Cần xác nhận đã nhận lại hàng trước khi kiểm định.");
        }

        List<ReturnItemRow> dbItems = jdbc.sql("""
            select rri.id,rri.order_item_id,rri.variant_id,rri.quantity,rri.exchange_variant_id,
              rri.line_refund_cents,rri.restocked
            from return_request_items rri
            where rri.return_request_id=:retId
            for update
            """).param("retId", returnId).query((rs, rowNum) -> new ReturnItemRow(
                rs.getString("id"), rs.getString("order_item_id"), rs.getString("variant_id"),
                rs.getInt("quantity"), rs.getString("exchange_variant_id"),
                rs.getLong("line_refund_cents"), rs.getBoolean("restocked")
            )).list();

        String defaultWh = jdbc.sql("select warehouse_id from fulfillments where order_id=:oid and warehouse_id is not null order by created_at limit 1")
            .param("oid", req.orderId()).query(String.class).optional()
            .orElseGet(() -> jdbc.sql("select id from warehouses where status='active' order by code limit 1").query(String.class).single());

        boolean anyPassed = false;
        boolean anyDamaged = false;
        for (ReturnItemRow dbItem : dbItems) {
            InspectLineInput supplied = cmd.items().stream()
                .filter(i -> i.itemId().equals(dbItem.id()))
                .findFirst()
                .orElseThrow(() -> new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "MISSING_INSPECTION_LINE", "Cần ghi nhận kết quả kiểm định cho tất cả mặt hàng."));
            String condition = supplied.condition().trim().toLowerCase(Locale.ROOT);
            if (!Set.of("passed_resellable", "damaged_unsellable").contains(condition)) {
                throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "INVALID_INSPECTION_CONDITION", "Kết quả kiểm định chỉ chấp nhận đạt bán lại hoặc lỗi/hư hỏng.");
            }

            if ("passed_resellable".equals(condition)) {
                anyPassed = true;
                String targetWh = supplied.restockWarehouseId() != null && !supplied.restockWarehouseId().isBlank()
                    ? supplied.restockWarehouseId() : defaultWh;
                if (!dbItem.restocked() && dbItem.variantId() != null) {
                    jdbc.sql("""
                        insert into inventory_items(id,warehouse_id,variant_id,on_hand,reserved,safety_stock,reorder_point)
                        values(:id,:wh,:vid,0,0,2,5) on conflict(warehouse_id,variant_id) do nothing
                        """).params(Map.of("id", UUID.randomUUID().toString(), "wh", targetWh, "vid", dbItem.variantId())).update();
                    Map<String, Object> inv = jdbc.sql("""
                        select id,on_hand from inventory_items where warehouse_id=:wh and variant_id=:vid for update
                        """).params(Map.of("wh", targetWh, "vid", dbItem.variantId()))
                        .query((rs, rowNum) -> Maps.of("id", rs.getString("id"), "onHand", rs.getInt("on_hand"))).single();
                    int newOnHand = ((Integer) inv.get("onHand")) + dbItem.quantity();
                    jdbc.sql("update inventory_items set on_hand=:oh,version=version+1,updated_at=now() where id=:id")
                        .params(Map.of("oh", newOnHand, "id", inv.get("id"))).update();
                    jdbc.sql("""
                        insert into inventory_movements(id,inventory_item_id,type,quantity_delta,balance_after,reference_type,reference_id,reason,idempotency_key,actor_user_id)
                        values(:id,:itemId,'return_restock',:qty,:bal,'return_request',:retId,:reason,:key,:actor)
                        """).params(Maps.of(
                            "id", UUID.randomUUID().toString(),
                            "itemId", inv.get("id"),
                            "qty", dbItem.quantity(),
                            "bal", newOnHand,
                            "retId", returnId,
                            "reason", "Nhập lại kho bán sau kiểm định đạt chất lượng (" + req.rmaNumber() + ")",
                            "key", "ret-restock:" + dbItem.id(),
                            "actor", actor.id()
                        )).update();
                    jdbc.sql("""
                        update return_request_items
                        set inspection_condition='passed_resellable',restocked=true,restock_warehouse_id=:wh,note=:note
                        where id=:id
                        """).params(Maps.of("wh", targetWh, "note", supplied.note(), "id", dbItem.id())).update();
                } else {
                    jdbc.sql("update return_request_items set inspection_condition='passed_resellable',note=:note where id=:id")
                        .params(Maps.of("note", supplied.note(), "id", dbItem.id())).update();
                }
            } else {
                anyDamaged = true;
                jdbc.sql("update return_request_items set inspection_condition='damaged_unsellable',restocked=false,note=:note where id=:id")
                    .params(Maps.of("note", supplied.note(), "id", dbItem.id())).update();
            }
        }

        String overallOutcome = anyPassed && anyDamaged ? "mixed" : anyPassed ? "passed_resellable" : "damaged_unsellable";
        String feePayer = cmd.feePayer() != null && Set.of("store", "customer", "carrier").contains(cmd.feePayer())
            ? cmd.feePayer() : req.feePayer();
        long retFee = cmd.returnShippingFeeCents() == null ? req.returnShippingFeeCents() : Math.max(0L, cmd.returnShippingFeeCents());
        long lineRefundSum = dbItems.stream().mapToLong(ReturnItemRow::lineRefundCents).sum();
        long recomputedRefund = "return_refund".equals(req.type())
            ? Math.max(0L, lineRefundSum - ("customer".equals(feePayer) ? retFee : 0L))
            : 0L;

        jdbc.sql("""
            update return_requests
            set status='inspected',inspection_outcome=:outcome,inspection_note=:note,
                fee_payer=:feePayer,return_shipping_fee_cents=:retFee,refund_amount_cents=:refAmt,
                inspected_by=:actor,inspected_at=now(),updated_at=now()
            where id=:id
            """).params(Maps.of(
                "outcome", overallOutcome,
                "note", cmd.inspectionNote(),
                "feePayer", feePayer,
                "retFee", retFee,
                "refAmt", recomputedRefund,
                "actor", actor.id(),
                "id", returnId
            )).update();

        evictCatalogCache();
        audit(actor.id(), "return.inspect", returnId, Maps.of("status", req.status()), Maps.of("status", "inspected", "outcome", overallOutcome), correlationId);
        return detailAdmin(returnId);
    }

    @Transactional
    public Map<String, Object> complete(String returnId, String note, AuthPrincipal actor, String correlationId) {
        accounts.ensure(actor);
        ReturnRow req = lockReturn(returnId);
        if (!"inspected".equals(req.status())) {
            throw new ApiException(HttpStatus.CONFLICT, "RETURN_INVALID_STATE", "Cần hoàn tất kiểm định chất lượng hàng hoàn trước khi chốt đổi/hoàn tiền.");
        }

        String exchangeFulfillmentId = null;
        String refundId = null;

        if ("exchange".equals(req.type())) {
            List<ReturnItemRow> lines = jdbc.sql("""
                select rri.id,rri.order_item_id,rri.variant_id,rri.quantity,rri.exchange_variant_id,rri.line_refund_cents,rri.restocked
                from return_request_items rri where rri.return_request_id=:retId
                """).param("retId", returnId).query((rs, rowNum) -> new ReturnItemRow(
                    rs.getString("id"), rs.getString("order_item_id"), rs.getString("variant_id"),
                    rs.getInt("quantity"), rs.getString("exchange_variant_id"),
                    rs.getLong("line_refund_cents"), rs.getBoolean("restocked")
                )).list();

            String addrJson = jdbc.sql("select shipping_address_json::text from customer_orders where id=:oid")
                .param("oid", req.orderId()).query(String.class).single();

            exchangeFulfillmentId = UUID.randomUUID().toString();
            String exShipmentNumber = "SHP-EX-" + UUID.randomUUID().toString().substring(0, 6).toUpperCase(Locale.ROOT);
            String chosenWh = null;

            for (ReturnItemRow line : lines) {
                if (line.exchangeVariantId() == null) continue;
                Map<String, Object> inv = jdbc.sql("""
                    select ii.id,ii.warehouse_id,ii.on_hand
                    from inventory_items ii join warehouses w on w.id=ii.warehouse_id and w.status='active'
                    where ii.variant_id=:vid and (ii.on_hand-ii.reserved-ii.safety_stock)>=:qty
                    order by (ii.on_hand-ii.reserved-ii.safety_stock) desc,w.code limit 1
                    for update of ii
                    """).params(Map.of("vid", line.exchangeVariantId(), "qty", line.quantity()))
                    .query((rs, rowNum) -> Maps.of(
                        "id", rs.getString("id"), "whId", rs.getString("warehouse_id"), "onHand", rs.getInt("on_hand")
                    )).optional()
                    .orElseThrow(() -> new ApiException(HttpStatus.CONFLICT, "EXCHANGE_OUT_OF_STOCK", "Kho không còn đủ tồn khả dụng cho biến thể đổi size."));

                if (chosenWh == null) {
                    chosenWh = String.valueOf(inv.get("whId"));
                    jdbc.sql("""
                        insert into fulfillments(
                          id,shipment_number,order_id,warehouse_id,status,address_snapshot_json,
                          estimated_delivery_at,idempotency_key,shipment_type,fee_payer
                        ) values(
                          :id,:shp,:oid,:wh,'processing',cast(:addr as jsonb),now()+interval '3 days',:key,'exchange',:feePayer
                        )
                        """).params(Maps.of(
                            "id", exchangeFulfillmentId, "shp", exShipmentNumber, "oid", req.orderId(),
                            "wh", chosenWh, "addr", addrJson, "key", "exchange:" + returnId, "feePayer", req.feePayer()
                        )).update();
                }

                String resId = UUID.randomUUID().toString();
                jdbc.sql("update inventory_items set reserved=reserved+:q,version=version+1,updated_at=now() where id=:id")
                    .params(Map.of("q", line.quantity(), "id", inv.get("id"))).update();
                jdbc.sql("""
                    insert into inventory_reservations(id,inventory_item_id,order_id,quantity,status,expires_at)
                    values(:id,:item,:oid,:qty,'active',now()+interval '14 days')
                    """).params(Map.of("id", resId, "item", inv.get("id"), "oid", req.orderId(), "qty", line.quantity())).update();
                jdbc.sql("""
                    insert into fulfillment_items(id,fulfillment_id,order_item_id,reservation_id,quantity)
                    values(:id,:fid,:oiId,:resId,:qty)
                    """).params(Map.of("id", UUID.randomUUID().toString(), "fid", exchangeFulfillmentId, "oiId", line.orderItemId(), "resId", resId, "qty", line.quantity())).update();
                jdbc.sql("""
                    insert into inventory_movements(id,inventory_item_id,type,quantity_delta,balance_after,reference_type,reference_id,reason,idempotency_key,actor_user_id)
                    values(:id,:item,'reservation',0,:bal,'return_request',:retId,:reason,:key,:actor)
                    """).params(Maps.of(
                        "id", UUID.randomUUID().toString(),
                        "item", inv.get("id"),
                        "bal", inv.get("onHand"),
                        "retId", returnId,
                        "reason", "Giữ tồn giao hàng đổi size (" + req.rmaNumber() + ")",
                        "key", "ret-ex-res:" + line.id(),
                        "actor", actor.id()
                    )).update();
            }
        } else if ("return_refund".equals(req.type()) && req.refundAmountCents() > 0) {
            RefundService refunds = refundProvider == null ? null : refundProvider.getIfAvailable();
            if (refunds != null) {
                refundId = refunds.createSystemRefundRequest(
                    req.orderId(),
                    returnId,
                    null,
                    req.refundAmountCents(),
                    "Hoàn tiền theo yêu cầu trả hàng " + req.rmaNumber(),
                    actor.id()
                );
            }
        }

        jdbc.sql("""
            update return_requests
            set status='completed',exchange_fulfillment_id=:exF,refund_id=:refId,
                inspection_note=coalesce(:note,inspection_note),completed_by=:actor,completed_at=now(),updated_at=now()
            where id=:id
            """).params(Maps.of(
                "exF", exchangeFulfillmentId, "refId", refundId, "note", note, "actor", actor.id(), "id", returnId
            )).update();

        enqueueOutbox(req.orderId(), "return.completed", Maps.of(
            "rmaNumber", req.rmaNumber(),
            "email", req.email(),
            "type", req.type(),
            "exchangeFulfillmentId", exchangeFulfillmentId,
            "refundId", refundId,
            "refundAmountCents", req.refundAmountCents()
        ));
        evictCatalogCache();
        audit(actor.id(), "return.complete", returnId, Maps.of("status", "inspected"), Maps.of("status", "completed", "exchangeFulfillmentId", exchangeFulfillmentId, "refundId", refundId), correlationId);
        return detailAdmin(returnId);
    }

    private List<Map<String, Object>> queryReturns(String orderId, String statusFilter, String search) {
        String normStatus = statusFilter == null || statusFilter.isBlank() ? null : statusFilter.trim().toLowerCase(Locale.ROOT);
        String pattern = search == null || search.isBlank() ? null : "%" + search.trim().toLowerCase(Locale.ROOT) + "%";
        List<Map<String, Object>> rows = jdbc.sql("""
            select rr.*,o.order_number,o.status order_status,o.payment_status,
              u_app.full_name approved_by_name,u_rcv.full_name received_by_name,
              u_ins.full_name inspected_by_name,u_cmp.full_name completed_by_name,
              extract(epoch from rr.created_at)*1000 created_ms,
              extract(epoch from rr.updated_at)*1000 updated_ms
            from return_requests rr
            join customer_orders o on o.id=rr.order_id
            left join users u_app on u_app.id=rr.approved_by
            left join users u_rcv on u_rcv.id=rr.received_by
            left join users u_ins on u_ins.id=rr.inspected_by
            left join users u_cmp on u_cmp.id=rr.completed_by
            where (cast(:oid as text) is null or rr.order_id=cast(:oid as text))
              and (cast(:status as text) is null or rr.status=cast(:status as text))
              and (cast(:pattern as text) is null or lower(rr.rma_number) like cast(:pattern as text) or lower(o.order_number) like cast(:pattern as text) or lower(rr.email) like cast(:pattern as text))
            order by case when rr.status in ('requested','approved','received','inspected') then 0 else 1 end, rr.created_at desc
            limit 150
            """).params(Maps.of("oid", orderId, "status", normStatus, "pattern", pattern)).query(this::mapReturnHeader).list();
        for (Map<String, Object> row : rows) {
            row.put("items", returnItems(String.valueOf(row.get("id"))));
        }
        return rows;
    }

    private List<Map<String, Object>> returnItems(String returnId) {
        return jdbc.sql("""
            select rri.id,rri.order_item_id,oi.sku,oi.product_name,oi.variant_name,
              rri.variant_id,rri.quantity,rri.exchange_variant_id,
              ex_pv.sku ex_sku,ex_pv.color ex_color,ex_pv.size ex_size,
              rri.unit_net_cents,rri.line_refund_cents,rri.inspection_condition,
              rri.restocked,rri.restock_warehouse_id,rri.note
            from return_request_items rri
            join order_items oi on oi.id=rri.order_item_id
            left join product_variants ex_pv on ex_pv.id=rri.exchange_variant_id
            where rri.return_request_id=:retId
            order by rri.created_at
            """).param("retId", returnId).query((rs, rowNum) -> Maps.of(
                "id", rs.getString("id"),
                "orderItemId", rs.getString("order_item_id"),
                "sku", rs.getString("sku"),
                "productName", rs.getString("product_name"),
                "variantName", rs.getString("variant_name"),
                "variantId", rs.getString("variant_id"),
                "quantity", rs.getInt("quantity"),
                "exchangeVariantId", rs.getString("exchange_variant_id"),
                "exchangeSku", rs.getString("ex_sku"),
                "exchangeVariantLabel", rs.getString("ex_color") == null ? null : rs.getString("ex_color") + " / " + rs.getString("ex_size"),
                "unitNetCents", rs.getLong("unit_net_cents"),
                "lineRefundCents", rs.getLong("line_refund_cents"),
                "inspectionCondition", rs.getString("inspection_condition"),
                "restocked", rs.getBoolean("restocked"),
                "restockWarehouseId", rs.getString("restock_warehouse_id"),
                "note", rs.getString("note")
            )).list();
    }

    private Map<String, Object> mapReturnHeader(java.sql.ResultSet rs, int rowNum) throws java.sql.SQLException {
        return Maps.of(
            "id", rs.getString("id"),
            "rmaNumber", rs.getString("rma_number"),
            "orderId", rs.getString("order_id"),
            "orderNumber", rs.getString("order_number"),
            "orderStatus", rs.getString("order_status"),
            "orderPaymentStatus", rs.getString("payment_status"),
            "email", rs.getString("email"),
            "type", rs.getString("type"),
            "reason", rs.getString("reason"),
            "customerNote", rs.getString("customer_note"),
            "status", rs.getString("status"),
            "inspectionOutcome", rs.getString("inspection_outcome"),
            "inspectionNote", rs.getString("inspection_note"),
            "feePayer", rs.getString("fee_payer"),
            "returnShippingFeeCents", rs.getLong("return_shipping_fee_cents"),
            "refundAmountCents", rs.getLong("refund_amount_cents"),
            "exchangeFulfillmentId", rs.getString("exchange_fulfillment_id"),
            "refundId", rs.getString("refund_id"),
            "approvedByName", rs.getString("approved_by_name"),
            "receivedByName", rs.getString("received_by_name"),
            "inspectedByName", rs.getString("inspected_by_name"),
            "completedByName", rs.getString("completed_by_name"),
            "createdAt", number(rs, "created_ms"),
            "updatedAt", number(rs, "updated_ms")
        );
    }

    private OrderRow loadAuthorizedOrder(String orderId, AuthPrincipal principal, String guestToken) {
        OrderRow order = jdbc.sql("""
            select id,order_number,user_id,email,status,payment_status,policy_snapshot_json::text policy_json,updated_at
            from customer_orders where id=:id
            """).param("id", orderId).query((rs, rowNum) -> new OrderRow(
                rs.getString("id"), rs.getString("order_number"), rs.getString("user_id"),
                rs.getString("email"), rs.getString("status"), rs.getString("payment_status"),
                rs.getString("policy_json"), rs.getTimestamp("updated_at").toInstant()
            )).optional().orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "ORDER_NOT_FOUND", "Không tìm thấy đơn hàng."));

        boolean isMember = principal != null && order.userId() != null && principal.id().equals(order.userId());
        if (isMember) return order;
        if (guestToken != null && !guestToken.isBlank()) {
            if (jwtService.verifyGuestOrderToken(order.id(), order.email(), guestToken)) return order;
            String hash = jwtService.hash(guestToken);
            Boolean validDb = jdbc.sql("""
                select exists(select 1 from guest_order_access_tokens
                where order_id=:oid and token_hash=:hash and revoked_at is null and expires_at>now())
                """).params(Map.of("oid", order.id(), "hash", hash)).query(Boolean.class).single();
            if (Boolean.TRUE.equals(validDb)) return order;
        }
        throw new ApiException(HttpStatus.NOT_FOUND, "ORDER_NOT_FOUND", "Không tìm thấy đơn hàng hoặc phiên truy cập không hợp lệ.");
    }

    private List<OrderItemRow> loadOrderItems(String orderId) {
        return jdbc.sql("""
            select oi.id,oi.variant_id,pv.product_id,oi.sku,oi.product_name,oi.variant_name,oi.image_url,
              oi.quantity,oi.total_cents
            from order_items oi
            left join product_variants pv on pv.id=oi.variant_id
            where oi.order_id=:oid order by oi.created_at
            """).param("oid", orderId).query((rs, rowNum) -> new OrderItemRow(
                rs.getString("id"), rs.getString("variant_id"), rs.getString("product_id"),
                rs.getString("sku"), rs.getString("product_name"), rs.getString("variant_name"),
                rs.getString("image_url"), rs.getInt("quantity"), rs.getLong("total_cents")
            )).list();
    }

    private ReturnRow lockReturn(String returnId) {
        return jdbc.sql("""
            select id,rma_number,order_id,email,type,status,fee_payer,return_shipping_fee_cents,refund_amount_cents
            from return_requests where id=:id for update
            """).param("id", returnId).query((rs, rowNum) -> new ReturnRow(
                rs.getString("id"), rs.getString("rma_number"), rs.getString("order_id"),
                rs.getString("email"), rs.getString("type"), rs.getString("status"),
                rs.getString("fee_payer"), rs.getLong("return_shipping_fee_cents"), rs.getLong("refund_amount_cents")
            )).optional().orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "RETURN_NOT_FOUND", "Không tìm thấy yêu cầu đổi trả."));
    }

    private int policyReturnWindowDays(String policyJson) {
        if (policyJson != null && !policyJson.isBlank()) {
            try {
                Map<String, Object> map = objectMapper.readValue(policyJson, new TypeReference<>() {});
                Object days = map.get("returnWindowDays");
                if (days instanceof Number num && num.intValue() > 0) return num.intValue();
            } catch (JacksonException ignored) {}
        }
        return settings.current().returnWindowDays();
    }

    private static boolean isStoreFault(String reason) {
        if (reason == null) return false;
        String lower = reason.toLowerCase(Locale.ROOT);
        for (String hint : STORE_FAULT_HINTS) {
            if (lower.contains(hint)) return true;
        }
        return false;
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
            values(:id,:actor,:action,'return_request',:entityId,cast(:before as jsonb),cast(:after as jsonb),:corr)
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

    public record ReturnLineInput(String orderItemId, int quantity, String exchangeVariantId) {}
    public record CreateReturnCommand(String type, String reason, String customerNote, List<ReturnLineInput> items) {}
    public record ApproveCommand(String feePayer, Long returnShippingFeeCents, String note) {}
    public record InspectLineInput(String itemId, String condition, String restockWarehouseId, String note) {}
    public record InspectCommand(List<InspectLineInput> items, String feePayer, Long returnShippingFeeCents, String inspectionNote) {}
    private record OrderRow(String id, String orderNumber, String userId, String email, String status, String paymentStatus, String policyJson, Instant updatedAt) {}
    private record OrderItemRow(String id, String variantId, String productId, String sku, String productName, String variantName, String imageUrl, int quantity, long totalCents) {
        long unitNetCents() { return quantity > 0 ? totalCents / quantity : totalCents; }
    }
    private record ResolvedReturnLine(String orderItemId, String variantId, int quantity, String exchangeVariantId, long unitNetCents, long lineRefundCents) {}
    private record ReturnRow(String id, String rmaNumber, String orderId, String email, String type, String status, String feePayer, long returnShippingFeeCents, long refundAmountCents) {}
    private record ReturnItemRow(String id, String orderItemId, String variantId, int quantity, String exchangeVariantId, long lineRefundCents, boolean restocked) {}
}
