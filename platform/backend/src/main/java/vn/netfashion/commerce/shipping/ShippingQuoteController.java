package vn.netfashion.commerce.shipping;

import jakarta.validation.Valid;
import java.util.Map;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import vn.netfashion.commerce.common.ApiEnvelope;

@RestController
public class ShippingQuoteController {
    private final ShippingService shipping;

    public ShippingQuoteController(ShippingService shipping) {
        this.shipping = shipping;
    }

    @PostMapping("/api/cart/shipping-quote")
    ApiEnvelope<Map<String, Object>> quote(@Valid @RequestBody QuoteRequest request) {
        return ApiEnvelope.ok(shipping.quote(
            request.province(),
            request.district(),
            request.subtotalCents() == null ? 0L : Math.max(0L, request.subtotalCents()),
            request.voucherCode(),
            request.serviceType()
        ).toMap());
    }

    public record QuoteRequest(
        String province,
        String district,
        Long subtotalCents,
        String voucherCode,
        String serviceType
    ) {}
}
