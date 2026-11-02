package vn.netfashion.commerce.settings;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Map;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import vn.netfashion.commerce.auth.AuthPrincipal;
import vn.netfashion.commerce.common.ApiEnvelope;
import vn.netfashion.commerce.common.CorrelationIdFilter;

@RestController
@RequestMapping("/api/admin/settings")
public class AdminStoreSettingsController {
    private final StoreSettingsService settings;

    public AdminStoreSettingsController(StoreSettingsService settings) {
        this.settings = settings;
    }

    @GetMapping
    @PreAuthorize("hasAnyRole('MANAGER','ADMIN') or hasAuthority('PERM_settings.manage')")
    ApiEnvelope<Map<String, Object>> get() {
        return ApiEnvelope.ok(settings.adminPayload());
    }

    @PutMapping
    @PreAuthorize("hasRole('ADMIN') or hasAuthority('PERM_settings.manage')")
    ApiEnvelope<Map<String, Object>> update(
        @Valid @RequestBody UpdateSettingsRequest request,
        @AuthenticationPrincipal AuthPrincipal actor,
        @RequestAttribute(name = CorrelationIdFilter.ATTRIBUTE, required = false) String correlationId
    ) {
        return ApiEnvelope.ok(settings.update(
            new StoreSettingsService.UpdateSettingsCommand(
                request.storeName(),
                request.supportEmail(),
                request.hotline(),
                request.supportHours(),
                request.storeAddress(),
                request.instagramUrl(),
                request.facebookUrl(),
                request.freeShippingThresholdCents(),
                request.standardShippingFeeCents(),
                request.expressShippingFeeCents(),
                request.standardEtaMinDays(),
                request.standardEtaMaxDays(),
                request.expressEtaMinDays(),
                request.expressEtaMaxDays(),
                request.returnWindowDays(),
                request.returnPolicySummary(),
                request.shippingPolicySummary(),
                request.privacyPolicySummary(),
                request.termsPolicySummary(),
                request.careDefaultNote(),
                request.codEnabled(),
                request.maxDeliveryAttempts(),
                request.redeliveryFeeCents(),
                request.returnShippingFeeCents(),
                request.expectedVersion(),
                request.changeReason()
            ),
            actor,
            correlationId
        ));
    }

    @GetMapping("/zones")
    @PreAuthorize("hasAnyRole('MANAGER','ADMIN') or hasAuthority('PERM_settings.manage')")
    ApiEnvelope<List<Map<String, Object>>> zones() {
        return ApiEnvelope.ok(settings.zones().stream().map(StoreSettingsService.ShippingZone::toMap).toList());
    }

    @PutMapping("/zones/{id}")
    @PreAuthorize("hasRole('ADMIN') or hasAuthority('PERM_settings.manage')")
    ApiEnvelope<Map<String, Object>> updateZone(
        @PathVariable String id,
        @Valid @RequestBody UpdateZoneRequest request,
        @AuthenticationPrincipal AuthPrincipal actor,
        @RequestAttribute(name = CorrelationIdFilter.ATTRIBUTE, required = false) String correlationId
    ) {
        return ApiEnvelope.ok(settings.updateZone(
            id,
            new StoreSettingsService.UpdateZoneCommand(
                request.name(),
                request.provinces(),
                request.serviceable(),
                request.codSupported(),
                request.standardFeeCents(),
                request.expressFeeCents(),
                request.expressSupported(),
                request.etaMinDays(),
                request.etaMaxDays(),
                request.remoteSurchargeCents(),
                request.status()
            ),
            actor,
            correlationId
        ).toMap());
    }

    public record UpdateSettingsRequest(
        @NotBlank @Size(max = 160) String storeName,
        @NotBlank @Email @Size(max = 254) String supportEmail,
        @NotBlank @Size(max = 40) String hotline,
        @NotBlank @Size(max = 100) String supportHours,
        @NotBlank @Size(max = 500) String storeAddress,
        @Size(max = 500) String instagramUrl,
        @Size(max = 500) String facebookUrl,
        @Min(0) long freeShippingThresholdCents,
        @Min(0) long standardShippingFeeCents,
        @Min(0) long expressShippingFeeCents,
        @Min(1) @Max(30) int standardEtaMinDays,
        @Min(1) @Max(30) int standardEtaMaxDays,
        @Min(1) @Max(30) int expressEtaMinDays,
        @Min(1) @Max(30) int expressEtaMaxDays,
        @Min(1) @Max(365) int returnWindowDays,
        @NotBlank @Size(max = 2000) String returnPolicySummary,
        @NotBlank @Size(max = 2000) String shippingPolicySummary,
        @NotBlank @Size(max = 2000) String privacyPolicySummary,
        @NotBlank @Size(max = 2000) String termsPolicySummary,
        @NotBlank @Size(max = 1000) String careDefaultNote,
        boolean codEnabled,
        @Min(1) @Max(10) int maxDeliveryAttempts,
        @Min(0) long redeliveryFeeCents,
        @Min(0) long returnShippingFeeCents,
        Integer expectedVersion,
        @Size(max = 500) String changeReason
    ) {}

    public record UpdateZoneRequest(
        @NotBlank @Size(max = 160) String name,
        List<@NotBlank @Size(max = 100) String> provinces,
        boolean serviceable,
        boolean codSupported,
        @Min(0) long standardFeeCents,
        @Min(0) long expressFeeCents,
        boolean expressSupported,
        @Min(1) @Max(30) int etaMinDays,
        @Min(1) @Max(30) int etaMaxDays,
        @Min(0) long remoteSurchargeCents,
        @NotBlank @Pattern(regexp = "^(active|inactive)$") String status
    ) {}
}
