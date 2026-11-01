package vn.netfashion.commerce.adminorder;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;
import java.util.Map;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vn.netfashion.commerce.auth.AuthPrincipal;
import vn.netfashion.commerce.common.ApiEnvelope;
import vn.netfashion.commerce.order.OrderCancelService;

@RestController
@RequestMapping("/api/admin/cancel-requests")
@PreAuthorize("hasAnyRole('STAFF','MANAGER','ADMIN')")
public class AdminCancelRequestController {
    private final OrderCancelService cancels;

    public AdminCancelRequestController(OrderCancelService cancels) {
        this.cancels = cancels;
    }

    @GetMapping
    ApiEnvelope<Map<String, Object>> list(@RequestParam(required = false) String status) {
        return ApiEnvelope.ok(cancels.listAdmin(status));
    }

    @PostMapping("/{id}/decision")
    @PreAuthorize("hasAnyRole('MANAGER','ADMIN') or hasAuthority('PERM_ORDER_WRITE')")
    ApiEnvelope<Map<String, Object>> decide(
        @PathVariable String id,
        @Valid @RequestBody DecisionRequest request,
        @AuthenticationPrincipal AuthPrincipal actor,
        @RequestHeader(value = "X-Correlation-Id", required = false) String correlationId
    ) {
        return ApiEnvelope.ok(cancels.decide(id, request.approve(), request.decisionNote(), actor, correlationId));
    }

    public record DecisionRequest(boolean approve, @Size(max = 500) String decisionNote) {}
}
