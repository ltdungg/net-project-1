package vn.netfashion.commerce.notification;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import jakarta.mail.internet.MimeMessage;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.netfashion.commerce.common.ApiException;
import vn.netfashion.commerce.common.Maps;
import vn.netfashion.commerce.config.AppProperties;
import vn.netfashion.commerce.config.MailProperties;
import vn.netfashion.commerce.settings.StoreSettingsService;

@Service
public class EmailNotificationService {
    private static final Logger log = LoggerFactory.getLogger(EmailNotificationService.class);
    private static final ZoneId VN_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final DateTimeFormatter VN_TIME = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm").withZone(VN_ZONE);

    private final JdbcClient jdbc;
    private final ObjectProvider<JavaMailSender> mailSenderProvider;
    private final MailProperties mailProperties;
    private final AppProperties appProperties;
    private final StoreSettingsService settings;
    private final ObjectMapper objectMapper;

    public EmailNotificationService(
        JdbcClient jdbc,
        ObjectProvider<JavaMailSender> mailSenderProvider,
        MailProperties mailProperties,
        AppProperties appProperties,
        StoreSettingsService settings,
        ObjectMapper objectMapper
    ) {
        this.jdbc = jdbc;
        this.mailSenderProvider = mailSenderProvider;
        this.mailProperties = mailProperties;
        this.appProperties = appProperties;
        this.settings = settings;
        this.objectMapper = objectMapper;
    }

    public void sendEmailVerification(String recipientEmail, String fullName, String rawToken, Instant expiresAt, boolean resend) {
        String storeName = settings.current().storeName();
        String url = origin() + "/xac-minh-email?token=" + rawToken;
        String subject = (resend ? "[" + storeName + "] Gửi lại liên kết xác minh tài khoản" : "[" + storeName + "] Xác minh tài khoản của bạn");
        String bodyText = """
            Xin chào %s,

            Vui lòng xác minh địa chỉ email của bạn tại %s bằng liên kết sau:
            %s

            Liên kết có hiệu lực đến: %s (giờ Việt Nam).
            Nếu bạn không thực hiện yêu cầu này, hãy bỏ qua email này.
            """.formatted(safeName(fullName, recipientEmail), storeName, url, VN_TIME.format(expiresAt));
        String bodyHtml = wrapHtml(storeName, subject, """
            <p>Xin chào <strong>%s</strong>,</p>
            <p>Vui lòng nhấn nút bên dưới để hoàn tất xác minh tài khoản tại <strong>%s</strong>:</p>
            <p style="margin:20px 0;"><a href="%s" style="background:#171615;color:#fff;padding:12px 20px;border-radius:999px;text-decoration:none;display:inline-block;">Xác minh email</a></p>
            <p>Hoặc sao chép liên kết: <a href="%s">%s</a></p>
            <p style="color:#666;font-size:13px;">Liên kết hết hạn vào %s (giờ Việt Nam).</p>
            """.formatted(escapeHtml(safeName(fullName, recipientEmail)), escapeHtml(storeName), escapeHtml(url), escapeHtml(url), escapeHtml(url), VN_TIME.format(expiresAt)));
        deliver(null, recipientEmail, resend ? "auth.verify_email_resend" : "auth.verify_email", subject, bodyText, bodyHtml, Map.of("expiresAt", expiresAt.toString()));
    }

    public void sendEmailVerifiedWelcome(String recipientEmail, String fullName) {
        String storeName = settings.current().storeName();
        String subject = "[" + storeName + "] Tài khoản đã được xác minh";
        String bodyText = """
            Xin chào %s,

            Email của bạn đã được xác minh thành công tại %s. Bạn có thể đăng nhập và mua sắm ngay tại %s.
            """.formatted(safeName(fullName, recipientEmail), storeName, origin());
        deliver(null, recipientEmail, "auth.email_verified", subject, bodyText, wrapHtml(storeName, subject, "<p>" + escapeHtml(bodyText).replace("\n", "<br/>") + "</p>"), Map.of());
    }

