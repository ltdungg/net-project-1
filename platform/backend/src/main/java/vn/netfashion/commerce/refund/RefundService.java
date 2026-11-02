package vn.netfashion.commerce.refund;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.netfashion.commerce.account.AccountService;
import vn.netfashion.commerce.auth.AuthPrincipal;
import vn.netfashion.commerce.common.ApiException;
import vn.netfashion.commerce.common.Maps;

@Service
public class RefundService {
    private final JdbcClient jdbc;
    private final AccountService accounts;
    private final ObjectMapper objectMapper;

    public RefundService(JdbcClient jdbc, AccountService accounts, ObjectMapper objectMapper) {
        this.jdbc = jdbc;
        this.accounts = accounts;
        this.objectMapper = objectMapper;
    }

    @Transactional(readOnly = true)
    public Map<String, Object> list(String statusFilter, String search) {
        String normStatus = statusFilter == null || statusFilter.isBlank() ? null : statusFilter.trim().toLowerCase(Locale.ROOT);
        String pattern = search == null || search.isBlank() ? null : "%" + search.trim().toLowerCase(Locale.ROOT) + "%";

        List<Map<String, Object>> items = jdbc.sql("""
            select r.id,r.refund_number,r.order_id,o.order_number,o.email,o.payment_status order_payment_status,
              r.payment_id,p.provider,p.method payment_method,p.amount_cents paid_amount_cents,p.refunded_amount_cents,
              r.return_request_id,r.fulfillment_id,r.reason,r.amount_cents,r.method,r.status,
              r.provider_refund_id,r.failure_code,r.failure_message,
              u_req.full_name requested_by_name,u_app.full_name approved_by_name,u_proc.full_name processed_by_name,
              extract(epoch from r.approved_at)*1000 approved_ms,
              extract(epoch from r.processed_at)*1000 processed_ms,
              extract(epoch from r.failed_at)*1000 failed_ms,
              extract(epoch from r.created_at)*1000 created_ms
            from refunds r
            join customer_orders o on o.id=r.order_id
            left join payments p on p.id=r.payment_id
            left join users u_req on u_req.id=r.requested_by
            left join users u_app on u_app.id=r.approved_by
            left join users u_proc on u_proc.id=r.processed_by
            where (cast(:status as text) is null or r.status=cast(:status as text))
              and (cast(:pattern as text) is null or lower(r.refund_number) like cast(:pattern as text) or lower(o.order_number) like cast(:pattern as text) or lower(o.email) like cast(:pattern as text))
            order by case when r.status in ('requested','approved','failed') then 0 else 1 end, r.created_at desc
            limit 150
            """).params(Maps.of("status", normStatus, "pattern", pattern)).query((rs, rowNum) -> Maps.of(
                "id", rs.getString("id"),
                "refundNumber", rs.getString("refund_number"),
                "orderId", rs.getString("order_id"),
                "orderNumber", rs.getString("order_number"),
                "email", rs.getString("email"),
                "orderPaymentStatus", rs.getString("order_payment_status"),
                "paymentId", rs.getString("payment_id"),
                "provider", rs.getString("provider"),
                "paymentMethod", rs.getString("payment_method"),
                "paidAmountCents", (Long) rs.getObject("paid_amount_cents"),
                "refundedAmountCents", (Long) rs.getObject("refunded_amount_cents"),
                "returnRequestId", rs.getString("return_request_id"),
                "fulfillmentId", rs.getString("fulfillment_id"),
                "reason", rs.getString("reason"),
                "amountCents", rs.getLong("amount_cents"),
                "method", rs.getString("method"),
                "status", rs.getString("status"),
                "providerRefundId", rs.getString("provider_refund_id"),
                "failureCode", rs.getString("failure_code"),
                "failureMessage", rs.getString("failure_message"),
                "requestedByName", rs.getString("requested_by_name"),
                "approvedByName", rs.getString("approved_by_name"),
                "processedByName", rs.getString("processed_by_name"),
                "approvedAt", number(rs, "approved_ms"),
                "processedAt", number(rs, "processed_ms"),
                "failedAt", number(rs, "failed_ms"),
                "createdAt", number(rs, "created_ms")
            )).list();

        Map<String, Object> summary = jdbc.sql("""
            select count(*) total,
              count(*) filter(where status='requested') requested_count,
              count(*) filter(where status='approved') approved_count,
              count(*) filter(where status='succeeded') succeeded_count,
              count(*) filter(where status='failed') failed_count,
              coalesce(sum(amount_cents) filter(where status in ('requested','approved','processing')),0) pending_amount_cents,
              coalesce(sum(amount_cents) filter(where status='succeeded'),0) succeeded_amount_cents
            from refunds
            """).query((rs, rowNum) -> Maps.of(
                "total", rs.getLong("total"),
                "requested", rs.getLong("requested_count"),
                "approved", rs.getLong("approved_count"),
                "succeeded", rs.getLong("succeeded_count"),
                "failed", rs.getLong("failed_count"),
                "pendingAmountCents", rs.getLong("pending_amount_cents"),
                "succeededAmountCents", rs.getLong("succeeded_amount_cents")
            )).single();

        return Maps.of("items", items, "total", items.size(), "summary", summary);
    }

