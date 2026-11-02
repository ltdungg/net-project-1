package vn.netfashion.commerce.shipping;

import java.util.Map;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import vn.netfashion.commerce.cart.CartService;
import vn.netfashion.commerce.cart.VoucherPolicy;
import vn.netfashion.commerce.common.Maps;
import vn.netfashion.commerce.settings.StoreSettingsService;

@Service
public class ShippingService {
    private final StoreSettingsService settings;
    private final ObjectProvider<CartService> cartProvider;

    public ShippingService(StoreSettingsService settings) {
        this(settings, null);
    }

    @Autowired
    public ShippingService(StoreSettingsService settings, ObjectProvider<CartService> cartProvider) {
        this.settings = settings;
        this.cartProvider = cartProvider;
    }

    public ShippingQuote quote(String province, String district, long subtotalCents, String voucherCode, String serviceType) {
        StoreSettingsService.StoreSettings store = settings.current();
        StoreSettingsService.ShippingZone zone = settings.matchZone(province, district);
        boolean express = "express".equalsIgnoreCase(serviceType) && zone.expressSupported();

        boolean freeVoucher = false;
        if (voucherCode != null && !voucherCode.isBlank()) {
            CartService carts = cartProvider == null ? null : cartProvider.getIfAvailable();
            if (carts != null) {
                VoucherPolicy.Evaluation eval = carts.evaluate(voucherCode, subtotalCents);
                freeVoucher = eval.valid() && eval.freeShipping();
            }
        }

        if (!zone.serviceable()) {
            return new ShippingQuote(
                false,
                false,
                express,
                zone.code(),
                zone.name(),
                0L,
                0L,
                false,
                0L,
                zone.etaMinDays(),
                zone.etaMaxDays(),
                store.freeShippingThresholdCents(),
                "Địa chỉ thuộc khu vực hiện chưa hỗ trợ giao hàng (" + zone.name() + ")."
            );
        }

        long rawFee = (express ? zone.expressFeeCents() : zone.standardFeeCents()) + zone.remoteSurchargeCents();
        boolean freeThresholdMet = !express && subtotalCents >= store.freeShippingThresholdCents();
        boolean freeApplied = !express && (freeThresholdMet || freeVoucher);
        long finalFee = freeApplied ? 0L : rawFee;
        int minDays = zone.etaMinDays();
        int maxDays = zone.etaMaxDays();
        if (express && "NATIONWIDE_STANDARD".equals(zone.code())) {
            minDays = store.expressEtaMinDays();
            maxDays = store.expressEtaMaxDays();
        }

        String msg = freeApplied
            ? "Miễn phí giao hàng tiêu chuẩn (" + zone.name() + ", dự kiến " + minDays + "–" + maxDays + " ngày)."
            : "Phí giao hàng tới " + zone.name() + " (dự kiến " + minDays + "–" + maxDays + " ngày).";

        return new ShippingQuote(
            true,
            store.codEnabled() && zone.codSupported(),
            zone.expressSupported(),
            zone.code(),
            zone.name(),
            express ? zone.expressFeeCents() : zone.standardFeeCents(),
            zone.remoteSurchargeCents(),
            freeApplied,
            finalFee,
            minDays,
            maxDays,
            store.freeShippingThresholdCents(),
            msg
        );
    }

    public record ShippingQuote(
        boolean serviceable,
        boolean codSupported,
        boolean expressSupported,
        String zoneCode,
        String zoneName,
        long baseFeeCents,
        long remoteSurchargeCents,
        boolean freeShippingApplied,
        long shippingFeeCents,
        int etaMinDays,
        int etaMaxDays,
        long freeShippingThresholdCents,
        String message
    ) {
        public Map<String, Object> toMap() {
            return Maps.of(
                "serviceable", serviceable,
                "codSupported", codSupported,
                "expressSupported", expressSupported,
                "zoneCode", zoneCode,
                "zoneName", zoneName,
                "baseFeeCents", baseFeeCents,
                "remoteSurchargeCents", remoteSurchargeCents,
                "freeShippingApplied", freeShippingApplied,
                "shippingFeeCents", shippingFeeCents,
                "etaMinDays", etaMinDays,
                "etaMaxDays", etaMaxDays,
                "freeShippingThresholdCents", freeShippingThresholdCents,
                "message", message
            );
        }
    }
}