    public void sendPasswordReset(String recipientEmail, String fullName, String rawToken, Instant expiresAt) {
        String storeName = settings.current().storeName();
        String url = origin() + "/dat-lai-mat-khau?token=" + rawToken;
        String subject = "[" + storeName + "] Đặt lại mật khẩu tài khoản";
        String bodyText = """
            Xin chào %s,

            Chúng tôi nhận được yêu cầu đặt lại mật khẩu cho tài khoản của bạn.
            Truy cập liên kết sau để tạo mật khẩu mới (hiệu lực đến %s):
            %s

            Nếu bạn không yêu cầu đặt lại mật khẩu, hãy bỏ qua email này.
            """.formatted(safeName(fullName, recipientEmail), VN_TIME.format(expiresAt), url);
        String bodyHtml = wrapHtml(storeName, subject, """
            <p>Xin chào <strong>%s</strong>,</p>
            <p>Nhấn nút bên dưới để đặt lại mật khẩu tài khoản tại <strong>%s</strong>:</p>
            <p style="margin:20px 0;"><a href="%s" style="background:#171615;color:#fff;padding:12px 20px;border-radius:999px;text-decoration:none;display:inline-block;">Đặt lại mật khẩu</a></p>
            <p style="color:#666;font-size:13px;">Liên kết hết hạn vào %s (giờ Việt Nam).</p>
            """.formatted(escapeHtml(safeName(fullName, recipientEmail)), escapeHtml(storeName), escapeHtml(url), VN_TIME.format(expiresAt)));
        deliver(null, recipientEmail, "auth.password_reset", subject, bodyText, bodyHtml, Map.of("expiresAt", expiresAt.toString()));
    }

    public void sendPasswordResetConfirmation(String recipientEmail, String fullName) {
        String storeName = settings.current().storeName();
        String subject = "[" + storeName + "] Mật khẩu đã được thay đổi";
        String bodyText = "Xin chào " + safeName(fullName, recipientEmail) + ", mật khẩu tài khoản của bạn vừa được cập nhật thành công. Nếu không phải bạn thực hiện, vui lòng liên hệ hỗ trợ: " + settings.current().hotline();
        deliver(null, recipientEmail, "auth.password_reset_confirmed", subject, bodyText, wrapHtml(storeName, subject, "<p>" + escapeHtml(bodyText) + "</p>"), Map.of());
    }

    public void sendStaffInvite(String recipientEmail, String fullName, String roleLabel, String rawToken, Instant expiresAt) {
        String storeName = settings.current().storeName();
        String url = origin() + "/dat-lai-mat-khau?token=" + rawToken;
        String subject = "[" + storeName + "] Mời tham gia đội ngũ vận hành (" + roleLabel + ")";
        String bodyText = """
            Xin chào %s,

            Bạn vừa được tạo tài khoản nhân sự với vai trò %s tại %s.
            Vui lòng thiết lập mật khẩu đăng nhập tại liên kết sau (hiệu lực đến %s):
            %s
            """.formatted(safeName(fullName, recipientEmail), roleLabel, storeName, VN_TIME.format(expiresAt), url);
        String bodyHtml = wrapHtml(storeName, subject, """
            <p>Xin chào <strong>%s</strong>,</p>
            <p>Bạn vừa được mời tham gia hệ thống quản trị <strong>%s</strong> với vai trò <strong>%s</strong>.</p>
            <p style="margin:20px 0;"><a href="%s" style="background:#171615;color:#fff;padding:12px 20px;border-radius:999px;text-decoration:none;display:inline-block;">Thiết lập mật khẩu</a></p>
            <p style="color:#666;font-size:13px;">Liên kết hết hạn vào %s.</p>
            """.formatted(escapeHtml(safeName(fullName, recipientEmail)), escapeHtml(storeName), escapeHtml(roleLabel), escapeHtml(url), VN_TIME.format(expiresAt)));
        deliver(null, recipientEmail, "auth.staff_invite", subject, bodyText, bodyHtml, Map.of("role", roleLabel));
    }

