package vn.netfashion.commerce.notification;

import java.util.Map;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vn.netfashion.commerce.common.ApiEnvelope;
import vn.netfashion.commerce.common.Maps;

@RestController
@RequestMapping("/api/admin/notifications")
public class AdminNotificationController {
    private final EmailNotificationService notifications;
    private final OutboxNotificationDispatcher dispatcher;

    public AdminNotificationController(EmailNotificationService notifications, OutboxNotificationDispatcher dispatcher) {
        this.notifications = notifications;
        this.dispatcher = dispatcher;
    }

    @GetMapping
    @PreAuthorize("hasAnyRole('MANAGER','ADMIN') or hasAuthority('PERM_audit.view')")
    ApiEnvelope<Map<String, Object>> list(
        @RequestParam(required = false) String status,
        @RequestParam(required = false) String search,
        @RequestParam(defaultValue = "25") int limit,
        @RequestParam(defaultValue = "0") int offset
    ) {
        return ApiEnvelope.ok(notifications.listDeliveries(status, search, limit, offset));
    }

    @PostMapping("/{id}/retry")
    @PreAuthorize("hasAnyRole('MANAGER','ADMIN') or hasAuthority('PERM_audit.view')")
    ApiEnvelope<Map<String, Object>> retry(@PathVariable String id) {
        return ApiEnvelope.ok(notifications.retryDelivery(id));
    }

    @PostMapping("/dispatch")
    @PreAuthorize("hasRole('ADMIN')")
    ApiEnvelope<Map<String, Object>> dispatchNow() {
        return ApiEnvelope.ok(Maps.of("processed", dispatcher.dispatchBatch(50)));
    }
}
