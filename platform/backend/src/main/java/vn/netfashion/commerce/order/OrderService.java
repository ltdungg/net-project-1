package vn.netfashion.commerce.order;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.Duration;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.netfashion.commerce.account.AccountService;
import vn.netfashion.commerce.auth.AuthPrincipal;
import vn.netfashion.commerce.auth.JwtService;
import vn.netfashion.commerce.cart.CartService;
import vn.netfashion.commerce.cart.VoucherPolicy;
import vn.netfashion.commerce.common.ApiException;
import vn.netfashion.commerce.common.IdempotencyKeys;
import vn.netfashion.commerce.common.Maps;
import vn.netfashion.commerce.config.AppProperties;
import vn.netfashion.commerce.notification.EmailNotificationService;
import vn.netfashion.commerce.payment.SepaySandboxProperties;
import vn.netfashion.commerce.payment.SepayTransactionPolicy;
import vn.netfashion.commerce.promotion.PromotionService;
import vn.netfashion.commerce.settings.StoreSettingsService;
import vn.netfashion.commerce.shipping.ShippingService;

@Service
public class OrderService {
    private static final SecureRandom OTP_RANDOM = new SecureRandom();
    private static final Duration GUEST_LOOKUP_OTP_TTL = Duration.ofMinutes(15);
    private static final Duration GUEST_RECOVERY_TOKEN_TTL = Duration.ofDays(30);
    private static final Set<String> NORTHERN_PROVINCE_HINTS = Set.of(
        "hà nội", "ha noi", "hải phòng", "hai phong", "quảng ninh", "quang ninh",
        "bắc ninh", "bac ninh", "hưng yên", "hung yen", "hải dương", "hai duong",
        "vĩnh phúc", "vinh phuc", "thái nguyên", "thai nguyen", "nam định", "nam dinh",
        "ninh bình", "ninh binh", "thái bình", "thai binh", "hà nam", "ha nam",
        "bắc giang", "bac giang", "phú thọ", "phu tho", "lạng sơn", "lang son",
        "hòa bình", "hoa binh", "lào cai", "lao cai", "yên bái", "yen bai",
        "sơn la", "son la", "tuyên quang", "tuyen quang", "hà giang", "ha giang",
        "cao bằng", "cao bang", "bắc kạn", "bac kan", "điện biên", "dien bien",
        "lai châu", "lai chau", "thanh hóa", "thanh hoa", "nghệ an", "nghe an",
        "hà tĩnh", "ha tinh"
    );

    private final JdbcClient jdbc;
    private final CartService carts;
    private final AccountService accounts;
    private final ObjectMapper objectMapper;
    private final JwtService jwtService;
    private final SepaySandboxProperties sepay;
    private final ObjectProvider<StoreSettingsService> settingsProvider;
    private final ObjectProvider<EmailNotificationService> emailProvider;
    private final ObjectProvider<AppProperties> appPropertiesProvider;
    private final ObjectProvider<PromotionService> promotionProvider;
    private final ObjectProvider<CacheManager> cacheManagerProvider;
    private final ObjectProvider<ShippingService> shippingProvider;

    public OrderService(JdbcClient jdbc, CartService carts, AccountService accounts, ObjectMapper objectMapper, JwtService jwtService, SepaySandboxProperties sepay) {
        this(jdbc, carts, accounts, objectMapper, jwtService, sepay, null, null, null, null, null, null);
    }

    public OrderService(
        JdbcClient jdbc,
        CartService carts,
        AccountService accounts,
        ObjectMapper objectMapper,
        JwtService jwtService,
        SepaySandboxProperties sepay,
        ObjectProvider<StoreSettingsService> settingsProvider,
        ObjectProvider<EmailNotificationService> emailProvider,
        ObjectProvider<AppProperties> appPropertiesProvider
    ) {
        this(jdbc, carts, accounts, objectMapper, jwtService, sepay, settingsProvider, emailProvider, appPropertiesProvider, null, null, null);
    }

    @Autowired
    public OrderService(
        JdbcClient jdbc,
        CartService carts,
        AccountService accounts,
        ObjectMapper objectMapper,
        JwtService jwtService,
        SepaySandboxProperties sepay,
        ObjectProvider<StoreSettingsService> settingsProvider,
        ObjectProvider<EmailNotificationService> emailProvider,
        ObjectProvider<AppProperties> appPropertiesProvider,
        ObjectProvider<PromotionService> promotionProvider,
        ObjectProvider<CacheManager> cacheManagerProvider,
        ObjectProvider<ShippingService> shippingProvider
    ) {
        this.jdbc = jdbc;
        this.carts = carts;
        this.accounts = accounts;
        this.objectMapper = objectMapper;
        this.jwtService = jwtService;
        this.sepay = sepay;
        this.settingsProvider = settingsProvider;
        this.emailProvider = emailProvider;
        this.appPropertiesProvider = appPropertiesProvider;
        this.promotionProvider = promotionProvider;
        this.cacheManagerProvider = cacheManagerProvider;
        this.shippingProvider = shippingProvider;
    }