    public void sendGuestOrderLookupCode(String recipientEmail, String orderNumber, String orderId, String otpCode, Instant expiresAt) {
        String storeName = settings.current().storeName();
        String lookupUrl = origin() + "/tra-cuu-don-hang?orderNumber=" + orderNumber;
        String subject = "[" + storeName + "] Mã xác minh tra cứu đơn hàng " + orderNumber;
        String bodyText = """
            Xin chào,

            Mã xác minh tra cứu đơn hàng %s của bạn là: %s
            Mã có hiệu lực đến: %s (giờ Việt Nam).
            Truy cập trang tra cứu: %s
            """.formatted(orderNumber, otpCode, VN_TIME.format(expiresAt), lookupUrl);
        String bodyHtml = wrapHtml(storeName, subject, """
            <p>Mã xác minh tra cứu đơn hàng <strong>%s</strong> của bạn là:</p>
            <p style="font-size:28px;font-weight:700;letter-spacing:6px;margin:16px 0;">%s</p>
            <p>Mở trang tra cứu tại <a href="%s">%s</a> và nhập mã trên để xem tiến độ giao hàng, đổi trả và hoàn tiền.</p>
            <p style="color:#666;font-size:13px;">Hiệu lực đến %s.</p>
            """.formatted(escapeHtml(orderNumber), escapeHtml(otpCode), escapeHtml(lookupUrl), escapeHtml(lookupUrl), VN_TIME.format(expiresAt)));
        deliver(null, recipientEmail, "guest.order_lookup_code", subject, bodyText, bodyHtml, Map.of("orderId", orderId, "orderNumber", orderNumber));
    }

    public void sendTransactionalOrderEmail(
        String outboxEventId,
        String recipientEmail,
        String templateCode,
        String subject,
        String headline,
        String bodyParagraph,
        String orderId,
        String orderNumber
    ) {
        if (recipientEmail == null || recipientEmail.isBlank()) return;
        String storeName = settings.current().storeName();
        String trackingUrl = orderId == null ? origin() + "/tra-cuu-don-hang" : origin() + "/don-hang/" + orderId;
        String fullSubject = "[" + storeName + "] " + subject;
        String bodyText = headline + "\n\n" + bodyParagraph + "\n\nTheo dõi đơn hàng: " + trackingUrl + "\nHỗ trợ: " + settings.current().hotline();
        String bodyHtml = wrapHtml(storeName, fullSubject, """
            <h3 style="margin:0 0 12px 0;">%s</h3>
            <p>%s</p>
            <p style="margin:20px 0;"><a href="%s" style="background:#171615;color:#fff;padding:12px 20px;border-radius:999px;text-decoration:none;display:inline-block;">Xem chi tiết đơn hàng %s</a></p>
            <p style="color:#666;font-size:13px;">Cần hỗ trợ? Liên hệ %s (%s) hoặc %s.</p>
            """.formatted(
                escapeHtml(headline),
                escapeHtml(bodyParagraph).replace("\n", "<br/>"),
                escapeHtml(trackingUrl),
                orderNumber == null ? "" : escapeHtml(orderNumber),
                escapeHtml(settings.current().hotline()),
                escapeHtml(settings.current().supportHours()),
                escapeHtml(settings.current().supportEmail())
            ));
        deliver(outboxEventId, recipientEmail, templateCode, fullSubject, bodyText, bodyHtml, Maps.of("orderId", orderId, "orderNumber", orderNumber));
    }

