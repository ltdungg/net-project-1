package vn.netfashion.commerce.refund;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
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

@RestController
@RequestMapping("/api/admin/refunds")
@PreAuthorize("hasAnyRole('MANAGER','ADMIN') or hasAuthority('PERM_REFUND_MANAGE')")
public class AdminRefundController {
    private final RefundService refunds;

    public AdminRefundController(RefundService refunds) {
        this.refunds = refunds;
    }

    @GetMapping
    @PreAuthorize("hasAnyRole('STAFF','MANAGER','ADMIN')")
    ApiEnvelope<Map<String, Object>> list(@RequestParam(required = false) String status, @RequestParam(required = false) String q) {
        return ApiEnvelope.ok(refunds.list(status, q));
    }

    @PostMapping
    ApiEnvelope<Map<String, Object>> create(
        @Valid @RequestBody CreateRequest request,
        @AuthenticationPrincipal AuthPrincipal actor,
        @RequestHeader(value = "X-Correlation-Id", required = false) String correlationId
    ) {
        return ApiEnvelope.ok(refunds.create(
            new RefundService.CreateCommand(
                request.orderId(),
                request.returnRequestId(),
                request.fulfillmentId(),
                request.amountCents(),
                request.reason(),
                request.method()
            ),
            actor,
            correlationId
        ));
    }

    @PostMapping("/{id}/approve")
    ApiEnvelope<Map<String, Object>> approve(
        @PathVariable String id,
        @AuthenticationPrincipal AuthPrincipal actor,
        @RequestHeader(value = "X-Correlation-Id", required = false) String correlationId
    ) {
        return ApiEnvelope.ok(refunds.approve(id, actor, correlationId));
    }

    @PostMapping("/{id}/process")
    ApiEnvelope<Map<String, Object>> process(
        @PathVariable String id,
        @RequestBody(required = false) ProcessRequest request,
        @AuthenticationPrincipal AuthPrincipal actor,
        @RequestHeader(value = "X-Correlation-Id", required = false) String correlationId
    ) {
        boolean simFail = request != null && Boolean.TRUE.equals(request.simulateFailure());
        String failMsg = request == null ? null : request.failureMessage();
        return ApiEnvelope.ok(refunds.process(id, simFail, failMsg, actor, correlationId));
    }

    @PostMapping("/{id}/retry")
    ApiEnvelope<Map<String, Object>> retry(
        @PathVariable String id,
        @AuthenticationPrincipal AuthPrincipal actor,
        @RequestHeader(value = "X-Correlation-Id", required = false) String correlationId
    ) {
        return ApiEnvelope.ok(refunds.process(id, false, null, actor, correlationId));
    }

    @PostMapping("/{id}/reject")
    ApiEnvelope<Map<String, Object>> reject(
        @PathVariable String id,
        @Valid @RequestBody RejectRequest request,
        @AuthenticationPrincipal AuthPrincipal actor,
        @RequestHeader(value = "X-Correlation-Id", required = false) String correlationId
    ) {
        return ApiEnvelope.ok(refunds.reject(id, request.note(), actor, correlationId));
    }

    public record CreateRequest(
        @NotBlank String orderId,
        String returnRequestId,
        String fulfillmentId,
        @Min(1) long amountCents,
        @NotBlank @Size(min = 3, max = 500) String reason,
        String method
    ) {}

    public record ProcessRequest(Boolean simulateFailure, @Size(max = 500) String failureMessage) {}
    public record RejectRequest(@NotBlank @Size(min = 3, max = 500) String note) {}
}
