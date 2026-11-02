package vn.netfashion.commerce.cart;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import java.time.Duration;
import java.util.Arrays;
import java.util.Map;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import vn.netfashion.commerce.auth.AuthPrincipal;
import vn.netfashion.commerce.common.ApiEnvelope;
import vn.netfashion.commerce.config.AppProperties;

@RestController
public class CartController {
    private final CartService carts;
    private final AppProperties properties;

    public CartController(CartService carts, AppProperties properties) {
        this.carts = carts;
        this.properties = properties;
    }

    @GetMapping("/api/cart")
    ApiEnvelope<Map<String, Object>> cart(
        HttpServletRequest request,
        HttpServletResponse response,
        @AuthenticationPrincipal AuthPrincipal principal
    ) {
        String guestToken = token(request);
        Map<String, Object> result = carts.cart(guestToken, principal);
        if (principal != null && guestToken != null && !guestToken.isBlank()) {
            clearCartCookie(response);
        }
        return ApiEnvelope.ok(result);
    }

    @PostMapping("/api/cart")
    ApiEnvelope<Map<String, Object>> add(
        @Valid @RequestBody ItemRequest body,
        HttpServletRequest request,
        HttpServletResponse response,
        @AuthenticationPrincipal AuthPrincipal principal
    ) {
        CartService.CartMutation result = carts.add(token(request), principal, body.variantId(), body.quantity());
        if (principal == null && result.newToken() && result.token() != null && !result.token().isBlank()) {
            boolean secure = !"local".equalsIgnoreCase(properties.environment());
            response.addHeader(
                HttpHeaders.SET_COOKIE,
                ResponseCookie.from("net_cart", result.token())
                    .httpOnly(true)
                    .secure(secure)
                    .sameSite("Lax")
                    .path("/")
                    .maxAge(Duration.ofDays(30))
                    .build()
                    .toString()
            );
        }
        return ApiEnvelope.ok(result.data());
    }

    @PostMapping("/api/cart/merge")
    ApiEnvelope<Map<String, Object>> merge(
        HttpServletRequest request,
        HttpServletResponse response,
        @AuthenticationPrincipal AuthPrincipal principal
    ) {
        Map<String, Object> result = carts.mergeGuestCart(principal, token(request));
        clearCartCookie(response);
        return ApiEnvelope.ok(result);
    }

    @PatchMapping("/api/cart/items/{id}")
    ApiEnvelope<Map<String, Object>> update(
        @PathVariable String id,
        @Valid @RequestBody QuantityRequest body,
        HttpServletRequest request,
        @AuthenticationPrincipal AuthPrincipal principal
    ) {
        return ApiEnvelope.ok(carts.update(token(request), principal, id, body.quantity()));
    }

    @DeleteMapping("/api/cart/items/{id}")
    ApiEnvelope<Map<String, Object>> remove(
        @PathVariable String id,
        HttpServletRequest request,
        @AuthenticationPrincipal AuthPrincipal principal
    ) {
        return ApiEnvelope.ok(carts.remove(token(request), principal, id));
    }

    @PostMapping("/api/cart/items/{id}/accept-price")
    ApiEnvelope<Map<String, Object>> acceptPrice(
        @PathVariable String id,
        HttpServletRequest request,
        @AuthenticationPrincipal AuthPrincipal principal
    ) {
        return ApiEnvelope.ok(carts.acceptPrice(token(request), principal, id));
    }

    @PostMapping("/api/cart/cleanup")
    ApiEnvelope<Map<String, Object>> cleanup(
        HttpServletRequest request,
        @AuthenticationPrincipal AuthPrincipal principal
    ) {
        return ApiEnvelope.ok(carts.cleanup(token(request), principal));
    }

    @PostMapping("/api/vouchers")
    ApiEnvelope<Map<String, Object>> voucher(
        @Valid @RequestBody VoucherRequest body,
        HttpServletRequest request,
        @AuthenticationPrincipal AuthPrincipal principal
    ) {
        return ApiEnvelope.ok(carts.applyVoucher(token(request), principal, body.code()));
    }

    @DeleteMapping("/api/vouchers")
    ApiEnvelope<Map<String, Object>> removeVoucher(
        HttpServletRequest request,
        @AuthenticationPrincipal AuthPrincipal principal
    ) {
        return ApiEnvelope.ok(carts.removeVoucher(token(request), principal));
    }

    private void clearCartCookie(HttpServletResponse response) {
        boolean secure = !"local".equalsIgnoreCase(properties.environment());
        response.addHeader(
            HttpHeaders.SET_COOKIE,
            ResponseCookie.from("net_cart", "")
                .httpOnly(true)
                .secure(secure)
                .sameSite("Lax")
                .path("/")
                .maxAge(Duration.ZERO)
                .build()
                .toString()
        );
    }

    private String token(HttpServletRequest request) {
        if (request.getCookies() == null) return null;
        return Arrays.stream(request.getCookies()).filter(cookie -> "net_cart".equals(cookie.getName())).map(Cookie::getValue).findFirst().orElse(null);
    }

    public record ItemRequest(@NotBlank String variantId,@Min(1) @Max(10) int quantity) {}
    public record QuantityRequest(@Min(1) @Max(10) int quantity) {}
    public record VoucherRequest(@NotBlank String code) {}
}