    public Map<String, Object> listDeliveries(String status, String search, int limit, int offset) {
        int safeLimit = Math.min(Math.max(limit, 1), 100);
        int safeOffset = Math.max(offset, 0);
        String normalizedStatus = status == null || status.isBlank() ? null : status.trim().toLowerCase();
        String pattern = search == null || search.isBlank() ? null : "%" + search.trim().toLowerCase() + "%";

        long total = jdbc.sql("""
            select count(*) from notification_deliveries
            where (cast(:status as text) is null or status=cast(:status as text))
              and (cast(:pattern as text) is null or lower(recipient_email) like cast(:pattern as text) or lower(subject) like cast(:pattern as text) or lower(template_code) like cast(:pattern as text))
            """)
            .params(Maps.of("status", normalizedStatus, "pattern", pattern))
            .query(Long.class).single();

        List<Map<String, Object>> items = jdbc.sql("""
            select id,outbox_event_id,channel,recipient_email,template_code,subject,status,
              provider_message_id,error_message,attempts,next_retry_at,sent_at,created_at,updated_at
            from notification_deliveries
            where (cast(:status as text) is null or status=cast(:status as text))
              and (cast(:pattern as text) is null or lower(recipient_email) like cast(:pattern as text) or lower(subject) like cast(:pattern as text) or lower(template_code) like cast(:pattern as text))
            order by created_at desc
            limit :limit offset :offset
            """)
            .params(Maps.of("status", normalizedStatus, "pattern", pattern, "limit", safeLimit, "offset", safeOffset))
            .query((rs, rowNum) -> Maps.of(
                "id", rs.getString("id"),
                "outboxEventId", rs.getString("outbox_event_id"),
                "channel", rs.getString("channel"),
                "recipientEmail", rs.getString("recipient_email"),
                "templateCode", rs.getString("template_code"),
                "subject", rs.getString("subject"),
                "status", rs.getString("status"),
                "providerMessageId", rs.getString("provider_message_id"),
                "errorMessage", rs.getString("error_message"),
                "attempts", rs.getInt("attempts"),
                "nextRetryAt", rs.getTimestamp("next_retry_at") == null ? null : rs.getTimestamp("next_retry_at").toInstant().toString(),
                "sentAt", rs.getTimestamp("sent_at") == null ? null : rs.getTimestamp("sent_at").toInstant().toString(),
                "createdAt", rs.getTimestamp("created_at").toInstant().toString()
            ))
            .list();

        Map<String, Object> counts = jdbc.sql("""
            select
              count(*) total_count,
              count(*) filter (where status='sent') sent_count,
              count(*) filter (where status='failed') failed_count,
              count(*) filter (where status='pending') pending_count
            from notification_deliveries
            """).query((rs, rowNum) -> Maps.of(
                "total", rs.getLong("total_count"),
                "sent", rs.getLong("sent_count"),
                "failed", rs.getLong("failed_count"),
                "pending", rs.getLong("pending_count")
            )).single();

        return Maps.of("items", items, "total", total, "limit", safeLimit, "offset", safeOffset, "counts", counts);
    }

