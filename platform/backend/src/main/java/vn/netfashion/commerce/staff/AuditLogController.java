package vn.netfashion.commerce.staff;

import java.util.Map;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vn.netfashion.commerce.common.ApiEnvelope;

@RestController
@RequestMapping("/api/admin/audit-logs")
public class AuditLogController {
    private final AdminStaffService staff;

    public AuditLogController(AdminStaffService staff) {
        this.staff = staff;
    }

    @GetMapping
    @PreAuthorize("hasAnyRole('MANAGER','ADMIN') or hasAuthority('PERM_audit.view')")
    ApiEnvelope<Map<String, Object>> list(
        @RequestParam(required = false) String entityType,
        @RequestParam(required = false) String entityId,
        @RequestParam(required = false) String action,
        @RequestParam(required = false) String search,
        @RequestParam(defaultValue = "1") int page,
        @RequestParam(defaultValue = "25") int size
    ) {
        return ApiEnvelope.ok(staff.auditLogs(entityType, entityId, action, search, page, size));
    }
}
