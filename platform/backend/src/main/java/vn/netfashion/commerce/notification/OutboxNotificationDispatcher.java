package vn.netfashion.commerce.notification;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
public class OutboxNotificationDispatcher {
    private static final Logger log = LoggerFactory.getLogger(OutboxNotificationDispatcher.class);
    private static final int MAX_ATTEMPTS = 5;

    private final JdbcClient jdbc;
    private final EmailNotificationService emails;
    private final ObjectMapper objectMapper;

    public OutboxNotificationDispatcher(JdbcClient jdbc, EmailNotificationService emails, ObjectMapper objectMapper) {
        this.jdbc = jdbc;
        this.emails = emails;
        this.objectMapper = objectMapper;
    }

    @Scheduled(fixedDelay = 10000, initialDelay = 10000)
    public void scheduledDispatch() {
        try {
            dispatchBatch(25);
        } catch (Exception exception) {
            log.warn("Outbox notification dispatch encountered error", exception);
        }
    }

    @Transactional
    public int dispatchBatch(int limit) {
        List<OutboxRow> rows = jdbc.sql("""
            select id,aggregate_type,aggregate_id,event_type,payload_json,attempts
            from outbox_events
            where status='pending' and available_at<=now()
            order by created_at asc
            limit :limit
            for update skip locked
            """)
            .param("limit", Math.min(Math.max(limit, 1), 100))
            .query((rs, rowNum) -> new OutboxRow(
                rs.getString("id"),
                rs.getString("aggregate_type"),
                rs.getString("aggregate_id"),
                rs.getString("event_type"),
                rs.getString("payload_json"),
                rs.getInt("attempts")
            ))
            .list();

        for (OutboxRow row : rows) {
            try {
                handleEvent(row);
                jdbc.sql("""
                    update outbox_events
                    set status='processed',processed_at=now(),last_error=null
                    where id=:id
                    """).param("id", row.id()).update();
            } catch (Exception exception) {
                int nextAttempts = row.attempts() + 1;
                String nextStatus = nextAttempts >= MAX_ATTEMPTS ? "dead_letter" : "pending";
                long delaySeconds = Math.min(3600L, 30L * (1L << Math.min(nextAttempts, 6)));
                jdbc.sql("""
                    update outbox_events
                    set status=:status,
                        attempts=:attempts,
                        available_at=now()+make_interval(secs => :delay),
                        last_error=:err
                    where id=:id
                    """)
                    .param("id", row.id())
                    .param("status", nextStatus)
                    .param("attempts", nextAttempts)
                    .param("delay", delaySeconds)
                    .param("err", exception.getMessage() == null ? "Dispatch failed" : exception.getMessage().substring(0, Math.min(500, exception.getMessage().length())))
                    .update();
            }
        }
        return rows.size();
    }