    @Transactional
    public Map<String, Object> create(CreateOrder request, AuthPrincipal principal, String cartToken, String correlationId) {
        String ownerScope = principal != null
            ? "user:" + principal.id()
            : cartToken != null && !cartToken.isBlank()
                ? "cart:" + cartToken
                : "guest:" + request.email().trim().toLowerCase(Locale.ROOT) + ':' + request.phone();
        String idempotencyKey = IdempotencyKeys.scoped("checkout", ownerScope, request.idempotencyKey());
        advisoryLock(idempotencyKey);

        Map<String, Object> existing = jdbc.sql("select id,order_number,status,email from customer_orders where idempotency_key=:key")
            .param("key", idempotencyKey).query((rs, rowNum) -> Maps.of(
                "id", rs.getString("id"), "orderNumber", rs.getString("order_number"), "status", rs.getString("status"),
                "guestAccessToken", principal == null ? jwtService.guestOrderToken(rs.getString("id"), rs.getString("email")) : null,
                "idempotentReplay", true,
                "nextAction", Maps.of("type", "pending_payment".equals(rs.getString("status")) ? "redirect" : "confirmation",
                    "url", ("pending_payment".equals(rs.getString("status")) ? "/thanh-toan/" : "/don-hang/") + rs.getString("id"))
            )).optional().orElse(null);
        if (existing != null) return existing;
        if ("sepay".equals(request.paymentMethod()) && !sepay.configured()) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "SEPAY_NOT_CONFIGURED", "SePay Sandbox chưa được cấu hình.");
        }

        Map<String, Integer> grouped = new TreeMap<>();
        for (OrderItemInput input : request.items()) {
            int quantity = grouped.merge(input.variantId(), input.quantity(), Integer::sum);
            if (quantity > 10) throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "QUANTITY_LIMIT", "Mỗi biến thể chỉ được mua tối đa 10 sản phẩm.");
        }
        List<ResolvedItem> items = allocateInventory(grouped, request.shippingAddress().province());
        long subtotal = items.stream().mapToLong(item -> item.priceCents() * item.quantity()).sum();
        if (principal != null) accounts.ensure(principal);
        String userId = principal == null ? null : principal.id();
        VoucherPolicy.Evaluation voucher = null;
        if (request.voucherCode() != null && !request.voucherCode().isBlank()) {
            carts.lockVoucher(request.voucherCode());
            voucher = carts.evaluate(request.voucherCode(), subtotal);
            if (!voucher.valid()) throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "VOUCHER_INVALID", voucher.message());
            carts.validateCustomerUsage(voucher.couponId(), userId, request.email());
        }
        StoreSettingsService.StoreSettings storeSettings = currentStoreSettings();
        long freeThreshold = storeSettings.freeShippingThresholdCents();
        long baseShipping = storeSettings.standardShippingFeeCents();
        int etaMaxDays = storeSettings.standardEtaMaxDays();
        ShippingService shippingSvc = shippingProvider == null ? null : shippingProvider.getIfAvailable();
        if (shippingSvc != null) {
            ShippingService.ShippingQuote quote = shippingSvc.quote(
                request.shippingAddress().province(),
                request.shippingAddress().district(),
                subtotal,
                request.voucherCode(),
                "standard"
            );
            if (!quote.serviceable()) {
                throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "ZONE_UNSERVICEABLE", quote.message());
            }
            if ("cod".equals(request.paymentMethod()) && !quote.codSupported()) {
                throw new ApiException(
                    HttpStatus.UNPROCESSABLE_ENTITY,
                    "COD_NOT_SUPPORTED",
                    "Khu vực nhận hàng (" + quote.zoneName() + ") hiện chưa hỗ trợ thu hộ COD. Vui lòng chọn thanh toán trực tuyến."
                );
            }
            baseShipping = quote.baseFeeCents() + quote.remoteSurchargeCents();
            etaMaxDays = Math.max(1, quote.etaMaxDays());
        }
        VoucherPolicy.Totals totals = VoucherPolicy.totals(subtotal, voucher, freeThreshold, baseShipping);
        if ("sepay".equals(request.paymentMethod()) && (totals.grandTotalCents() < 1000 || totals.grandTotalCents() > 499_000_000)) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "SEPAY_AMOUNT_OUT_OF_RANGE", "SePay Sandbox hỗ trợ số tiền từ 1.000đ đến 499.000.000đ. Vui lòng chọn phương thức khác.");
        }
        String id = UUID.randomUUID().toString();
        String number = orderNumber();
        String status = "cod".equals(request.paymentMethod()) ? "confirmed" : "pending_payment";
        String paymentStatus = "cod".equals(request.paymentMethod()) ? "cod_pending" : "pending";
        Instant reservationExpiresAt = Instant.now().plusSeconds(!"cod".equals(request.paymentMethod()) ? 2 * 60 * 60 : 30L * 24 * 60 * 60);
        String effectiveCorrelationId = correlationId == null || correlationId.isBlank() ? UUID.randomUUID().toString() : correlationId;
        String addressJson = json(request.shippingAddress());
        String policySnapshotJson = json(resolvePolicySnapshot());

        jdbc.sql("""
            insert into customer_orders(id,order_number,user_id,email,phone,status,payment_status,fulfillment_status,
              currency,subtotal_cents,discount_total_cents,shipping_total_cents,tax_total_cents,grand_total_cents,
              shipping_address_json,policy_snapshot_json,customer_note,source,placed_at,idempotency_key)
            values(:id,:number,:userId,:email,:phone,:status,:paymentStatus,'reserved','VND',:subtotal,:discount,
              :shipping,0,:grand,cast(:address as jsonb),cast(:policy as jsonb),:note,'web',now(),:idempotencyKey)
            """).params(Maps.of(
                "id", id, "number", number, "userId", userId, "email", request.email().toLowerCase(), "phone", request.phone(),
                "status", status, "paymentStatus", paymentStatus, "subtotal", totals.subtotalCents(), "discount", totals.discountCents(),
                "shipping", totals.shippingCents(), "grand", totals.grandTotalCents(), "address", addressJson, "policy", policySnapshotJson,
                "note", request.customerNote(), "idempotencyKey", idempotencyKey
            )).update();
        jdbc.sql("""
            insert into order_status_history(id,order_id,from_status,to_status,reason,metadata_json)
            values(:id,:orderId,null,:status,'Đơn hàng được tạo từ storefront',cast(:metadata as jsonb))
            """).params(Map.of("id", UUID.randomUUID().toString(), "orderId", id, "status", status, "metadata", json(Map.of("correlationId", effectiveCorrelationId)))).update();
        jdbc.sql("""
            insert into payments(id,order_id,provider,method,status,amount_cents,currency,idempotency_key,provider_metadata_json)
            values(:id,:orderId,:provider,:method,'pending',:amount,'VND',:key,cast(:metadata as jsonb))
            """).params(Map.of(
                "id", UUID.randomUUID().toString(), "orderId", id,
                "provider", "sepay".equals(request.paymentMethod()) ? "sepay_sandbox" : "cod".equals(request.paymentMethod()) ? "cod" : "mockpay",
                "method", "sepay".equals(request.paymentMethod()) ? "bank_transfer" : request.paymentMethod(), "amount", totals.grandTotalCents(), "key", id + ":payment",
                "metadata", "sepay".equals(request.paymentMethod()) ? json(Map.of("bankAccountId", sepay.bankAccountId(), "transferContent", SepayTransactionPolicy.transferContent(id))) : "{}"
            )).update();

        Map<String, Long> parcelMerchandises = new java.util.TreeMap<>();
        long totalMerchandiseForCod = 0L;
        for (ResolvedItem item : items) {
            for (WarehouseSlice slice : item.slices()) {
                long sliceGross = item.priceCents() * slice.quantity();
                parcelMerchandises.merge(slice.warehouseId(), sliceGross, Long::sum);
                totalMerchandiseForCod += sliceGross;
            }
        }
        Map<String, Long> parcelCodAmounts = new java.util.TreeMap<>();
        if ("cod".equals(request.paymentMethod()) && !parcelMerchandises.isEmpty()) {
            long remCod = totals.grandTotalCents();
            List<String> whKeys = new ArrayList<>(parcelMerchandises.keySet());
            for (int w = 0; w < whKeys.size(); w++) {
                String wh = whKeys.get(w);
                long amount = (w == whKeys.size() - 1 || totalMerchandiseForCod <= 0)
                    ? remCod
                    : (totals.grandTotalCents() * parcelMerchandises.get(wh)) / totalMerchandiseForCod;
                remCod -= amount;
                parcelCodAmounts.put(wh, Math.max(0L, amount));
            }
        }

        Map<String, String> fulfillmentIds = createFulfillments(id, number, addressJson, items, etaMaxDays, parcelCodAmounts, "cod".equals(request.paymentMethod()));

        long remainingDiscount = totals.discountCents();
        for (int i = 0; i < items.size(); i++) {
            ResolvedItem item = items.get(i);
            String orderItemId = UUID.randomUUID().toString();
            long lineGross = item.priceCents() * item.quantity();
            long lineDiscount;
            if (subtotal <= 0 || totals.discountCents() <= 0) {
                lineDiscount = 0;
            } else if (i == items.size() - 1) {
                lineDiscount = Math.min(lineGross, Math.max(0, remainingDiscount));
            } else {
                lineDiscount = Math.min(lineGross, (lineGross * totals.discountCents()) / subtotal);
            }
            remainingDiscount -= lineDiscount;
            long lineTotal = Math.max(0, lineGross - lineDiscount);

            jdbc.sql("""
                insert into order_items(id,order_id,variant_id,sku,product_name,variant_name,image_url,quantity,unit_price_cents,discount_cents,total_cents)
                values(:id,:orderId,:variantId,:sku,:product,:variant,:image,:quantity,:price,:discount,:total)
                """).params(Maps.of(
                    "id", orderItemId, "orderId", id, "variantId", item.variantId(), "sku", item.sku(),
                    "product", item.productName(), "variant", item.color() + " / " + item.size(), "image", item.imageUrl(),
                    "quantity", item.quantity(), "price", item.priceCents(), "discount", lineDiscount, "total", lineTotal
                )).update();

            for (WarehouseSlice slice : item.slices()) {
                String reservationId = UUID.randomUUID().toString();
                int updated = jdbc.sql("""
                    update inventory_items set reserved=reserved+:quantity,version=version+1,updated_at=now()
                    where id=:id and on_hand-reserved-safety_stock>=:quantity
                    """).params(Map.of("quantity", slice.quantity(), "id", slice.inventoryItemId())).update();
                if (updated != 1) throw new ApiException(HttpStatus.CONFLICT, "INVENTORY_CHANGED", "Tồn kho vừa thay đổi. Vui lòng kiểm tra lại giỏ hàng.");
                jdbc.sql("""
                    insert into inventory_reservations(id,inventory_item_id,order_id,quantity,status,expires_at)
                    values(:id,:item,:orderId,:quantity,'active',:expiresAt)
                    """).params(Map.of(
                        "id", reservationId, "item", slice.inventoryItemId(), "orderId", id,
                        "quantity", slice.quantity(), "expiresAt", java.sql.Timestamp.from(reservationExpiresAt)
                    )).update();
                jdbc.sql("""
                    insert into fulfillment_items(id,fulfillment_id,order_item_id,reservation_id,quantity)
                    values(:id,:fulfillmentId,:orderItemId,:reservationId,:quantity)
                    """).params(Map.of(
                        "id", UUID.randomUUID().toString(),
                        "fulfillmentId", fulfillmentIds.get(slice.warehouseId()),
                        "orderItemId", orderItemId,
                        "reservationId", reservationId,
                        "quantity", slice.quantity()
                    )).update();
                int balance = slice.onHand();
                jdbc.sql("""
                    insert into inventory_movements(id,inventory_item_id,type,quantity_delta,balance_after,reference_type,reference_id,reason,idempotency_key,actor_user_id)
                    values(:id,:item,'reservation',0,:balance,'order',:orderId,'Giữ tồn cho đơn hàng',:key,:actor)
                    """).params(Maps.of(
                        "id", UUID.randomUUID().toString(), "item", slice.inventoryItemId(), "balance", balance,
                        "orderId", id, "key", id + ":reserve:" + item.variantId() + ':' + slice.warehouseId(), "actor", userId
                    )).update();
            }
        }

        if (voucher != null && voucher.valid()) {
            String promoStatus = "cod".equals(request.paymentMethod()) ? "committed" : "reserved";
            long shippingDiscount = (voucher.freeShipping() && subtotal < freeThreshold) ? baseShipping : 0L;
            jdbc.sql("""
                insert into order_promotions(id,order_id,promotion_id,coupon_id,name_snapshot,discount_cents,status,shipping_discount_cents)
                values(:id,:orderId,:promotionId,:couponId,:name,:discount,:status,:shippingDiscount)
                """).params(Map.of(
                    "id", UUID.randomUUID().toString(), "orderId", id, "promotionId", voucher.promotionId(),
                    "couponId", voucher.couponId(), "name", voucher.name() + " (" + voucher.code() + ")",
                    "discount", voucher.savingsCents(), "status", promoStatus, "shippingDiscount", shippingDiscount
                )).update();
            jdbc.sql("update promotions set usage_count=usage_count+1,updated_at=now() where id=:id").param("id", voucher.promotionId()).update();
            jdbc.sql("update coupons set usage_count=usage_count+1,updated_at=now() where id=:id").param("id", voucher.couponId()).update();
        }

        jdbc.sql("""
            insert into outbox_events(id,aggregate_type,aggregate_id,event_type,payload_json)
            values(:id,'order',:orderId,'order.created',cast(:payload as jsonb))
            """).params(Map.of("id", UUID.randomUUID().toString(), "orderId", id, "payload", json(Map.of("orderNumber", number, "email", request.email())))).update();
        String cartId = carts.cartId(cartToken, principal);
        if (cartId != null) {
            jdbc.sql("delete from cart_items where cart_id=:id").param("id", cartId).update();
            jdbc.sql("update carts set coupon_code=null,updated_at=now() where id=:id").param("id", cartId).update();
        }
        evictCatalogCache();

        return Maps.of(
            "id", id, "orderNumber", number, "status", status, "paymentMethod", request.paymentMethod(),
            "guestAccessToken", principal == null ? jwtService.guestOrderToken(id, request.email()) : null,
            "reservationExpiresAt", reservationExpiresAt.toEpochMilli(),
            "shipmentCount", fulfillmentIds.size(),
            "voucher", voucher == null ? null : Maps.of("code", voucher.code(), "name", voucher.name(), "savingsCents", voucher.savingsCents()),
            "totals", Maps.of("subtotalCents", totals.subtotalCents(), "discountCents", totals.discountCents(), "shippingTotalCents", totals.shippingCents(), "grandTotalCents", totals.grandTotalCents()),
            "nextAction", Maps.of("type", !"cod".equals(request.paymentMethod()) ? "redirect" : "confirmation", "url", !"cod".equals(request.paymentMethod()) ? "/thanh-toan/" + id : "/don-hang/" + id)
        );
    }

    public Map<String, Object> guestDetail(String id, String token) {
        String email = jdbc.sql("select email from customer_orders where id=:id")
            .param("id", id)
            .query(String.class)
            .optional()
            .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "ORDER_NOT_FOUND", "Không tìm thấy đơn hàng."));
        if (!isValidGuestToken(id, email, token)) {
            throw new ApiException(HttpStatus.NOT_FOUND, "ORDER_NOT_FOUND", "Không tìm thấy đơn hàng hoặc phiên tra cứu đã hết hạn.");
        }
        return detail(id, null, true);
    }

    public boolean isValidGuestToken(String orderId, String email, String token) {
        if (token == null || token.isBlank()) return false;
        if (jwtService.verifyGuestOrderToken(orderId, email, token)) return true;
        String hash = jwtService.hash(token);
        String tokenId = jdbc.sql("""
            select id from guest_order_access_tokens
            where order_id=:orderId and token_hash=:hash and revoked_at is null and expires_at>now()
            """)
            .params(Map.of("orderId", orderId, "hash", hash))
            .query(String.class)
            .optional()
            .orElse(null);
        if (tokenId == null) return false;
        jdbc.sql("update guest_order_access_tokens set last_used_at=now() where id=:id").param("id", tokenId).update();
        return true;
    }

    @Transactional
    public Map<String, Object> requestGuestLookup(String orderNumberRaw, String contactRaw) {
        String orderNumber = orderNumberRaw == null ? "" : orderNumberRaw.trim().toUpperCase(Locale.ROOT);
        String contact = contactRaw == null ? "" : contactRaw.trim();
        String normEmail = contact.toLowerCase(Locale.ROOT);
        String normPhone = normalizePhone(contact);

        GuestOrderMatch match = jdbc.sql("""
            select id,order_number,email,phone
            from customer_orders
            where upper(order_number)=:orderNumber
              and (lower(email)=:email or (:phone<>'' and regexp_replace(phone,'[^0-9]','','g')=:phone))
            """)
            .params(Map.of("orderNumber", orderNumber, "email", normEmail, "phone", normPhone))
            .query((rs, rowNum) -> new GuestOrderMatch(
                rs.getString("id"), rs.getString("order_number"), rs.getString("email"), rs.getString("phone")
            ))
            .optional()
            .orElse(null);

        if (match == null) {
            throw new ApiException(
                HttpStatus.NOT_FOUND,
                "GUEST_ORDER_NOT_FOUND",
                "Không tìm thấy đơn hàng khớp với mã đơn và email/số điện thoại đã nhập."
            );
        }

        jdbc.sql("update guest_lookup_otps set consumed_at=now() where order_id=:orderId and consumed_at is null")
            .param("orderId", match.id()).update();

        String otp = String.format("%06d", OTP_RANDOM.nextInt(1_000_000));
        Instant expiresAt = Instant.now().plus(GUEST_LOOKUP_OTP_TTL);
        jdbc.sql("""
            insert into guest_lookup_otps(id,order_id,order_number,email,phone,code_hash,expires_at)
            values(:id,:orderId,:orderNumber,:email,:phone,:codeHash,:expiresAt)
            """)
            .params(Maps.of(
                "id", UUID.randomUUID().toString(),
                "orderId", match.id(),
                "orderNumber", match.orderNumber(),
                "email", match.email(),
                "phone", match.phone(),
                "codeHash", jwtService.hash(otp),
                "expiresAt", Timestamp.from(expiresAt)
            ))
            .update();

        EmailNotificationService mailer = emailProvider == null ? null : emailProvider.getIfAvailable();
        if (mailer != null) {
            mailer.sendGuestOrderLookupCode(match.email(), match.orderNumber(), match.id(), otp, expiresAt);
        }

        AppProperties props = appPropertiesProvider == null ? null : appPropertiesProvider.getIfAvailable();
        boolean isLocal = props != null && "local".equalsIgnoreCase(props.environment());
        return Maps.of(
            "sent", true,
            "orderNumber", match.orderNumber(),
            "maskedEmail", maskEmail(match.email()),
            "expiresInSeconds", GUEST_LOOKUP_OTP_TTL.toSeconds(),
            "developmentOtp", isLocal ? otp : null
        );
    }

    @Transactional
    public Map<String, Object> verifyGuestLookup(String orderNumberRaw, String contactRaw, String codeRaw) {
        String orderNumber = orderNumberRaw == null ? "" : orderNumberRaw.trim().toUpperCase(Locale.ROOT);
        String contact = contactRaw == null ? "" : contactRaw.trim();
        String normEmail = contact.toLowerCase(Locale.ROOT);
        String normPhone = normalizePhone(contact);
        String code = codeRaw == null ? "" : codeRaw.trim();

        OtpRow row = jdbc.sql("""
            select o.id otp_id,o.order_id,o.order_number,o.email,o.code_hash,o.attempts
            from guest_lookup_otps o
            join customer_orders co on co.id=o.order_id
            where upper(o.order_number)=:orderNumber
              and (lower(co.email)=:email or (:phone<>'' and regexp_replace(co.phone,'[^0-9]','','g')=:phone))
              and o.consumed_at is null and o.expires_at>now()
            order by o.created_at desc
            limit 1
            for update of o
            """)
            .params(Map.of("orderNumber", orderNumber, "email", normEmail, "phone", normPhone))
            .query((rs, rowNum) -> new OtpRow(
                rs.getString("otp_id"), rs.getString("order_id"), rs.getString("order_number"),
                rs.getString("email"), rs.getString("code_hash"), rs.getInt("attempts")
            ))
            .optional()
            .orElseThrow(() -> new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "OTP_INVALID", "Mã xác minh không tồn tại hoặc đã hết hạn. Vui lòng yêu cầu mã mới."));

        if (row.attempts() >= 5) {
            jdbc.sql("update guest_lookup_otps set consumed_at=now() where id=:id").param("id", row.otpId()).update();
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "OTP_LOCKED", "Bạn đã nhập sai quá số lần cho phép. Vui lòng yêu cầu mã xác minh mới.");
        }

        if (!jwtService.hash(code).equals(row.codeHash())) {
            jdbc.sql("update guest_lookup_otps set attempts=attempts+1 where id=:id").param("id", row.otpId()).update();
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "OTP_INVALID", "Mã xác minh chưa chính xác.");
        }

        jdbc.sql("update guest_lookup_otps set consumed_at=now() where id=:id").param("id", row.otpId()).update();
        String rawAccessToken = jwtService.randomRefreshToken();
        Instant expiresAt = Instant.now().plus(GUEST_RECOVERY_TOKEN_TTL);
        jdbc.sql("""
            insert into guest_order_access_tokens(id,order_id,email,token_hash,expires_at)
            values(:id,:orderId,:email,:tokenHash,:expiresAt)
            """)
            .params(Maps.of(
                "id", UUID.randomUUID().toString(),
                "orderId", row.orderId(),
                "email", row.email(),
                "tokenHash", jwtService.hash(rawAccessToken),
                "expiresAt", Timestamp.from(expiresAt)
            ))
            .update();

        return Maps.of(
            "orderId", row.orderId(),
            "orderNumber", row.orderNumber(),
            "guestAccessToken", rawAccessToken,
            "expiresAt", expiresAt.toEpochMilli()
        );
    }

    private StoreSettingsService.StoreSettings currentStoreSettings() {
        StoreSettingsService settings = settingsProvider == null ? null : settingsProvider.getIfAvailable();
        return settings != null ? settings.current() : StoreSettingsService.StoreSettings.defaults();
    }

    private void evictCatalogCache() {
        CacheManager cacheManager = cacheManagerProvider == null ? null : cacheManagerProvider.getIfAvailable();
        if (cacheManager == null) return;
        Cache cache = cacheManager.getCache("catalog");
        if (cache != null) cache.clear();
    }

    private Map<String, Object> resolvePolicySnapshot() {
        return currentStoreSettings().toMap();
    }

    private static String normalizePhone(String raw) {
        if (raw == null) return "";
        String digits = raw.replaceAll("[^0-9]", "");
        if (digits.startsWith("84") && digits.length() >= 11) {
            digits = "0" + digits.substring(2);
        }
        return digits;
    }

    private static String maskEmail(String email) {
        int at = email.indexOf('@');
        if (at <= 1) return "***" + (at >= 0 ? email.substring(at) : "");
        return email.charAt(0) + "***" + email.substring(at - 1);
    }

    private void advisoryLock(String key) {
        jdbc.sql("select pg_advisory_xact_lock(hashtextextended(cast(:key as text), 0))")
            .param("key", key)
            .query((rs, rowNumber) -> Boolean.TRUE)
            .single();
    }

    public Map<String, Object> list(AuthPrincipal principal) {
        if (principal == null) throw new ApiException(HttpStatus.UNAUTHORIZED, "AUTH_REQUIRED", "Bạn cần đăng nhập.");
        List<Map<String, Object>> items = jdbc.sql("""
            select id,order_number,status,payment_status,fulfillment_status,grand_total_cents,placed_at,created_at
            from customer_orders where user_id=:userId order by created_at desc limit 50
            """).param("userId", principal.id()).query((rs, rowNum) -> Maps.of(
                "id", rs.getString("id"), "orderNumber", rs.getString("order_number"), "status", rs.getString("status"),
                "paymentStatus", rs.getString("payment_status"), "fulfillmentStatus", rs.getString("fulfillment_status"),
                "grandTotalCents", rs.getLong("grand_total_cents"), "placedAt", epoch(rs, "placed_at"), "createdAt", epoch(rs, "created_at")
            )).list();
        return Maps.of("items", items, "total", items.size());
    }

    public Map<String, Object> detail(String id, AuthPrincipal principal, boolean admin) {
        String where = admin ? "o.id=:id" : "o.id=:id and o.user_id=:userId";
        Map<String, Object> order = jdbc.sql("""
            select o.*,extract(epoch from o.created_at)*1000 created_ms,extract(epoch from o.placed_at)*1000 placed_ms
            from customer_orders o where %s
            """.formatted(where))
            .params(Maps.of("id", id, "userId", principal == null ? "" : principal.id()))
            .query((rs, rowNum) -> Maps.of(
                "id", rs.getString("id"), "orderNumber", rs.getString("order_number"), "email", rs.getString("email"), "phone", rs.getString("phone"),
                "status", rs.getString("status"), "paymentStatus", rs.getString("payment_status"), "fulfillmentStatus", rs.getString("fulfillment_status"),
                "subtotalCents", rs.getLong("subtotal_cents"), "discountTotalCents", rs.getLong("discount_total_cents"),
                "shippingTotalCents", rs.getLong("shipping_total_cents"), "grandTotalCents", rs.getLong("grand_total_cents"),
                "shippingAddress", parseJson(rs.getString("shipping_address_json")),
                "policySnapshot", parseJson(rs.getString("policy_snapshot_json")),
                "customerNote", rs.getString("customer_note"),
                "placedAt", rs.getBigDecimal("placed_ms") == null ? null : rs.getBigDecimal("placed_ms").longValue(), "createdAt", rs.getBigDecimal("created_ms").longValue()
            )).optional().orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "ORDER_NOT_FOUND", "Không tìm thấy đơn hàng."));
        List<Map<String, Object>> items = jdbc.sql("select * from order_items where order_id=:id order by created_at")
            .param("id", id).query((rs, rowNum) -> Maps.of(
                "id", rs.getString("id"), "sku", rs.getString("sku"), "productName", rs.getString("product_name"),
                "variantName", rs.getString("variant_name"), "imageUrl", rs.getString("image_url"), "quantity", rs.getInt("quantity"),
                "unitPriceCents", rs.getLong("unit_price_cents"), "totalCents", rs.getLong("total_cents")
            )).list();
        List<Map<String, Object>> history = jdbc.sql("""
            select from_status,to_status,reason,extract(epoch from created_at)*1000 created_ms
            from order_status_history where order_id=:id order by created_at
            """).param("id", id).query((rs, rowNum) -> Maps.of(
                "fromStatus", rs.getString("from_status"), "toStatus", rs.getString("to_status"), "reason", rs.getString("reason"),
                "createdAt", rs.getBigDecimal("created_ms").longValue()
            )).list();
        order.put("items", items);
        order.put("paymentProvider", jdbc.sql("select provider from payments where order_id=:id order by created_at limit 1")
            .param("id", id).query(String.class).optional().orElse("cod"));
        order.put("history", history);
        order.put("fulfillments", customerFulfillments(id));
        order.put("cancelRequests", jdbc.sql("""
            select id,reason,status,decision_note,
              extract(epoch from created_at)*1000 created_ms,
              extract(epoch from decided_at)*1000 decided_ms
            from order_cancel_requests where order_id=:id order by created_at desc
            """).param("id", id).query((rs, rowNum) -> Maps.of(
                "id", rs.getString("id"),
                "reason", rs.getString("reason"),
                "status", rs.getString("status"),
                "decisionNote", rs.getString("decision_note"),
                "createdAt", epochMillis(rs, "created_ms"),
                "decidedAt", epochMillis(rs, "decided_ms")
            )).list());
        order.put("returns", jdbc.sql("""
            select id,rma_number,type,reason,status,fee_payer,return_shipping_fee_cents,refund_amount_cents,
              inspection_outcome,inspection_note,extract(epoch from created_at)*1000 created_ms
            from return_requests where order_id=:id order by created_at desc
            """).param("id", id).query((rs, rowNum) -> Maps.of(
                "id", rs.getString("id"),
                "rmaNumber", rs.getString("rma_number"),
                "type", rs.getString("type"),
                "reason", rs.getString("reason"),
                "status", rs.getString("status"),
                "feePayer", rs.getString("fee_payer"),
                "returnShippingFeeCents", rs.getLong("return_shipping_fee_cents"),
                "refundAmountCents", rs.getLong("refund_amount_cents"),
                "inspectionOutcome", rs.getString("inspection_outcome"),
                "inspectionNote", rs.getString("inspection_note"),
                "createdAt", epochMillis(rs, "created_ms")
            )).list());
        order.put("refunds", jdbc.sql("""
            select id,refund_number,reason,amount_cents,method,status,failure_message,
              extract(epoch from processed_at)*1000 processed_ms,
              extract(epoch from created_at)*1000 created_ms
            from refunds where order_id=:id order by created_at desc
            """).param("id", id).query((rs, rowNum) -> Maps.of(
                "id", rs.getString("id"),
                "refundNumber", rs.getString("refund_number"),
                "reason", rs.getString("reason"),
                "amountCents", rs.getLong("amount_cents"),
                "method", rs.getString("method"),
                "status", rs.getString("status"),
                "failureMessage", rs.getString("failure_message"),
                "processedAt", epochMillis(rs, "processed_ms"),
                "createdAt", epochMillis(rs, "created_ms")
            )).list());
        return order;
    }

    private Map<String, String> createFulfillments(
        String orderId,
        String orderNumber,
        String addressJson,
        List<ResolvedItem> items,
        int etaMaxDays,
        Map<String, Long> parcelCodAmounts,
        boolean codOrder
    ) {
        Map<String, String> fulfillmentIds = new TreeMap<>();
        for (ResolvedItem item : items) {
            for (WarehouseSlice slice : item.slices()) {
                fulfillmentIds.putIfAbsent(slice.warehouseId(), UUID.randomUUID().toString());
            }
        }

        int index = 1;
        for (Map.Entry<String, String> entry : fulfillmentIds.entrySet()) {
            String shipmentNumber = "SHP-" + orderNumber.replaceFirst("^NET-", "") + '-' + String.format("%02d", index++);
            long codAmt = parcelCodAmounts.getOrDefault(entry.getKey(), 0L);
            jdbc.sql("""
                insert into fulfillments(
                  id,shipment_number,order_id,warehouse_id,status,address_snapshot_json,
                  estimated_delivery_at,idempotency_key,cod_amount_cents
                ) values(
                  :id,:shipmentNumber,:orderId,:warehouseId,'pending',cast(:address as jsonb),
                  :estimatedDeliveryAt,:idempotencyKey,:codAmt
                )
                """).params(Map.of(
                    "id", entry.getValue(),
                    "shipmentNumber", shipmentNumber,
                    "orderId", orderId,
                    "warehouseId", entry.getKey(),
                    "address", addressJson,
                    "estimatedDeliveryAt", java.sql.Timestamp.from(Instant.now().plusSeconds(Math.max(1L, etaMaxDays) * 24L * 60 * 60)),
                    "idempotencyKey", "shipment:" + orderId + ':' + entry.getKey(),
                    "codAmt", codAmt
                )).update();
            if (codOrder) {
                jdbc.sql("""
                    insert into cod_collections(id,fulfillment_id,order_id,carrier,expected_cod_cents,status)
                    values(:id,:fid,:oid,'NÉT Express',:expected,'pending_collection')
                    on conflict(fulfillment_id) do nothing
                    """).params(Map.of(
                        "id", "codcol-" + entry.getValue(),
                        "fid", entry.getValue(),
                        "oid", orderId,
                        "expected", codAmt
                    )).update();
            }
            jdbc.sql("""
                insert into fulfillment_events(id,fulfillment_id,from_status,to_status,reason,metadata_json)
                values(:id,:fulfillmentId,null,'pending','Tự động tạo phiếu giao khi tiếp nhận đơn',cast(:metadata as jsonb))
                """).params(Map.of(
                    "id", UUID.randomUUID().toString(),
                    "fulfillmentId", entry.getValue(),
                    "metadata", json(Map.of("shipmentNumber", shipmentNumber, "warehouseId", entry.getKey()))
                )).update();
            jdbc.sql("""
                insert into outbox_events(id,aggregate_type,aggregate_id,event_type,payload_json)
                values(:id,'fulfillment',:fulfillmentId,'fulfillment.created',cast(:payload as jsonb))
                """).params(Map.of(
                    "id", UUID.randomUUID().toString(),
                    "fulfillmentId", entry.getValue(),
                    "payload", json(Map.of(
                        "orderId", orderId,
                        "shipmentNumber", shipmentNumber,
                        "warehouseId", entry.getKey()
                    ))
                )).update();
        }
        return fulfillmentIds;
    }

    private List<Map<String, Object>> customerFulfillments(String orderId) {
        List<Map<String, Object>> rows = jdbc.sql("""
            select f.id,f.shipment_number,f.status,f.shipment_type,f.carrier,f.service_code,f.tracking_number,
              f.cod_amount_cents,f.fee_payer,f.redelivery_fee_cents,f.return_fee_cents,f.last_failure_reason,
              extract(epoch from f.estimated_delivery_at)*1000 estimated_delivery_ms,
              extract(epoch from f.shipped_at)*1000 shipped_ms,
              extract(epoch from f.delivered_at)*1000 delivered_ms,
              extract(epoch from f.updated_at)*1000 updated_ms
            from fulfillments f where f.order_id=:orderId order by f.created_at,f.id
            """).param("orderId", orderId).query((rs, rowNum) -> Maps.of(
                "id", rs.getString("id"),
                "shipmentNumber", rs.getString("shipment_number"),
                "status", rs.getString("status"),
                "shipmentType", rs.getString("shipment_type"),
                "carrier", rs.getString("carrier"),
                "serviceCode", rs.getString("service_code"),
                "trackingNumber", rs.getString("tracking_number"),
                "codAmountCents", rs.getLong("cod_amount_cents"),
                "feePayer", rs.getString("fee_payer"),
                "redeliveryFeeCents", rs.getLong("redelivery_fee_cents"),
                "returnFeeCents", rs.getLong("return_fee_cents"),
                "lastFailureReason", rs.getString("last_failure_reason"),
                "estimatedDeliveryAt", epochMillis(rs, "estimated_delivery_ms"),
                "shippedAt", epochMillis(rs, "shipped_ms"),
                "deliveredAt", epochMillis(rs, "delivered_ms"),
                "updatedAt", epochMillis(rs, "updated_ms")
            )).list();
        for (Map<String, Object> f : rows) {
            f.put("items", jdbc.sql("""
                select oi.sku,oi.product_name,oi.variant_name,fi.quantity,fi.delivered_quantity,fi.returned_quantity,fi.item_status
                from fulfillment_items fi join order_items oi on oi.id=fi.order_item_id
                where fi.fulfillment_id=:fid order by oi.created_at
                """).param("fid", f.get("id")).query((rs, rowNum) -> Maps.of(
                    "sku", rs.getString("sku"),
                    "productName", rs.getString("product_name"),
                    "variantName", rs.getString("variant_name"),
                    "quantity", rs.getInt("quantity"),
                    "deliveredQuantity", rs.getInt("delivered_quantity"),
                    "returnedQuantity", rs.getInt("returned_quantity"),
                    "itemStatus", rs.getString("item_status")
                )).list());
        }
        return rows;
    }

    private List<ResolvedItem> allocateInventory(Map<String, Integer> grouped, String province) {
        if (grouped.isEmpty()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "EMPTY_ITEMS", "Đơn hàng cần ít nhất một sản phẩm.");
        }
        List<LockedStockRow> lockedRows = jdbc.sql("""
            select pv.id variant_id,pv.sku,pv.size,pv.color,pv.price_cents,p.name product_name,
                   coalesce(pmc.public_url, pmp.public_url) public_url,
                   ii.id inventory_item_id,ii.warehouse_id,w.code warehouse_code,ii.on_hand,ii.reserved,ii.safety_stock,ii.version
            from product_variants pv
            join products p on p.id=pv.product_id
            join inventory_items ii on ii.variant_id=pv.id
            join warehouses w on w.id=ii.warehouse_id
            left join lateral (
              select public_url from product_media
              where product_id=p.id and color=pv.color
              order by is_primary desc,sort_order asc,created_at asc limit 1
            ) pmc on true
            left join lateral (
              select public_url from product_media
              where product_id=p.id
              order by is_primary desc,sort_order asc,created_at asc limit 1
            ) pmp on true
            where pv.id in (:variantIds) and pv.status='active' and p.status='active' and w.status='active'
            order by ii.id asc
            for update of ii
            """)
            .param("variantIds", new ArrayList<>(grouped.keySet()))
            .query((rs, rowNum) -> new LockedStockRow(
                rs.getString("variant_id"), rs.getString("sku"), rs.getString("size"), rs.getString("color"),
                rs.getLong("price_cents"), rs.getString("product_name"), rs.getString("public_url"),
                rs.getString("inventory_item_id"), rs.getString("warehouse_id"), rs.getString("warehouse_code"),
                rs.getInt("on_hand"), rs.getInt("reserved"), rs.getInt("safety_stock"), rs.getInt("version")
            ))
            .list();

        Map<String, List<LockedStockRow>> byVariant = new LinkedHashMap<>();
        Map<String, String> warehouseCodes = new LinkedHashMap<>();
        for (LockedStockRow row : lockedRows) {
            byVariant.computeIfAbsent(row.variantId(), ignored -> new ArrayList<>()).add(row);
            warehouseCodes.putIfAbsent(row.warehouseId(), row.warehouseCode());
        }

        for (Map.Entry<String, Integer> entry : grouped.entrySet()) {
            List<LockedStockRow> variantRows = byVariant.get(entry.getKey());
            if (variantRows == null || variantRows.isEmpty()) {
                throw new ApiException(HttpStatus.CONFLICT, "VARIANT_UNAVAILABLE", "Một sản phẩm không còn được mở bán hoặc hết hàng.");
            }
            int totalSellable = variantRows.stream().mapToInt(LockedStockRow::sellable).sum();
            if (totalSellable < entry.getValue()) {
                String sku = variantRows.get(0).sku();
                throw new ApiException(
                    HttpStatus.CONFLICT,
                    "VARIANT_UNAVAILABLE",
                    "Biến thể " + sku + " chỉ còn " + totalSellable + " sản phẩm khả dụng."
                );
            }
        }

        String preferredCode = isNorthernProvince(province) ? "HN-01" : "HCM-01";
        List<String> rankedWarehouses = new ArrayList<>(warehouseCodes.keySet());
        rankedWarehouses.sort(
            Comparator.comparingInt((String wid) -> warehouseCodes.getOrDefault(wid, "").equalsIgnoreCase(preferredCode) ? 0 : 1)
                .thenComparing(wid -> warehouseCodes.getOrDefault(wid, ""))
        );

        String singleWarehouseId = null;
        for (String candidateWarehouse : rankedWarehouses) {
            boolean coversAll = true;
            for (Map.Entry<String, Integer> entry : grouped.entrySet()) {
                int avail = byVariant.get(entry.getKey()).stream()
                    .filter(r -> r.warehouseId().equals(candidateWarehouse))
                    .mapToInt(LockedStockRow::sellable)
                    .sum();
                if (avail < entry.getValue()) {
                    coversAll = false;
                    break;
                }
            }
            if (coversAll) {
                singleWarehouseId = candidateWarehouse;
                break;
            }
        }

        List<ResolvedItem> resolved = new ArrayList<>();
        for (Map.Entry<String, Integer> entry : grouped.entrySet()) {
            List<LockedStockRow> rows = byVariant.get(entry.getKey());
            LockedStockRow meta = rows.get(0);
            int needed = entry.getValue();
            List<WarehouseSlice> slices = new ArrayList<>();
            if (singleWarehouseId != null) {
                String chosen = singleWarehouseId;
                LockedStockRow row = rows.stream().filter(r -> r.warehouseId().equals(chosen)).findFirst().orElseThrow();
                slices.add(new WarehouseSlice(row.inventoryItemId(), row.warehouseId(), row.warehouseCode(), row.onHand(), needed));
            } else {
                int remaining = needed;
                for (String whId : rankedWarehouses) {
                    if (remaining <= 0) break;
                    for (LockedStockRow row : rows) {
                        if (!row.warehouseId().equals(whId) || row.sellable() <= 0) continue;
                        int take = Math.min(remaining, row.sellable());
                        if (take > 0) {
                            slices.add(new WarehouseSlice(row.inventoryItemId(), row.warehouseId(), row.warehouseCode(), row.onHand(), take));
                            remaining -= take;
                        }
                    }
                }
                if (remaining > 0) {
                    throw new ApiException(HttpStatus.CONFLICT, "VARIANT_UNAVAILABLE", "Không đủ tồn kho khả dụng để phân bổ đơn hàng.");
                }
            }
            resolved.add(new ResolvedItem(
                meta.variantId(), meta.sku(), meta.size(), meta.color(), meta.priceCents(),
                meta.productName(), meta.imageUrl(), needed, slices
            ));
        }
        return resolved;
    }

    private static boolean isNorthernProvince(String province) {
        if (province == null || province.isBlank()) return false;
        String normalized = province.trim().toLowerCase(Locale.ROOT);
        for (String hint : NORTHERN_PROVINCE_HINTS) {
            if (normalized.contains(hint)) return true;
        }
        return false;
    }

    private String json(Object value) {
        try { return objectMapper.writeValueAsString(value); }
        catch (JacksonException exception) { throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "JSON_INVALID", "Dữ liệu JSON không hợp lệ."); }
    }

    private Object parseJson(String value) {
        if (value == null || value.isBlank()) return null;
        try { return objectMapper.readValue(value, Object.class); }
        catch (JacksonException exception) { throw new IllegalStateException("Dữ liệu địa chỉ đơn hàng không hợp lệ.", exception); }
    }

    private Long epoch(ResultSet rs, String column) throws SQLException {
        java.sql.Timestamp value = rs.getTimestamp(column);
        return value == null ? null : value.toInstant().toEpochMilli();
    }

    private Long epochMillis(ResultSet rs, String column) throws SQLException {
        java.math.BigDecimal value = rs.getBigDecimal(column);
        return value == null ? null : value.longValue();
    }

    private String orderNumber() {
        String stamp = DateTimeFormatter.ofPattern("yyMMdd").withZone(ZoneOffset.UTC).format(Instant.now());
        return "NET-" + stamp + "-" + UUID.randomUUID().toString().substring(0, 6).toUpperCase();
    }

    public record CreateOrder(String email,String phone,String customerNote,String paymentMethod,String voucherCode,String idempotencyKey,ShippingAddress shippingAddress,List<OrderItemInput> items) {}
    public record ShippingAddress(String recipientName,String phone,String line1,String ward,String district,String province) {}
    public record OrderItemInput(String variantId,int quantity) {}
    private record LockedStockRow(String variantId,String sku,String size,String color,long priceCents,String productName,String imageUrl,String inventoryItemId,String warehouseId,String warehouseCode,int onHand,int reserved,int safetyStock,int version) {
        int sellable() { return Math.max(0, onHand - reserved - safetyStock); }
    }
    private record WarehouseSlice(String inventoryItemId,String warehouseId,String warehouseCode,int onHand,int quantity) {}
    private record ResolvedItem(String variantId,String sku,String size,String color,long priceCents,String productName,String imageUrl,int quantity,List<WarehouseSlice> slices) {}
    private record GuestOrderMatch(String id, String orderNumber, String email, String phone) {}
    private record OtpRow(String otpId, String orderId, String orderNumber, String email, String codeHash, int attempts) {}
}
