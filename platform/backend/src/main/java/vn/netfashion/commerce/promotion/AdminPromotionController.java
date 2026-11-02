package vn.netfashion.commerce.promotion;

import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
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
@RequestMapping("/api/admin/promotions")
public class AdminPromotionController {
    private final PromotionService promotions;

    public AdminPromotionController(PromotionService promotions) {
        this.promotions = promotions;
    }

    @GetMapping
    @PreAuthorize("hasAnyRole('MANAGER','ADMIN') or hasAuthority('PERM_promotions.manage')")
    ApiEnvelope<Map<String, Object>> list(
        @RequestParam(required = false) String status,
        @RequestParam(required = false) String search
    ) {
        return ApiEnvelope.ok(promotions.list(status, search));
    }

    @PostMapping
    @PreAuthorize("hasAnyRole('MANAGER','ADMIN') or hasAuthority('PERM_promotions.manage')")
    ResponseEntity<ApiEnvelope<Map<String, Object>>> create(
        @Valid @RequestBody CreatePromotionRequest request,
        @AuthenticationPrincipal AuthPrincipal actor,
        @RequestAttribute(name = CorrelationIdFilter.ATTRIBUTE, required = false) String correlationId
    ) {
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiEnvelope.ok(
            promotions.create(
                new PromotionService.CreateCommand(
                    request.name(), request.description(), request.code(), request.type(),
                    request.value(), request.minSubtotalCents(), request.maxDiscountCents(),
                    request.usageLimit(), request.usageLimitPerCustomer(),
                    request.startsAt(), request.endsAt(), request.status()
                ),
                actor,
                correlationId
            )
        ));
    }

    @PatchMapping("/{id}")
    @PreAuthorize("hasAnyRole('MANAGER','ADMIN') or hasAuthority('PERM_promotions.manage')")
    ApiEnvelope<Map<String, Object>> update(
        @PathVariable String id,
        @Valid @RequestBody UpdatePromotionRequest request,
        @AuthenticationPrincipal AuthPrincipal actor,
        @RequestAttribute(name = CorrelationIdFilter.ATTRIBUTE, required = false) String correlationId
    ) {
        return ApiEnvelope.ok(
            promotions.update(
                id,
                new PromotionService.UpdateCommand(
                    request.name(), request.description(), request.value(), request.minSubtotalCents(),
                    request.maxDiscountCents(), request.usageLimit(), request.usageLimitPerCustomer(),
                    request.startsAt(), request.endsAt()
                ),
                actor,
                correlationId
            )
        );
    }

    @PostMapping("/{id}/status")
    @PreAuthorize("hasAnyRole('MANAGER','ADMIN') or hasAuthority('PERM_promotions.manage')")
    ApiEnvelope<Map<String, Object>> changeStatus(
        @PathVariable String id,
        @Valid @RequestBody StatusActionRequest request,
        @AuthenticationPrincipal AuthPrincipal actor,
        @RequestAttribute(name = CorrelationIdFilter.ATTRIBUTE, required = false) String correlationId
    ) {
        return ApiEnvelope.ok(promotions.changeStatus(id, request.action(), request.reason(), actor, correlationId));
    }

    public record CreatePromotionRequest(
        @NotBlank @Size(min = 2, max = 120) String name,
        @Size(max = 500) String description,
        @NotBlank @Pattern(regexp = "^[A-Za-z0-9_-]{3,40}$") String code,
        @NotBlank @Pattern(regexp = "^(percentage|fixed|free_shipping)$") String type,
        @NotNull @Min(0) @Max(1_000_000_000L) Long value,
        @NotNull @Min(0) @Max(1_000_000_000L) Long minSubtotalCents,
        @Min(0) @Max(1_000_000_000L) Long maxDiscountCents,
        @Min(1) @Max(10_000_000) Integer usageLimit,
        @Min(1) @Max(1000) Integer usageLimitPerCustomer,
        @NotNull @Positive Long startsAt,
        @NotNull @Positive Long endsAt,
        @Pattern(regexp = "^(|draft|active)$") String status
    ) {
        @AssertTrue(message = "Thời gian kết thúc phải sau thời gian bắt đầu.")
        public boolean isTimeWindowValid() {
            return startsAt == null || endsAt == null || endsAt > startsAt;
        }
    }

    public record UpdatePromotionRequest(
        @NotBlank @Size(min = 2, max = 120) String name,
        @Size(max = 500) String description,
        @NotNull @Min(0) @Max(1_000_000_000L) Long value,
        @NotNull @Min(0) @Max(1_000_000_000L) Long minSubtotalCents,
        @Min(0) @Max(1_000_000_000L) Long maxDiscountCents,
        @Min(1) @Max(10_000_000) Integer usageLimit,
        @Min(1) @Max(1000) Integer usageLimitPerCustomer,
        @NotNull @Positive Long startsAt,
        @NotNull @Positive Long endsAt
    ) {
        @AssertTrue(message = "Thời gian kết thúc phải sau thời gian bắt đầu.")
        public boolean isTimeWindowValid() {
            return startsAt == null || endsAt == null || endsAt > startsAt;
        }
    }

    public record StatusActionRequest(
        @NotBlank @Pattern(regexp = "^(activate|resume|pause|end|archive)$") String action,
        @Size(max = 500) String reason
    ) {}
}
