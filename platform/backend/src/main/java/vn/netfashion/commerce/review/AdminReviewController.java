package vn.netfashion.commerce.review;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.Map;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vn.netfashion.commerce.auth.AuthPrincipal;
import vn.netfashion.commerce.common.ApiEnvelope;
import vn.netfashion.commerce.common.CorrelationIdFilter;

@RestController
@RequestMapping("/api/admin/reviews")
public class AdminReviewController {
    private final ReviewService reviews;

    public AdminReviewController(ReviewService reviews) {
        this.reviews = reviews;
    }

    @GetMapping
    @PreAuthorize("hasAnyRole('STAFF','MANAGER','ADMIN') or hasAuthority('PERM_reviews.moderate')")
    ApiEnvelope<Map<String, Object>> list(
        @RequestParam(required = false) String status,
        @RequestParam(required = false) String search,
        @RequestParam(defaultValue = "1") int page,
        @RequestParam(defaultValue = "25") int size
    ) {
        return ApiEnvelope.ok(reviews.adminList(status, search, page, size));
    }

    @PatchMapping("/{id}/moderate")
    @PreAuthorize("hasAnyRole('STAFF','MANAGER','ADMIN') or hasAuthority('PERM_reviews.moderate')")
    ApiEnvelope<Map<String, Object>> moderate(
        @PathVariable String id,
        @Valid @RequestBody ModerateRequest request,
        @AuthenticationPrincipal AuthPrincipal actor,
        @RequestAttribute(name = CorrelationIdFilter.ATTRIBUTE, required = false) String correlationId
    ) {
        return ApiEnvelope.ok(reviews.moderate(id, request.status(), request.reason(), actor, correlationId));
    }

    public record ModerateRequest(
        @NotBlank @Pattern(regexp = "^(published|hidden|flagged|rejected)$") String status,
        @Size(max = 500) String reason
    ) {}
}