    @Transactional
    public Map<String, Object> retryDelivery(String deliveryId) {
        Map<String, Object> row = jdbc.sql("""
            select id,recipient_email,subject,body_text,body_html,attempts
            from notification_deliveries where id=:id for update
            """)
            .param("id", deliveryId)
            .query((rs, rowNum) -> Maps.of(
                "id", rs.getString("id"),
                "recipientEmail", rs.getString("recipient_email"),
                "subject", rs.getString("subject"),
                "bodyText", rs.getString("body_text"),
                "bodyHtml", rs.getString("body_html"),
                "attempts", rs.getInt("attempts")
            ))
            .optional()
            .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "NOTIFICATION_NOT_FOUND", "Không tìm thấy bản ghi thông báo."));

        SendResult result = sendSmtp(
            String.valueOf(row.get("recipientEmail")),
            String.valueOf(row.get("subject")),
            String.valueOf(row.get("bodyText")),
            (String) row.get("bodyHtml")
        );
        jdbc.sql("""
            update notification_deliveries
            set status=:status,
                provider_message_id=:providerMessageId,
                error_message=:errorMessage,
                attempts=attempts+1,
                sent_at=case when :status='sent' then now() else sent_at end,
                next_retry_at=case when :status='failed' then now()+interval '5 minutes' else null end,
                updated_at=now()
            where id=:id
            """)
            .params(Maps.of(
                "id", deliveryId,
                "status", result.sent() ? "sent" : "failed",
                "providerMessageId", result.messageId(),
                "errorMessage", result.error()
            ))
            .update();
        return Maps.of("id", deliveryId, "status", result.sent() ? "sent" : "failed", "errorMessage", result.error());
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void deliver(
        String outboxEventId,
        String recipientEmail,
        String templateCode,
        String subject,
        String bodyText,
        String bodyHtml,
        Map<String, Object> metadata
    ) {
        if (recipientEmail == null || recipientEmail.isBlank()) return;
        String id = UUID.randomUUID().toString();
        SendResult result = sendSmtp(recipientEmail.trim(), subject, bodyText, bodyHtml);
        jdbc.sql("""
            insert into notification_deliveries(
              id,outbox_event_id,channel,recipient_email,template_code,subject,body_text,body_html,
              metadata_json,status,provider_message_id,error_message,attempts,next_retry_at,sent_at
            ) values (
              :id,:outboxEventId,'email',:recipient,:templateCode,:subject,:bodyText,:bodyHtml,
              cast(:metadata as jsonb),:status,:messageId,:error,1,
              case when :status='failed' then now()+interval '2 minutes' else null end,
              case when :status='sent' then now() else null end
            )
            """)
            .params(Maps.of(
                "id", id,
                "outboxEventId", outboxEventId,
                "recipient", recipientEmail.trim().toLowerCase(),
                "templateCode", templateCode,
                "subject", subject,
                "bodyText", bodyText,
                "bodyHtml", bodyHtml,
                "metadata", toJson(metadata),
                "status", result.sent() ? "sent" : "failed",
                "messageId", result.messageId(),
                "error", result.error()
            ))
            .update();
    }

    private SendResult sendSmtp(String recipientEmail, String subject, String bodyText, String bodyHtml) {
        if (!mailProperties.enabled()) {
            return new SendResult(true, "recorded-local:" + UUID.randomUUID(), null);
        }
        JavaMailSender sender = mailSenderProvider.getIfAvailable();
        if (sender == null) {
            return new SendResult(false, null, "MailSender chưa được cấu hình.");
        }
        try {
            MimeMessage message = sender.createMimeMessage();
            MimeMessageHelper helper = new MimeMessageHelper(message, true, "UTF-8");
            helper.setFrom(mailProperties.from());
            helper.setReplyTo(mailProperties.replyTo());
            helper.setTo(recipientEmail);
            helper.setSubject(subject);
            helper.setText(bodyText, bodyHtml == null ? "<pre>" + escapeHtml(bodyText) + "</pre>" : bodyHtml);
            sender.send(message);
            String messageId = message.getMessageID();
            return new SendResult(true, messageId != null ? messageId : "smtp:" + UUID.randomUUID(), null);
        } catch (Exception exception) {
            log.warn("Failed sending email {} to {}", subject, recipientEmail, exception);
            return new SendResult(false, null, exception.getMessage() == null ? "SMTP send failed" : exception.getMessage().substring(0, Math.min(500, exception.getMessage().length())));
        }
    }

    private String origin() {
        String base = appProperties.publicOrigin();
        if (base == null || base.isBlank()) return "http://localhost:8787";
        return base.endsWith("/") ? base.substring(0, base.length() - 1) : base;
    }

    private String wrapHtml(String storeName, String title, String content) {
        return """
            <!doctype html>
            <html lang="vi">
            <body style="font-family:Arial,sans-serif;background:#f7f5f2;padding:24px;color:#171615;">
              <div style="max-width:600px;margin:0 auto;background:#ffffff;border:1px solid #e7e2da;border-radius:16px;padding:28px;">
                <div style="font-size:12px;letter-spacing:2px;text-transform:uppercase;color:#6d665d;margin-bottom:12px;">%s</div>
                <h2 style="margin:0 0 16px 0;font-size:20px;">%s</h2>
                %s
              </div>
            </body>
            </html>
            """.formatted(escapeHtml(storeName), escapeHtml(title), content);
    }

    private static String safeName(String fullName, String email) {
        return fullName == null || fullName.isBlank() ? email : fullName.trim();
    }

    private static String escapeHtml(String value) {
        if (value == null) return "";
        return value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }

    private String toJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value == null ? Map.of() : value);
        } catch (JacksonException exception) {
            return "{}";
        }
    }

    private record SendResult(boolean sent, String messageId, String error) {}
}
