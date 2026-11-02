package vn.netfashion.commerce.returns;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;
import java.util.List;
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

@RestController
@RequestMapping("/api/admin/returns")
@PreAuthorize("hasAnyRole('STAFF','MANAGER','ADMIN')")
public class AdminReturnController {
    private final ReturnService returns;

    public AdminReturnController(ReturnService returns) {
        this.returns = returns;
    }

    @GetMapping
    ApiEnvelope<Map<String, Object>> list(@RequestParam(required = false) String status, @RequestParam(required = false) String q) {
        return ApiEnvelope.ok(returns.listAdmin(status, q));
    }

    @GetMapping("/{id}")
    ApiEnvelope<Map<String, Object>> detail(@PathVariable String id) {
        return ApiEnvelope.ok(returns.detailAdmin(id));
    }

    @PostMapping("/{id}/approve")
    @PreAuthorize("hasAnyRole('MANAGER','ADMIN') or hasAuthority('PERM_ORDER_WRITE')")
    ApiEnvelope<Map<String, Object>> approve(
        @PathVariable String id,
        @RequestBody(required = false) ApproveRequest request,
        @AuthenticationPrincipal AuthPrincipal actor,
        @RequestHeader(value = "X-Correlation-Id", required = false) String correlationId
    ) {
        return ApiEnvelope.ok(returns.approve(
            id,
            new ReturnService.ApproveCommand(
                request == null ? null : request.feePayer(),
                request == null ? null : request.returnShippingFeeCents(),
                request == null ? null : request.note()
            ),
            actor,
            correlationId
        ));
    }

    @PostMapping("/{id}/reject")
    @PreAuthorize("hasAnyRole('MANAGER','ADMIN') or hasAuthority('PERM_ORDER_WRITE')")
    ApiEnvelope<Map<String, Object>> reject(
        @PathVariable String id,
        @Valid @RequestBody RejectRequest request,
        @AuthenticationPrincipal AuthPrincipal actor,
        @RequestHeader(value = "X-Correlation-Id", required = false) String correlationId
    ) {
        return ApiEnvelope.ok(returns.reject(id, request.reason(), actor, correlationId));
    }

    @PostMapping("/{id}/receive")
    ApiEnvelope<Map<String, Object>> receive(
        @PathVariable String id,
        @RequestBody(required = false) NoteRequest request,
        @AuthenticationPrincipal AuthPrincipal actor,
        @RequestHeader(value = "X-Correlation-Id", required = false) String correlationId
    ) {
        return ApiEnvelope.ok(returns.receive(id, request == null ? null : request.note(), actor, correlationId));
    }

    @PostMapping("/{id}/inspect")
    @PreAuthorize("hasAnyRole('MANAGER','ADMIN') or hasAuthority('PERM_INVENTORY_WRITE')")
    ApiEnvelope<Map<String, Object>> inspect(
        @PathVariable String id,
        @Valid @RequestBody InspectRequest request,
        @AuthenticationPrincipal AuthPrincipal actor,
        @RequestHeader(value = "X-Correlation-Id", required = false) String correlationId
    ) {
        return ApiEnvelope.ok(returns.inspect(
            id,
            new ReturnService.InspectCommand(
                request.items().stream().map(i -> new ReturnService.InspectLineInput(
                    i.itemId(), i.condition(), i.restockWarehouseId(), i.note()
                )).toList(),
                request.feePayer(),
                request.returnShippingFeeCents(),
                request.inspectionNote()
            ),
            actor,
            correlationId
        ));
    }

    @PostMapping("/{id}/complete")
    @PreAuthorize("hasAnyRole('MANAGER','ADMIN') or hasAuthority('PERM_ORDER_WRITE') or hasAuthority('PERM_REFUND_MANAGE')")
    ApiEnvelope<Map<String, Object>> complete(
        @PathVariable String id,
        @RequestBody(required = false) NoteRequest request,
        @AuthenticationPrincipal AuthPrincipal actor,
        @RequestHeader(value = "X-Correlation-Id", required = false) String correlationId
    ) {
        return ApiEnvelope.ok(returns.complete(id, request == null ? null : request.note(), actor, correlationId));
    }

    public record ApproveRequest(String feePayer, @Min(0) Long returnShippingFeeCents, @Size(max = 500) String note) {}
    public record RejectRequest(@NotBlank @Size(min = 3, max = 500) String reason) {}
    public record NoteRequest(@Size(max = 1000) String note) {}
    public record InspectItemInput(@NotBlank String itemId, @NotBlank String condition, String restockWarehouseId, @Size(max = 500) String note) {}
    public record InspectRequest(@NotEmpty @Valid List<InspectItemInput> items, String feePayer, @Min(0) Long returnShippingFeeCents, @Size(max = 1000) String inspectionNote) {}
}