    private void handleEvent(OutboxRow row) {
        Map<String, Object> payload = parsePayload(row.payloadJson());
        String eventType = row.eventType();
        if (eventType.startsWith("user.")) {
            // AuthService dispatches raw-token emails synchronously so raw tokens are never stored in outbox_events.
            return;
        }
        OrderContact order = lookupOrderContact(row.aggregateType(), row.aggregateId(), payload);
        if (order == null || order.email() == null || order.email().isBlank()) {
            return;
        }
        switch (eventType) {
            case "order.created" -> emails.sendTransactionalOrderEmail(
                row.id(), order.email(), "order.confirmed",
                "Xác nhận đơn hàng " + order.orderNumber(),
                "Đơn hàng " + order.orderNumber() + " đã được ghi nhận",
                "Cảm ơn bạn đã đặt hàng tại NÉT. Tổng giá trị đơn: " + formatVnd(order.grandTotalCents()) + ". Bạn có thể theo dõi trạng thái xử lý và giao hàng bất kỳ lúc nào qua liên kết bên dưới.",
                order.id(), order.orderNumber()
            );
            case "order.status.changed" -> {
                String toStatus = String.valueOf(payload.getOrDefault("toStatus", ""));
                if ("cancelled".equals(toStatus)) {
                    String reason = String.valueOf(payload.getOrDefault("reason", "Theo yêu cầu hủy đơn"));
                    emails.sendTransactionalOrderEmail(
                        row.id(), order.email(), "order.cancelled",
                        "Đơn hàng " + order.orderNumber() + " đã được hủy",
                        "Thông báo hủy đơn hàng " + order.orderNumber(),
                        "Đơn hàng của bạn đã được chuyển sang trạng thái đã hủy. Lý do: " + reason + ". Nếu bạn đã thanh toán trước đó, yêu cầu hoàn tiền sẽ được xử lý và thông báo riêng.",
                        order.id(), order.orderNumber()
                    );
                }
            }
            case "order.payment_expired" -> emails.sendTransactionalOrderEmail(
                row.id(), order.email(), "order.payment_expired",
                "Đơn hàng " + order.orderNumber() + " đã hết hạn thanh toán",
                "Đơn hàng " + order.orderNumber() + " đã tự động hủy do quá hạn",
                "Thời hạn giữ hàng cho đơn chưa thanh toán đã hết. Nếu bạn vẫn muốn mua sản phẩm, vui lòng đặt lại đơn hàng mới.",
                order.id(), order.orderNumber()
            );
            case "fulfillment.status.changed" -> {
                Object dataObj = payload.get("data");
                String toStatus = dataObj instanceof Map<?, ?> m && m.get("toStatus") != null
                    ? String.valueOf(m.get("toStatus"))
                    : String.valueOf(payload.getOrDefault("toStatus", ""));
                String shipmentNumber = String.valueOf(payload.getOrDefault("shipmentNumber", ""));
                if ("shipped".equals(toStatus)) {
                    emails.sendTransactionalOrderEmail(
                        row.id(), order.email(), "fulfillment.shipped",
                        "Đơn hàng " + order.orderNumber() + " đã bàn giao vận chuyển",
                        "Kiện hàng " + shipmentNumber + " đang trên đường giao đến bạn",
                        "Đơn vị vận chuyển đã tiếp nhận kiện hàng thuộc đơn " + order.orderNumber() + ". Vui lòng chú ý điện thoại khi người giao liên hệ.",
                        order.id(), order.orderNumber()
                    );
                } else if ("delivered".equals(toStatus)) {
                    emails.sendTransactionalOrderEmail(
                        row.id(), order.email(), "fulfillment.delivered",
                        "Đơn hàng " + order.orderNumber() + " đã giao thành công",
                        "Kiện hàng " + shipmentNumber + " đã giao thành công",
                        "Cảm ơn bạn đã mua sắm. Bạn có thể đánh giá sản phẩm hoặc gửi yêu cầu đổi size/trả hàng trong thời hạn chính sách nếu cần.",
                        order.id(), order.orderNumber()
                    );
                } else if ("failed".equals(toStatus)) {
                    emails.sendTransactionalOrderEmail(
                        row.id(), order.email(), "fulfillment.failed",
                        "Giao hàng không thành công — Đơn " + order.orderNumber(),
                        "Kiện hàng " + shipmentNumber + " gặp sự cố khi giao",
                        "Đơn vị vận chuyển chưa thể giao thành công kiện hàng này. Đội ngũ NÉT sẽ liên hệ hẹn giao lại hoặc hỗ trợ xử lý tiếp theo.",
                        order.id(), order.orderNumber()
                    );
                } else if ("returned".equals(toStatus)) {
                    emails.sendTransactionalOrderEmail(
                        row.id(), order.email(), "fulfillment.returned",
                        "Cập nhật hoàn trả — Đơn " + order.orderNumber(),
                        "Kiện hàng " + shipmentNumber + " đã được hoàn về kho",
                        "Kiện hàng thuộc đơn " + order.orderNumber() + " đã hoàn về kho. Bộ phận tài chính sẽ đối soát và xử lý hoàn tiền (nếu có).",
                        order.id(), order.orderNumber()
                    );
                }
            }
            case "payment.succeeded" -> emails.sendTransactionalOrderEmail(
                row.id(), order.email(), "payment.succeeded",
                "Thanh toán thành công — Đơn " + order.orderNumber(),
                "Đã xác nhận thanh toán cho đơn hàng " + order.orderNumber(),
                "Khoản thanh toán của bạn đã được xác nhận. Đơn hàng đang được chuẩn bị để bàn giao vận chuyển.",
                order.id(), order.orderNumber()
            );
            case "payment.refunded", "refund.completed" -> emails.sendTransactionalOrderEmail(
                row.id(), order.email(), "refund.completed",
                "Hoàn tiền thành công — Đơn " + order.orderNumber(),
                "Khoản hoàn tiền cho đơn " + order.orderNumber() + " đã hoàn tất",
                "Giao dịch hoàn tiền của bạn đã được xử lý thành công. Vui lòng kiểm tra số dư tài khoản/ngân hàng tương ứng.",
                order.id(), order.orderNumber()
            );
            case "refund.failed" -> emails.sendTransactionalOrderEmail(
                row.id(), order.email(), "refund.failed",
                "Cần xác nhận thông tin hoàn tiền — Đơn " + order.orderNumber(),
                "Giao dịch hoàn tiền tạm thời chưa thành công",
                "Bộ phận tài chính ghi nhận giao dịch hoàn tiền bị từ chối hoặc lỗi. Vui lòng liên hệ hỗ trợ để xác nhận lại thông tin nhận tiền.",
                order.id(), order.orderNumber()
            );
            default -> {
                // Other domain events do not require customer email notifications.
            }
        }
    }

    private OrderContact lookupOrderContact(String aggregateType, String aggregateId, Map<String, Object> payload) {
        String orderId = "order".equals(aggregateType) ? aggregateId : stringOrNull(payload.get("orderId"));
        if (orderId == null && "fulfillment".equals(aggregateType)) {
            orderId = jdbc.sql("select order_id from fulfillments where id=:id")
                .param("id", aggregateId).query(String.class).optional().orElse(null);
        }
        if (orderId == null && "payment".equals(aggregateType)) {
            orderId = jdbc.sql("select order_id from payments where id=:id")
                .param("id", aggregateId).query(String.class).optional().orElse(null);
        }
        if (orderId == null) return null;
        return jdbc.sql("select id,order_number,email,grand_total_cents from customer_orders where id=:id")
            .param("id", orderId)
            .query((rs, rowNum) -> new OrderContact(
                rs.getString("id"),
                rs.getString("order_number"),
                rs.getString("email"),
                rs.getLong("grand_total_cents")
            ))
            .optional()
            .orElse(null);
    }

    private Map<String, Object> parsePayload(String json) {
        if (json == null || json.isBlank()) return Map.of();
        try {
            return objectMapper.readValue(json, new TypeReference<>() {});
        } catch (Exception ignored) {
            return Map.of();
        }
    }

    private static String stringOrNull(Object val) {
        return val == null ? null : String.valueOf(val);
    }

    private static String formatVnd(long cents) {
        return String.format(java.util.Locale.forLanguageTag("vi-VN"), "%,dđ", cents).replace(',', '.');
    }

    private record OutboxRow(String id, String aggregateType, String aggregateId, String eventType, String payloadJson, int attempts) {}
    private record OrderContact(String id, String orderNumber, String email, long grandTotalCents) {}
}
