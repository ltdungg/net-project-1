package vn.netfashion.commerce.admin.insights;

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
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import vn.netfashion.commerce.auth.AuthPrincipal;
import vn.netfashion.commerce.common.ApiEnvelope;
import vn.netfashion.commerce.common.CorrelationIdFilter;
import vn.netfashion.commerce.ai.AdminAiService;
import vn.netfashion.commerce.ai.AiModelClient;
import vn.netfashion.commerce.ai.AiRateLimiter;

@RestController
@RequestMapping("/api/admin")
public class AdminInsightsController {
    private final AdminInsightsService insights;
    private final AdminAiService ai;
    private final AiRateLimiter limits;
    private final AiModelClient model;

    public AdminInsightsController(AdminInsightsService insights, AdminAiService ai, AiRateLimiter limits, AiModelClient model) {
        this.insights = insights;
        this.ai = ai;
        this.limits = limits;
        this.model = model;
    }

    @GetMapping("/metrics")
    @PreAuthorize("hasAnyRole('MANAGER','ADMIN')")
    ApiEnvelope<AdminInsightsService.Metrics> metrics() {
        return ApiEnvelope.ok(insights.metrics());
    }

    @PostMapping("/ai")
    @PreAuthorize("hasAnyRole('STAFF','MANAGER','ADMIN')")
    ResponseEntity<ApiEnvelope<Map<String, Object>>> ask(@Valid @RequestBody AiRequest request, @AuthenticationPrincipal AuthPrincipal actor) {
        if (model.configured()) limits.check("admin", actor.id(), 12, java.time.Duration.ofMinutes(1));
        return ResponseEntity.ok().header("Cache-Control", "no-store").body(ApiEnvelope.ok(ai.ask(request.prompt())));
    }

    public record AiRequest(
        @NotBlank @Size(min = 2, max = 500) String prompt
    ) {}
}
