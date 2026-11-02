package vn.netfashion.commerce.staff;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Map;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vn.netfashion.commerce.auth.AuthPrincipal;
import vn.netfashion.commerce.common.ApiEnvelope;
import vn.netfashion.commerce.common.CorrelationIdFilter;

@RestController
@RequestMapping("/api/admin/staff")
public class AdminStaffController {
    private final AdminStaffService staff;

    public AdminStaffController(AdminStaffService staff) {
        this.staff = staff;
    }

    @GetMapping
    @PreAuthorize("hasAnyRole('MANAGER','ADMIN') or hasAuthority('PERM_staff.manage')")
    ApiEnvelope<Map<String, Object>> list(
        @RequestParam(required = false) String search,
        @RequestParam(required = false) String role,
        @RequestParam(required = false) String status
    ) {
        return ApiEnvelope.ok(staff.list(search, role, status));
    }

    @PostMapping
    @PreAuthorize("hasRole('ADMIN') or hasAuthority('PERM_staff.manage')")
    ApiEnvelope<Map<String, Object>> invite(
        @Valid @RequestBody InviteRequest request,
        @AuthenticationPrincipal AuthPrincipal actor,
        @RequestAttribute(name = CorrelationIdFilter.ATTRIBUTE, required = false) String correlationId
    ) {
        return ApiEnvelope.ok(staff.inviteOrCreate(
            new AdminStaffService.InviteStaffCommand(
                request.email(),
                request.fullName(),
                request.phone(),
                request.role(),
                request.permissions(),
                request.initialPassword()
            ),
            actor,
            correlationId
        ));
    }

    @PatchMapping("/{id}/roles")
    @PreAuthorize("hasRole('ADMIN') or hasAuthority('PERM_staff.manage')")
    ApiEnvelope<Map<String, Object>> updateRoles(
        @PathVariable String id,
        @Valid @RequestBody UpdateRolesRequest request,
        @AuthenticationPrincipal AuthPrincipal actor,
        @RequestAttribute(name = CorrelationIdFilter.ATTRIBUTE, required = false) String correlationId
    ) {
        return ApiEnvelope.ok(staff.updateRoles(
            id,
            new AdminStaffService.UpdateRolesCommand(request.role(), request.permissions(), request.reason()),
            actor,
            correlationId
        ));
    }

    @PatchMapping("/{id}/status")
    @PreAuthorize("hasRole('ADMIN') or hasAuthority('PERM_staff.manage')")
    ApiEnvelope<Map<String, Object>> changeStatus(
        @PathVariable String id,
        @Valid @RequestBody StatusRequest request,
        @AuthenticationPrincipal AuthPrincipal actor,
        @RequestAttribute(name = CorrelationIdFilter.ATTRIBUTE, required = false) String correlationId
    ) {
        return ApiEnvelope.ok(staff.changeStatus(id, request.status(), request.reason(), actor, correlationId));
    }

    public record InviteRequest(
        @Email @NotBlank String email,
        @NotBlank @Size(min = 2, max = 100) String fullName,
        @Size(max = 20) String phone,
        @NotBlank @Pattern(regexp = "^(?i:staff|manager|admin)$") String role,
        List<String> permissions,
        @Size(min = 8, max = 72) String initialPassword
    ) {}

    public record UpdateRolesRequest(
        @NotBlank @Pattern(regexp = "^(?i:staff|manager|admin)$") String role,
        List<String> permissions,
        @Size(max = 500) String reason
    ) {}

    public record StatusRequest(
        @NotBlank @Pattern(regexp = "^(?i:active|locked|disabled)$") String status,
        @Size(max = 500) String reason
    ) {}
}
