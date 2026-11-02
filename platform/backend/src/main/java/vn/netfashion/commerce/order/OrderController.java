package vn.netfashion.commerce.order;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.net.URI;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import vn.netfashion.commerce.auth.AuthPrincipal;
import vn.netfashion.commerce.auth.AuthRateLimiter;
import vn.netfashion.commerce.auth.JwtAuthenticationFilter;
import vn.netfashion.commerce.common.ApiException;
import vn.netfashion.commerce.common.ApiEnvelope;
import vn.netfashion.commerce.common.CorrelationIdFilter;
import vn.netfashion.commerce.returns.ReturnService;
import org.springframework.http.HttpStatus;

@RestController
@RequestMapping("/api/orders")
public class OrderController {
    private final OrderService orders;
    private final AuthRateLimiter rateLimiter;
    private final ObjectProvider<OrderCancelService> cancelProvider;
    private final ObjectProvider<ReturnService> returnProvider;

    public OrderController(OrderService orders, AuthRateLimiter rateLimiter) {
        this(orders, rateLimiter, null, null);
    }

    @Autowired
    public OrderController(
        OrderService orders,
        AuthRateLimiter rateLimiter,
        ObjectProvider<OrderCancelService> cancelProvider,
        ObjectProvider<ReturnService> returnProvider
    ) {
        this.orders = orders;
        this.rateLimiter = rateLimiter;
        this.cancelProvider = cancelProvider;
        this.returnProvider = returnProvider;
    }

    @GetMapping
    ApiEnvelope<Map<String, Object>> list(@AuthenticationPrincipal AuthPrincipal principal) {
        return ApiEnvelope.ok(orders.list(principal));
    }

    @GetMapping("/{id}")
    ApiEnvelope<Map<String, Object>> detail(@PathVariable String id, @AuthenticationPrincipal AuthPrincipal principal) {
        return ApiEnvelope.ok(orders.detail(id, principal, false));
    }

    @GetMapping("/{id}/guest")
    ApiEnvelope<Map<String, Object>> guestDetail(
        @PathVariable String id,
        @RequestHeader(name = "X-Guest-Order-Token") @Size(max = 200) String token
    ) {
        return ApiEnvelope.ok(orders.guestDetail(id, token));
    }

    @PostMapping("/guest/lookup/request")
    ApiEnvelope<Map<String, Object>> requestGuestLookup(
        @Valid @RequestBody GuestLookupRequest request,
        HttpServletRequest servletRequest
    ) {
        rateLimiter.check("guest-lookup-req", clientIp(servletRequest) + "|" + request.orderNumber().trim().toUpperCase(), 10, Duration.ofMinutes(15));
        return ApiEnvelope.ok(orders.requestGuestLookup(request.orderNumber(), request.contact()));
    }

    @PostMapping("/guest/lookup/verify")
    ApiEnvelope<Map<String, Object>> verifyGuestLookup(
        @Valid @RequestBody GuestLookupVerifyRequest request,
        HttpServletRequest servletRequest
    ) {
        rateLimiter.check("guest-lookup-verify", clientIp(servletRequest) + "|" + request.orderNumber().trim().toUpperCase(), 15, Duration.ofMinutes(15));
        return ApiEnvelope.ok(orders.verifyGuestLookup(request.orderNumber(), request.contact(), request.code()));
    }

