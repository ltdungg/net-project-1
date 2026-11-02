package vn.netfashion.commerce.review;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vn.netfashion.commerce.auth.AuthPrincipal;
import vn.netfashion.commerce.common.ApiEnvelope;

@RestController
@RequestMapping("/api/products/{slug}")
public class ReviewController {
    private final ReviewService reviews;

    public ReviewController(ReviewService reviews) {
        this.reviews = reviews;
    }

    @GetMapping("/reviews")
    ApiEnvelope<Map<String, Object>> list(
        @PathVariable String slug,
        @RequestParam(required = false) Integer rating,
        @RequestParam(defaultValue = "1") int page,
        @RequestParam(defaultValue = "10") int size
    ) {
        return ApiEnvelope.ok(reviews.productReviews(slug, rating, page, size));
    }

    @GetMapping("/review-eligibility")
    ApiEnvelope<Map<String, Object>> eligibility(
        @PathVariable String slug,
        @AuthenticationPrincipal AuthPrincipal principal
    ) {
        return ApiEnvelope.ok(reviews.eligibility(slug, principal));
    }

    @PostMapping("/reviews")
    ResponseEntity<ApiEnvelope<Map<String, Object>>> create(
        @PathVariable String slug,
        @Valid @RequestBody CreateReviewRequest request,
        @AuthenticationPrincipal AuthPrincipal principal
    ) {
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiEnvelope.ok(
            reviews.create(
                slug,
                new ReviewService.CreateReviewCommand(
                    request.orderItemId(),
                    request.rating(),
                    request.fitFeedback(),
                    request.title(),
                    request.content()
                ),
                principal
            )
        ));
    }

    public record CreateReviewRequest(
        @NotBlank @Size(max = 64) String orderItemId,
        @Min(1) @Max(5) int rating,
        @Pattern(regexp = "^(|runs_small|true_to_size|runs_large)$") String fitFeedback,
        @Size(max = 160) String title,
        @NotBlank @Size(min = 5, max = 2000) String content
    ) {}
}