    @Transactional
    public Map<String, Object> create(CreateCommand cmd, AuthPrincipal actor, String correlationId) {
        if (actor != null) accounts.ensure(actor);
        String refundId = createInternal(
            cmd.orderId(),
            cmd.returnRequestId(),
            cmd.fulfillmentId(),
            cmd.amountCents(),
            cmd.reason(),
            cmd.method(),
            actor == null ? null : actor.id(),
            correlationId
        );
        return detail(refundId);
    }

    @Transactional
    public String createSystemRefundRequest(
        String orderId,
        String returnRequestId,
        String fulfillmentId,
        long amountCents,
        String reason,
        String actorId
    ) {
        if (fulfillmentId != null && !fulfillmentId.isBlank()) {
            String existing = jdbc.sql("""
                select id from refunds
                where fulfillment_id=:fid and status in ('requested','approved','processing','succeeded')
                limit 1
                """).param("fid", fulfillmentId).query(String.class).optional().orElse(null);
            if (existing != null) return existing;
        }
        return createInternal(orderId, returnRequestId, fulfillmentId, amountCents, reason, "original_method", actorId, null);
    }

    private String createInternal(
        String orderId,
        String returnRequestId,
        String fulfillmentId,
        long amountCents,
        String reason,
        String method,
        String actorId,
        String correlationId
    ) {
        if (amountCents <= 0) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "REFUND_AMOUNT_INVALID", "Số tiền hoàn phải lớn hơn 0.");
        }
        OrderPaymentRow op = jdbc.sql("""
            select o.id order_id,o.order_number,o.email,o.payment_status,
              p.id payment_id,p.status payment_state,p.amount_cents,p.refunded_amount_cents,p.method pay_method
            from customer_orders o
            join payments p on p.order_id=o.id
            where o.id=:orderId and p.status in ('succeeded','refunded')
            order by p.created_at asc
            limit 1
            for update of o,p
            """).param("orderId", orderId).query((rs, rowNum) -> new OrderPaymentRow(
                rs.getString("order_id"), rs.getString("order_number"), rs.getString("email"), rs.getString("payment_status"),
                rs.getString("payment_id"), rs.getString("payment_state"), rs.getLong("amount_cents"),
                rs.getLong("refunded_amount_cents"), rs.getString("pay_method")
            )).optional().orElseThrow(() -> new ApiException(
                HttpStatus.CONFLICT,
                "PAYMENT_NOT_REFUNDABLE",
                "Đơn hàng chưa có khoản thanh toán thành công để hoàn tiền."
            ));

        long reservedOrDone = jdbc.sql("""
            select coalesce(sum(amount_cents),0)
            from refunds
            where payment_id=:pid and status in ('requested','approved','processing','succeeded')
            """).param("pid", op.paymentId()).query(Long.class).single();

        long maxRefundable = Math.max(0L, op.amountCents() - reservedOrDone);
        if (amountCents > maxRefundable) {
            throw new ApiException(
                HttpStatus.UNPROCESSABLE_ENTITY,
                "REFUND_EXCEEDS_PAID",
                "Số tiền hoàn vượt quá số tiền còn có thể hoàn (" + maxRefundable + "đ)."
            );
        }

        String id = UUID.randomUUID().toString();
        String number = "RF-" + DateTimeFormatter.ofPattern("yyMMdd").withZone(ZoneOffset.UTC).format(Instant.now())
            + "-" + UUID.randomUUID().toString().substring(0, 6).toUpperCase(Locale.ROOT);
        String resolvedMethod = method == null || method.isBlank() ? op.payMethod() : method.trim();

        jdbc.sql("""
            insert into refunds(id,refund_number,order_id,payment_id,return_request_id,fulfillment_id,reason,amount_cents,method,status,requested_by)
            values(:id,:num,:orderId,:payId,:retId,:fulId,:reason,:amount,:method,'requested',:actor)
            """).params(Maps.of(
                "id", id,
                "num", number,
                "orderId", orderId,
                "payId", op.paymentId(),
                "retId", returnRequestId,
                "fulId", fulfillmentId,
                "reason", reason == null || reason.isBlank() ? "Hoàn tiền theo yêu cầu" : reason.trim(),
                "amount", amountCents,
                "method", resolvedMethod,
                "actor", actorId
            )).update();

        if (Set.of("paid", "authorized", "partially_refunded").contains(op.orderPaymentStatus())) {
            jdbc.sql("update customer_orders set payment_status='refund_pending',updated_at=now() where id=:id")
                .param("id", orderId).update();
        }

        enqueueOutbox(orderId, "refund.requested", Maps.of("refundNumber", number, "orderNumber", op.orderNumber(), "email", op.email(), "amountCents", amountCents));
        audit(actorId, "refund.create", id, null, Maps.of("refundNumber", number, "amountCents", amountCents), correlationId);
        return id;
    }

    @Transactional
    public Map<String, Object> approve(String refundId, AuthPrincipal actor, String correlationId) {
        accounts.ensure(actor);
        RefundRow row = lockRefund(refundId);
        if (!"requested".equals(row.status())) {
            throw new ApiException(HttpStatus.CONFLICT, "REFUND_INVALID_STATE", "Chỉ có thể duyệt yêu cầu hoàn tiền đang ở trạng thái chờ duyệt.");
        }
        jdbc.sql("update refunds set status='approved',approved_by=:actor,approved_at=now(),updated_at=now() where id=:id")
            .params(Map.of("actor", actor.id(), "id", refundId)).update();
        audit(actor.id(), "refund.approve", refundId, Maps.of("status", row.status()), Maps.of("status", "approved"), correlationId);
        return detail(refundId);
    }

    @Transactional
    public Map<String, Object> reject(String refundId, String note, AuthPrincipal actor, String correlationId) {
        accounts.ensure(actor);
        RefundRow row = lockRefund(refundId);
        if (!Set.of("requested", "approved", "failed").contains(row.status())) {
            throw new ApiException(HttpStatus.CONFLICT, "REFUND_INVALID_STATE", "Không thể từ chối yêu cầu hoàn tiền ở trạng thái hiện tại.");
        }
        jdbc.sql("""
            update refunds set status='rejected',failure_message=:note,processed_by=:actor,updated_at=now()
            where id=:id
            """).params(Maps.of("note", note, "actor", actor.id(), "id", refundId)).update();
        reconcileOrderPaymentStatus(row.orderId(), row.paymentId());
        audit(actor.id(), "refund.reject", refundId, Maps.of("status", row.status()), Maps.of("status", "rejected", "note", note), correlationId);
        return detail(refundId);
    }

    @Transactional
    public Map<String, Object> process(String refundId, boolean simulateFailure, String failureMessage, AuthPrincipal actor, String correlationId) {
        accounts.ensure(actor);
        RefundRow row = lockRefund(refundId);
        if (!Set.of("requested", "approved", "failed").contains(row.status())) {
            throw new ApiException(HttpStatus.CONFLICT, "REFUND_INVALID_STATE", "Yêu cầu hoàn tiền không ở trạng thái có thể thực thi.");
        }

        if (simulateFailure) {
            jdbc.sql("""
                update refunds
                set status='failed',failure_code='PROVIDER_REJECTED',
                    failure_message=:msg,processed_by=:actor,failed_at=now(),updated_at=now()
                where id=:id
                """).params(Maps.of(
                    "msg", failureMessage == null || failureMessage.isBlank() ? "Cổng thanh toán tạm thời từ chối giao dịch hoàn." : failureMessage.trim(),
                    "actor", actor.id(),
                    "id", refundId
                )).update();
            enqueueOutbox(row.orderId(), "refund.failed", Maps.of("refundNumber", row.refundNumber(), "orderNumber", row.orderNumber(), "email", row.email(), "amountCents", row.amountCents()));
            audit(actor.id(), "refund.process_failed", refundId, Maps.of("status", row.status()), Maps.of("status", "failed"), correlationId);
            return detail(refundId);
        }

        String providerRef = "RFD-" + UUID.randomUUID().toString().substring(0, 10).toUpperCase(Locale.ROOT);
        jdbc.sql("""
            update refunds
            set status='succeeded',provider_refund_id=:ref,failure_code=null,failure_message=null,
                approved_by=coalesce(approved_by,:actor),approved_at=coalesce(approved_at,now()),
                processed_by=:actor,processed_at=now(),updated_at=now()
            where id=:id
            """).params(Map.of("ref", providerRef, "actor", actor.id(), "id", refundId)).update();

        jdbc.sql("""
            update payments
            set refunded_amount_cents=refunded_amount_cents+:amt,
                status=case when refunded_amount_cents+:amt>=amount_cents then 'refunded' else status end,
                updated_at=now()
            where id=:pid
            """).params(Map.of("amt", row.amountCents(), "pid", row.paymentId())).update();

        reconcileOrderPaymentStatus(row.orderId(), row.paymentId());

        enqueueOutbox(row.orderId(), "refund.succeeded", Maps.of(
            "refundNumber", row.refundNumber(),
            "orderNumber", row.orderNumber(),
            "email", row.email(),
            "amountCents", row.amountCents(),
            "providerRefundId", providerRef
        ));
        audit(actor.id(), "refund.process_succeeded", refundId, Maps.of("status", row.status()), Maps.of("status", "succeeded", "providerRefundId", providerRef), correlationId);
        return detail(refundId);
    }

    private void reconcileOrderPaymentStatus(String orderId, String paymentId) {
        Map<String, Object> pay = jdbc.sql("select amount_cents,refunded_amount_cents from payments where id=:pid")
            .param("pid", paymentId).query((rs, rowNum) -> Maps.of(
                "amount", rs.getLong("amount_cents"),
                "refunded", rs.getLong("refunded_amount_cents")
            )).single();
        long pendingCount = jdbc.sql("""
            select count(*) from refunds
            where order_id=:oid and status in ('requested','approved','processing','failed')
            """).param("oid", orderId).query(Long.class).single();

        long amount = (Long) pay.get("amount");
        long refunded = (Long) pay.get("refunded");
        String nextStatus;
        if (pendingCount > 0) {
            nextStatus = "refund_pending";
        } else if (refunded >= amount && amount > 0) {
            nextStatus = "refunded";
        } else if (refunded > 0) {
            nextStatus = "partially_refunded";
        } else {
            nextStatus = "paid";
        }

        jdbc.sql("update customer_orders set payment_status=:ps,updated_at=now() where id=:oid")
            .params(Map.of("ps", nextStatus, "oid", orderId)).update();
    }

    public Map<String, Object> detail(String refundId) {
        return jdbc.sql("""
            select r.id,r.refund_number,r.order_id,o.order_number,o.email,r.payment_id,r.return_request_id,r.fulfillment_id,
              r.reason,r.amount_cents,r.method,r.status,r.provider_refund_id,r.failure_code,r.failure_message,
              extract(epoch from r.approved_at)*1000 approved_ms,
              extract(epoch from r.processed_at)*1000 processed_ms,
              extract(epoch from r.failed_at)*1000 failed_ms,
              extract(epoch from r.created_at)*1000 created_ms
            from refunds r
            join customer_orders o on o.id=r.order_id
            where r.id=:id
            """).param("id", refundId).query((rs, rowNum) -> Maps.of(
                "id", rs.getString("id"),
                "refundNumber", rs.getString("refund_number"),
                "orderId", rs.getString("order_id"),
                "orderNumber", rs.getString("order_number"),
                "email", rs.getString("email"),
                "paymentId", rs.getString("payment_id"),
                "returnRequestId", rs.getString("return_request_id"),
                "fulfillmentId", rs.getString("fulfillment_id"),
                "reason", rs.getString("reason"),
                "amountCents", rs.getLong("amount_cents"),
                "method", rs.getString("method"),
                "status", rs.getString("status"),
                "providerRefundId", rs.getString("provider_refund_id"),
                "failureCode", rs.getString("failure_code"),
                "failureMessage", rs.getString("failure_message"),
                "approvedAt", number(rs, "approved_ms"),
                "processedAt", number(rs, "processed_ms"),
                "failedAt", number(rs, "failed_ms"),
                "createdAt", number(rs, "created_ms")
            )).optional().orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "REFUND_NOT_FOUND", "Không tìm thấy yêu cầu hoàn tiền."));
    }

    private RefundRow lockRefund(String refundId) {
        return jdbc.sql("""
            select r.id,r.refund_number,r.order_id,r.payment_id,r.amount_cents,r.status,o.order_number,o.email
            from refunds r join customer_orders o on o.id=r.order_id
            where r.id=:id for update of r
            """).param("id", refundId).query((rs, rowNum) -> new RefundRow(
                rs.getString("id"), rs.getString("refund_number"), rs.getString("order_id"),
                rs.getString("payment_id"), rs.getLong("amount_cents"), rs.getString("status"),
                rs.getString("order_number"), rs.getString("email")
            )).optional().orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "REFUND_NOT_FOUND", "Không tìm thấy yêu cầu hoàn tiền."));
    }

    private void enqueueOutbox(String orderId, String eventType, Map<String, Object> payload) {
        jdbc.sql("""
            insert into outbox_events(id,aggregate_type,aggregate_id,event_type,payload_json)
            values(:id,'order',:orderId,:type,cast(:payload as jsonb))
            """).params(Map.of("id", UUID.randomUUID().toString(), "orderId", orderId, "type", eventType, "payload", toJson(payload))).update();
    }

    private void audit(String actorId, String action, String entityId, Object before, Object after, String correlationId) {
        jdbc.sql("""
            insert into audit_logs(id,actor_user_id,action,entity_type,entity_id,before_json,after_json,correlation_id)
            values(:id,:actor,:action,'refund',:entityId,cast(:before as jsonb),cast(:after as jsonb),:corr)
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

    private String toJson(Object val) {
        try { return objectMapper.writeValueAsString(val); }
        catch (JacksonException e) { return "{}"; }
    }

    private Long number(java.sql.ResultSet rs, String col) throws java.sql.SQLException {
        java.math.BigDecimal v = rs.getBigDecimal(col);
        return v == null ? null : v.longValue();
    }

    public record CreateCommand(String orderId, String returnRequestId, String fulfillmentId, long amountCents, String reason, String method) {}
    private record OrderPaymentRow(String orderId, String orderNumber, String email, String orderPaymentStatus, String paymentId, String paymentStatus, long amountCents, long refundedAmountCents, String payMethod) {}
    private record RefundRow(String id, String refundNumber, String orderId, String paymentId, long amountCents, String status, String orderNumber, String email) {}
}