    @PostMapping("/{id}/cancel-requests")
    ApiEnvelope<Map<String, Object>> requestCancel(
        @PathVariable String id,
        @Valid @RequestBody CancelRequest request,
        @AuthenticationPrincipal AuthPrincipal principal,
        @RequestHeader(name = "X-Guest-Order-Token", required = false) @Size(max = 200) String guestToken,
        @RequestAttribute(name = CorrelationIdFilter.ATTRIBUTE, required = false) String correlationId
    ) {
        OrderCancelService svc = cancelProvider == null ? null : cancelProvider.getIfAvailable();
        if (svc == null) throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "SERVICE_UNAVAILABLE", "Chức năng hủy đơn chưa sẵn sàng.");
        return ApiEnvelope.ok(svc.requestCancel(id, request.reason(), principal, guestToken, correlationId));
    }

    @GetMapping("/{id}/return-eligibility")
    ApiEnvelope<Map<String, Object>> returnEligibility(
        @PathVariable String id,
        @AuthenticationPrincipal AuthPrincipal principal,
        @RequestHeader(name = "X-Guest-Order-Token", required = false) @Size(max = 200) String guestToken
    ) {
        ReturnService svc = returnProvider == null ? null : returnProvider.getIfAvailable();
        if (svc == null) throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "SERVICE_UNAVAILABLE", "Chức năng đổi trả chưa sẵn sàng.");
        return ApiEnvelope.ok(svc.eligibility(id, principal, guestToken));
    }

    @GetMapping("/{id}/returns")
    ApiEnvelope<Map<String, Object>> customerReturns(
        @PathVariable String id,
        @AuthenticationPrincipal AuthPrincipal principal,
        @RequestHeader(name = "X-Guest-Order-Token", required = false) @Size(max = 200) String guestToken
    ) {
        ReturnService svc = returnProvider == null ? null : returnProvider.getIfAvailable();
        if (svc == null) throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "SERVICE_UNAVAILABLE", "Chức năng đổi trả chưa sẵn sàng.");
        return ApiEnvelope.ok(svc.listCustomerReturns(id, principal, guestToken));
    }

    @PostMapping("/{id}/returns")
    ApiEnvelope<Map<String, Object>> createReturn(
        @PathVariable String id,
        @Valid @RequestBody CreateReturnRequest request,
        @AuthenticationPrincipal AuthPrincipal principal,
        @RequestHeader(name = "X-Guest-Order-Token", required = false) @Size(max = 200) String guestToken
    ) {
        ReturnService svc = returnProvider == null ? null : returnProvider.getIfAvailable();
        if (svc == null) throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "SERVICE_UNAVAILABLE", "Chức năng đổi trả chưa sẵn sàng.");
        return ApiEnvelope.ok(svc.createCustomerReturn(
            id,
            new ReturnService.CreateReturnCommand(
                request.type(),
                request.reason(),
                request.customerNote(),
                request.items().stream().map(i -> new ReturnService.ReturnLineInput(
                    i.orderItemId(), i.quantity(), i.exchangeVariantId()
                )).toList()
            ),
            principal,
            guestToken
        ));
    }

    @PostMapping
    ResponseEntity<ApiEnvelope<Map<String, Object>>> create(
        @Valid @RequestBody CreateOrderRequest request,
        @AuthenticationPrincipal AuthPrincipal principal,
        HttpServletRequest servletRequest,
        @RequestAttribute(name = JwtAuthenticationFilter.INVALID_CREDENTIAL_ATTRIBUTE, required = false)
        Boolean invalidCredential,
        @RequestAttribute(name = CorrelationIdFilter.ATTRIBUTE, required = false) String correlationId
    ) {
        if (principal == null && Boolean.TRUE.equals(invalidCredential)) {
            throw new ApiException(
                HttpStatus.UNAUTHORIZED,
                "ACCESS_EXPIRED",
                "Phiên đăng nhập đã hết hạn."
            );
        }
        OrderService.CreateOrder command = new OrderService.CreateOrder(
            request.email(), request.phone(), request.customerNote(), request.paymentMethod(), request.voucherCode(), request.idempotencyKey(),
            new OrderService.ShippingAddress(request.shippingAddress().recipientName(), request.shippingAddress().phone(), request.shippingAddress().line1(), request.shippingAddress().ward(), request.shippingAddress().district(), request.shippingAddress().province()),
            request.items().stream().map(item -> new OrderService.OrderItemInput(item.variantId(), item.quantity())).toList()
        );
        Map<String, Object> result = orders.create(command, principal, cartToken(servletRequest), correlationId);
        return ResponseEntity.created(URI.create("/api/orders/" + result.get("id"))).body(ApiEnvelope.ok(result));
    }

    private String cartToken(HttpServletRequest request) {
        if (request.getCookies() == null) return null;
        return Arrays.stream(request.getCookies()).filter(cookie -> "net_cart".equals(cookie.getName())).map(Cookie::getValue).findFirst().orElse(null);
    }

    private String clientIp(HttpServletRequest request) {
        String forwarded = request.getHeader("CF-Connecting-IP");
        if (forwarded == null || forwarded.isBlank()) forwarded = request.getHeader("X-Forwarded-For");
        if (forwarded == null || forwarded.isBlank()) forwarded = request.getRemoteAddr();
        return forwarded == null ? "unknown" : forwarded.split(",", 2)[0].trim();
    }

    public record GuestLookupRequest(
        @NotBlank @Size(max = 100) String orderNumber,
        @NotBlank @Size(max = 254) String contact
    ) {}
    public record GuestLookupVerifyRequest(
        @NotBlank @Size(max = 100) String orderNumber,
        @NotBlank @Size(max = 254) String contact,
        @NotBlank @Pattern(regexp = "^[0-9]{6}$", message = "Mã xác minh gồm 6 chữ số") String code
    ) {}

    public record CancelRequest(@NotBlank @Size(min = 3, max = 500) String reason) {}
    public record ReturnLineRequest(@NotBlank String orderItemId, @Min(1) @Max(20) int quantity, String exchangeVariantId) {}
    public record CreateReturnRequest(
        @NotBlank @Pattern(regexp = "^(exchange|return_refund)$") String type,
        @NotBlank @Size(min = 3, max = 500) String reason,
        @Size(max = 1000) String customerNote,
        @NotEmpty List<@Valid ReturnLineRequest> items
    ) {}

    public record CreateOrderRequest(
        @Email @NotBlank String email,
        @NotBlank @Pattern(regexp = "^(0|\\+84)[0-9]{9,10}$") String phone,
        @Size(max = 1000) String customerNote,
        @NotBlank @Pattern(regexp = "^(cod|online|sepay)$") String paymentMethod,
        @Size(max = 60) String voucherCode,
        @NotBlank @Size(max = 160) String idempotencyKey,
        @NotNull @Valid ShippingAddressRequest shippingAddress,
        @NotEmpty @Size(max = 50) List<@Valid OrderItemRequest> items
    ) {}
    public record ShippingAddressRequest(
        @NotBlank @Size(max = 100) String recipientName,
        @NotBlank @Pattern(regexp = "^(0|\\+84)[0-9]{9,10}$") String phone,
        @NotBlank @Size(max = 255) String line1,
        @Size(max = 100) String ward,
        @NotBlank @Size(max = 100) String district,
        @NotBlank @Size(max = 100) String province
    ) {}
    public record OrderItemRequest(@NotBlank String variantId,@Min(1) @Max(10) int quantity) {}
}
