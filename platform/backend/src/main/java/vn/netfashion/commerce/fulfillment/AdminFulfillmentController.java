package vn.netfashion.commerce.fulfillment;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import java.util.Map;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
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
@RequestMapping("/api/admin/fulfillments")
@PreAuthorize("hasAnyRole('STAFF','MANAGER','ADMIN')")
public class AdminFulfillmentController {
    private final AdminFulfillmentService fulfillments;

    public AdminFulfillmentController(AdminFulfillmentService fulfillments) {
        this.fulfillments = fulfillments;
    }

    @GetMapping
    ApiEnvelope<Map<String, Object>> list(
        @RequestParam(required = false) String search,
        @RequestParam(required = false) String status,
        @RequestParam(required = false) String carrier,
        @RequestParam(required = false) String from,
        @RequestParam(required = false) String to,
        @RequestParam(defaultValue = "25") int limit,
        @RequestParam(defaultValue = "0") int offset
    ) {
        return ApiEnvelope.ok(fulfillments.list(search, status, carrier, from, to, limit, offset));
    }

    @GetMapping(value = "/export", produces = "text/csv;charset=UTF-8")
    ResponseEntity<byte[]> exportCsv(
        @RequestParam(required = false) String search,
        @RequestParam(required = false) String status,
        @RequestParam(required = false) String carrier,
        @RequestParam(required = false) String from,
        @RequestParam(required = false) String to
    ) {
        return ResponseEntity.ok()
            .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=net-fulfillments.csv")
            .contentType(MediaType.parseMediaType("text/csv;charset=UTF-8"))
            .body(fulfillments.exportCsv(search, status, carrier, from, to));
    }

    @GetMapping("/{id}")
    ApiEnvelope<Map<String, Object>> detail(@PathVariable String id) {
        return ApiEnvelope.ok(fulfillments.detail(id));
    }

    @PatchMapping("/{id}/tracking")
    ApiEnvelope<Map<String, Object>> updateTracking(
        @PathVariable String id,
        @Valid @RequestBody TrackingRequest request,
        @AuthenticationPrincipal AuthPrincipal actor,
        @RequestHeader(value = "X-Correlation-Id", required = false) String correlationId
    ) {
        return ApiEnvelope.ok(fulfillments.updateTracking(id, request.command(), actor, correlationId));
    }

    @PatchMapping("/{id}/status")
    ApiEnvelope<Map<String, Object>> changeStatus(
        @PathVariable String id,
        @Valid @RequestBody StatusRequest request,
        @AuthenticationPrincipal AuthPrincipal actor,
        @RequestHeader(value = "X-Correlation-Id", required = false) String correlationId
    ) {
        return ApiEnvelope.ok(fulfillments.changeStatus(id, request.command(), actor, correlationId));
    }

    @PostMapping("/{id}/handover")
    ApiEnvelope<Map<String, Object>> handover(
        @PathVariable String id,
        @Valid @RequestBody HandoverRequest request,
        @AuthenticationPrincipal AuthPrincipal actor,
        @RequestHeader(value = "X-Correlation-Id", required = false) String correlationId
    ) {
        return ApiEnvelope.ok(fulfillments.handover(
            id,
            new AdminFulfillmentService.HandoverCommand(request.carrier(), request.trackingNumber(), request.reason(), request.expectedVersion()),
            actor,
            correlationId
        ));
    }

    @PostMapping("/{id}/redelivery")
    ApiEnvelope<Map<String, Object>> scheduleRedelivery(
        @PathVariable String id,
        @Valid @RequestBody RedeliveryRequest request,
        @AuthenticationPrincipal AuthPrincipal actor,
        @RequestHeader(value = "X-Correlation-Id", required = false) String correlationId
    ) {
        return ApiEnvelope.ok(fulfillments.scheduleRedelivery(
            id,
            new AdminFulfillmentService.RedeliveryCommand(
                request.nextRedeliveryAt(),
                request.feePayer(),
                request.redeliveryFeeCents() == null ? 0L : request.redeliveryFeeCents(),
                request.reason(),
                request.expectedVersion()
            ),
            actor,
            correlationId
        ));
    }

    @PostMapping("/{id}/return-to-sender")
    ApiEnvelope<Map<String, Object>> returnToSender(
        @PathVariable String id,
        @Valid @RequestBody ReturnToSenderRequest request,
        @AuthenticationPrincipal AuthPrincipal actor,
        @RequestHeader(value = "X-Correlation-Id", required = false) String correlationId
    ) {
        return ApiEnvelope.ok(fulfillments.returnToSender(
            id,
            new AdminFulfillmentService.ReturnToSenderCommand(
                request.feePayer(),
                request.returnFeeCents() == null ? 0L : request.returnFeeCents(),
                request.reason(),
                request.expectedVersion()
            ),
            actor,
            correlationId
        ));
    }

    @PostMapping("/{id}/mark-overdue")
    ApiEnvelope<Map<String, Object>> markOverdue(
        @PathVariable String id,
        @Valid @RequestBody OverdueRequest request,
        @AuthenticationPrincipal AuthPrincipal actor,
        @RequestHeader(value = "X-Correlation-Id", required = false) String correlationId
    ) {
        return ApiEnvelope.ok(fulfillments.markOverdue(id, request.reason(), request.expectedVersion(), actor, correlationId));
    }

    public record TrackingRequest(
        @NotBlank @Size(max = 80) String carrier,
        @Size(max = 80) String serviceCode,
        @NotBlank @Size(max = 150) String trackingNumber,
        @Size(max = 150) String providerReference,
        @Positive Long estimatedDeliveryAt,
        @PositiveOrZero long shippingCostCents,
        @Size(max = 2000) String notes,
        @NotNull @Positive Integer expectedVersion
    ) {
        AdminFulfillmentService.TrackingChange command() {
            return new AdminFulfillmentService.TrackingChange(
                carrier,
                serviceCode,
                trackingNumber,
                providerReference,
                estimatedDeliveryAt,
                shippingCostCents,
                notes,
                expectedVersion
            );
        }
    }

    public record StatusRequest(
        @NotBlank
        @Pattern(regexp = "^(processing|ready_to_ship|shipped|delivered|failed|returned|cancelled)$")
        String status,
        @Size(max = 500) String reason,
        @NotNull @Positive Integer expectedVersion
    ) {
        AdminFulfillmentService.StatusChange command() {
            return new AdminFulfillmentService.StatusChange(status, reason, expectedVersion);
        }
    }

    public record HandoverRequest(
        @Size(max = 80) String carrier,
        @Size(max = 150) String trackingNumber,
        @Size(max = 500) String reason,
        @NotNull @Positive Integer expectedVersion
    ) {}

    public record RedeliveryRequest(
        @Positive Long nextRedeliveryAt,
        String feePayer,
        @PositiveOrZero Long redeliveryFeeCents,
        @Size(max = 500) String reason,
        @NotNull @Positive Integer expectedVersion
    ) {}

    public record ReturnToSenderRequest(
        String feePayer,
        @PositiveOrZero Long returnFeeCents,
        @NotBlank @Size(min = 3, max = 500) String reason,
        @NotNull @Positive Integer expectedVersion
    ) {}

    public record OverdueRequest(
        @Size(max = 500) String reason,
        @NotNull @Positive Integer expectedVersion
    ) {}
}
