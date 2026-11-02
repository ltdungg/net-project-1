package vn.netfashion.commerce.cod;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Map;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vn.netfashion.commerce.auth.AuthPrincipal;
import vn.netfashion.commerce.common.ApiEnvelope;

@RestController
@RequestMapping("/api/admin/cod")
@PreAuthorize("hasAnyRole('MANAGER','ADMIN') or hasAuthority('PERM_COD_RECONCILE')")
public class AdminCodController {
    private final CodReconciliationService cod;

    public AdminCodController(CodReconciliationService cod) {
        this.cod = cod;
    }

    @GetMapping("/collections")
    @PreAuthorize("hasAnyRole('STAFF','MANAGER','ADMIN')")
    ApiEnvelope<Map<String, Object>> collections(
        @RequestParam(required = false) String status,
        @RequestParam(required = false) String carrier
    ) {
        return ApiEnvelope.ok(cod.listCollections(status, carrier));
    }

    @GetMapping("/batches")
    @PreAuthorize("hasAnyRole('STAFF','MANAGER','ADMIN')")
    ApiEnvelope<Map<String, Object>> batches() {
        return ApiEnvelope.ok(cod.listBatches());
    }

    @PostMapping("/batches")
    ApiEnvelope<Map<String, Object>> createBatch(
        @Valid @RequestBody CreateBatchRequest request,
        @AuthenticationPrincipal AuthPrincipal actor,
        @RequestHeader(value = "X-Correlation-Id", required = false) String correlationId
    ) {
        return ApiEnvelope.ok(cod.createBatch(
            new CodReconciliationService.CreateBatchCommand(
                request.collectionIds(),
                request.carrier(),
                request.remittedAmountCents(),
                request.carrierFeeCents() == null ? 0L : request.carrierFeeCents(),
                request.referenceNumber(),
                request.notes()
            ),
            actor,
            correlationId
        ));
    }

    public record CreateBatchRequest(
        @NotEmpty List<String> collectionIds,
        @Size(max = 80) String carrier,
        @Min(0) long remittedAmountCents,
        @Min(0) Long carrierFeeCents,
        @Size(max = 150) String referenceNumber,
        @Size(max = 1000) String notes
    ) {}
}
