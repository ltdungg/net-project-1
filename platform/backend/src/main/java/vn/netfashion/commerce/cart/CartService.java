package vn.netfashion.commerce.cart;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.netfashion.commerce.auth.AuthPrincipal;
import vn.netfashion.commerce.catalog.CatalogService;
import vn.netfashion.commerce.common.ApiException;
import vn.netfashion.commerce.common.Maps;
import vn.netfashion.commerce.settings.StoreSettingsService;

@Service
public class CartService {
    private final JdbcClient jdbc;
    private final CatalogService catalog;
    private final ObjectProvider<StoreSettingsService> settingsProvider;

    public CartService(JdbcClient jdbc, CatalogService catalog) {
        this(jdbc, catalog, null);
    }

    @Autowired
    public CartService(
        JdbcClient jdbc,
        CatalogService catalog,
        ObjectProvider<StoreSettingsService> settingsProvider
    ) {
        this.jdbc = jdbc;
        this.catalog = catalog;
        this.settingsProvider = settingsProvider;
    }

    public Map<String, Object> cart(String token) {
        return cart(token, null);
    }

    @Transactional
    public Map<String, Object> cart(String token, AuthPrincipal principal) {
        CartRow cart = resolveCart(principal, token, true);
        if (cart == null) return empty();

        List<CartLineRow> rows = jdbc.sql("""
            select ci.id,ci.variant_id,ci.quantity,ci.unit_price_cents,
              coalesce(ci.added_unit_price_cents, ci.unit_price_cents) added_price_cents,
              pv.sku,pv.size,pv.color,pv.color_hex,pv.price_cents live_price_cents,
              pv.compare_at_price_cents,pv.status variant_status,
              p.id product_id,p.slug,p.name product_name,p.subtitle,p.material,p.status product_status,
              pm.public_url,pm.alt_text,
              coalesce((
                select sum(greatest(ii.on_hand-ii.reserved-ii.safety_stock,0))
                from inventory_items ii
                join warehouses w on w.id=ii.warehouse_id and w.status='active'
                where ii.variant_id=pv.id
              ), 0) available_atp
            from cart_items ci
            left join product_variants pv on pv.id=ci.variant_id
            left join products p on p.id=pv.product_id
            left join lateral (
              select public_url,alt_text from product_media
              where product_id=p.id
              order by is_primary desc,sort_order asc,created_at asc limit 1
            ) pm on true
            where ci.cart_id=:cartId
            order by ci.created_at
            """).param("cartId", cart.id()).query(this::cartLineRow).list();

        List<Map<String, Object>> items = new ArrayList<>();
        long validSubtotal = 0;
        int totalItemCount = 0;
        int validItemCount = 0;
        int issueItemCount = 0;
        boolean hasBlockingIssues = false;

        Map<String, Map<String, Object>> activeProductMap = new LinkedHashMap<>();
        for (Map<String, Object> p : catalog.products()) {
            activeProductMap.put(String.valueOf(p.get("slug")), p);
        }

        for (CartLineRow row : rows) {
            boolean active = "active".equals(row.productStatus()) && "active".equals(row.variantStatus());
            int available = active ? Math.max(0, row.availableAtp()) : 0;
            long livePrice = row.livePriceCents() == null ? row.unitPriceCents() : row.livePriceCents();
            long addedPrice = row.addedPriceCents();
            boolean priceChanged = active && livePrice != addedPrice;

            String itemStatus;
            List<String> issues = new ArrayList<>();
            boolean canCheckout = true;

            if (!active) {
                itemStatus = "discontinued";
                canCheckout = false;
                issues.add("Sản phẩm hoặc phiên bản này hiện đã ngừng kinh doanh.");
            } else if (available <= 0) {
                itemStatus = "out_of_stock";
                canCheckout = false;
                issues.add("Phiên bản này hiện đã hết hàng.");
            } else if (row.quantity() > available) {
                itemStatus = "insufficient_stock";
                canCheckout = false;
                issues.add("Bạn chọn " + row.quantity() + " nhưng kho chỉ còn " + available + " sản phẩm khả dụng.");
            } else if (priceChanged) {
                itemStatus = "price_changed";
                issues.add(livePrice > addedPrice
                    ? "Giá sản phẩm đã tăng từ " + addedPrice + "đ lên " + livePrice + "đ."
                    : "Giá sản phẩm đã giảm từ " + addedPrice + "đ xuống " + livePrice + "đ.");
            } else {
                itemStatus = "valid";
            }

            if (!canCheckout) {
                hasBlockingIssues = true;
                issueItemCount++;
            } else {
                if (priceChanged) issueItemCount++;
                validItemCount++;
                validSubtotal += livePrice * row.quantity();
            }
            totalItemCount += row.quantity();

            Map<String, Object> productObj = row.slug() != null ? activeProductMap.get(row.slug()) : null;
            if (productObj == null) {
                String url = row.publicUrl() == null ? "/product-atlas.png" : row.publicUrl();
                boolean sprite = "/product-atlas.png".equals(url) || "/catalog-atlas-v2.png".equals(url);
                productObj = Maps.of(
                    "id", row.productId(),
                    "slug", row.slug() == null ? "" : row.slug(),
                    "name", row.productName() == null ? "Sản phẩm không còn tồn tại" : row.productName(),
                    "subtitle", row.subtitle() == null ? "" : row.subtitle(),
                    "material", row.material() == null ? "" : row.material(),
                    "status", row.productStatus(),
                    "atlasPosition", "center",
                    "atlasImage", url,
                    "atlasSize", sprite ? "300% 200%" : "cover",
                    "isAtlasSprite", sprite,
                    "imageAlt", row.altText() == null ? (row.productName() == null ? "Sản phẩm" : row.productName()) : row.altText()
                );
            }
            Map<String, Object> variantObj = Maps.of(
                "id", row.variantId(),
                "sku", row.sku() == null ? "" : row.sku(),
                "size", row.size() == null ? "" : row.size(),
                "color", row.color() == null ? "" : row.color(),
                "colorHex", row.colorHex() == null ? "#cccccc" : row.colorHex(),
                "priceCents", livePrice,
                "compareAtPriceCents", row.compareAtPriceCents(),
                "status", row.variantStatus(),
                "available", available
            );

            Map<String, Object> itemMap = new LinkedHashMap<>();
            itemMap.put("id", row.id());
            itemMap.put("variantId", row.variantId());
            itemMap.put("quantity", row.quantity());
            itemMap.put("unitPriceCents", livePrice);
            itemMap.put("addedUnitPriceCents", addedPrice);
            itemMap.put("priceChanged", priceChanged);
            itemMap.put("priceDeltaCents", livePrice - addedPrice);
            itemMap.put("lineTotalCents", livePrice * row.quantity());
            itemMap.put("availableQuantity", available);
            itemMap.put("itemStatus", itemStatus);
            itemMap.put("canCheckout", canCheckout);
            itemMap.put("issues", issues);
            itemMap.put("product", productObj);
            itemMap.put("variant", variantObj);
            items.add(itemMap);
        }

        StoreSettingsService.StoreSettings store = currentStoreSettings();
        VoucherPolicy.Evaluation voucher = cart.couponCode() == null ? null : evaluate(cart.couponCode(), validSubtotal);
        VoucherPolicy.Totals totals = VoucherPolicy.totals(
            validSubtotal,
            voucher,
            store.freeShippingThresholdCents(),
            store.standardShippingFeeCents()
        );

        return Maps.of(
            "id", cart.id(),
            "items", items,
            "itemCount", totalItemCount,
            "validItemCount", validItemCount,
            "issueItemCount", issueItemCount,
            "hasBlockingIssues", hasBlockingIssues,
            "canCheckout", validItemCount > 0 && !hasBlockingIssues,
            "freeShippingThresholdCents", store.freeShippingThresholdCents(),
            "subtotalCents", totals.subtotalCents(),
            "discountCents", totals.discountCents(),
            "shippingCents", totals.shippingCents(),
            "grandTotalCents", totals.grandTotalCents(),
            "voucher", voucher == null ? null : voucherMap(voucher)
        );
    }

    @Transactional
    public CartMutation add(String tokenValue, String variantId, int quantity) {
        return add(tokenValue, null, variantId, quantity);
    }

    @Transactional
    public CartMutation add(String tokenValue, AuthPrincipal principal, String variantId, int quantity) {
        CatalogService.VariantRow variant = catalog.variant(variantId);
        if (variant.available() < quantity) {
            throw new ApiException(HttpStatus.CONFLICT, "INSUFFICIENT_STOCK", "Sản phẩm hiện chỉ còn " + variant.available() + " sản phẩm khả dụng.");
        }
        String token = tokenValue == null || tokenValue.isBlank() ? UUID.randomUUID().toString() : tokenValue;
        CartRow cart = resolveOrCreateCart(principal, token);
        boolean created = principal == null && (tokenValue == null || tokenValue.isBlank() || !token.equals(tokenValue) || cart.newlyCreated());

        Integer current = jdbc.sql("select quantity from cart_items where cart_id=:cartId and variant_id=:variantId")
            .params(Map.of("cartId", cart.id(), "variantId", variantId)).query(Integer.class).optional().orElse(0);
        int desired = Math.min(10, current + quantity);
        if (variant.available() < desired) {
            throw new ApiException(HttpStatus.CONFLICT, "INSUFFICIENT_STOCK",
                "Tổng số lượng trong giỏ (" + desired + ") vượt quá tồn kho khả dụng (" + variant.available() + ").");
        }
        jdbc.sql("""
            insert into cart_items(id,cart_id,variant_id,quantity,unit_price_cents,added_unit_price_cents)
            values(:id,:cartId,:variantId,:quantity,:price,:price)
            on conflict(cart_id,variant_id) do update
            set quantity=excluded.quantity,
                unit_price_cents=excluded.unit_price_cents,
                added_unit_price_cents=coalesce(cart_items.added_unit_price_cents, excluded.unit_price_cents),
                updated_at=now()
            """).params(Map.of("id", UUID.randomUUID().toString(), "cartId", cart.id(), "variantId", variantId, "quantity", desired, "price", variant.priceCents())).update();

        return new CartMutation(principal == null ? token : "", created, cart(principal == null ? token : null, principal));
    }

    @Transactional
    public Map<String, Object> mergeGuestCart(AuthPrincipal principal, String guestToken) {
        if (principal == null) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "AUTH_REQUIRED", "Vui lòng đăng nhập để hợp nhất giỏ hàng.");
        }
        mergeGuestIntoUser(principal.id(), guestToken);
        return cart(null, principal);
    }

    @Transactional
    public Map<String, Object> update(String token, String itemId, int quantity) {
        return update(token, null, itemId, quantity);
    }

    @Transactional
    public Map<String, Object> update(String token, AuthPrincipal principal, String itemId, int quantity) {
        CartLineOwnership item = ownedItem(token, principal, itemId);
        CatalogService.VariantRow variant = catalog.variant(item.variantId());
        if (variant.available() < quantity) {
            throw new ApiException(HttpStatus.CONFLICT, "INSUFFICIENT_STOCK", "Kho chỉ còn " + variant.available() + " sản phẩm khả dụng.");
        }
        jdbc.sql("""
            update cart_items
            set quantity=:quantity,unit_price_cents=:price,added_unit_price_cents=:price,updated_at=now()
            where id=:id
            """).params(Map.of("quantity", quantity, "price", variant.priceCents(), "id", itemId)).update();
        return cart(token, principal);
    }

    @Transactional
    public Map<String, Object> remove(String token, String itemId) {
        return remove(token, null, itemId);
    }

    @Transactional
    public Map<String, Object> remove(String token, AuthPrincipal principal, String itemId) {
        ownedItem(token, principal, itemId);
        jdbc.sql("delete from cart_items where id=:id").param("id", itemId).update();
        return cart(token, principal);
    }

    @Transactional
    public Map<String, Object> acceptPrice(String token, AuthPrincipal principal, String itemId) {
        CartLineOwnership item = ownedItem(token, principal, itemId);
        CatalogService.VariantRow variant = catalog.variant(item.variantId());
        jdbc.sql("update cart_items set unit_price_cents=:price,added_unit_price_cents=:price,updated_at=now() where id=:id")
            .params(Map.of("price", variant.priceCents(), "id", itemId)).update();
        return cart(token, principal);
    }

    @Transactional
    public Map<String, Object> cleanup(String token, AuthPrincipal principal) {
        CartRow cart = resolveCart(principal, token, false);
        if (cart == null) return empty();
        List<CartLineRow> rows = jdbc.sql("""
            select ci.id,ci.variant_id,ci.quantity,ci.unit_price_cents,
              coalesce(ci.added_unit_price_cents, ci.unit_price_cents) added_price_cents,
              pv.sku,pv.size,pv.color,pv.color_hex,pv.price_cents live_price_cents,
              pv.compare_at_price_cents,pv.status variant_status,
              p.id product_id,p.slug,p.name product_name,p.subtitle,p.material,p.status product_status,
              null::text public_url,null::text alt_text,
              coalesce((
                select sum(greatest(ii.on_hand-ii.reserved-ii.safety_stock,0))
                from inventory_items ii
                join warehouses w on w.id=ii.warehouse_id and w.status='active'
                where ii.variant_id=pv.id
              ), 0) available_atp
            from cart_items ci
            left join product_variants pv on pv.id=ci.variant_id
            left join products p on p.id=pv.product_id
            where ci.cart_id=:cartId
            """).param("cartId", cart.id()).query(this::cartLineRow).list();

        for (CartLineRow row : rows) {
            boolean active = "active".equals(row.productStatus()) && "active".equals(row.variantStatus());
            if (!active || row.availableAtp() <= 0) {
                jdbc.sql("delete from cart_items where id=:id").param("id", row.id()).update();
            } else {
                int clampedQty = Math.min(row.quantity(), Math.min(10, row.availableAtp()));
                long livePrice = row.livePriceCents() == null ? row.unitPriceCents() : row.livePriceCents();
                jdbc.sql("""
                    update cart_items
                    set quantity=:qty,unit_price_cents=:price,added_unit_price_cents=:price,updated_at=now()
                    where id=:id
                    """).params(Map.of("qty", clampedQty, "price", livePrice, "id", row.id())).update();
            }
        }
        return cart(token, principal);
    }

    @Transactional
    public Map<String, Object> applyVoucher(String token, String codeValue) {
        return applyVoucher(token, null, codeValue);
    }

    @Transactional
    public Map<String, Object> applyVoucher(String token, AuthPrincipal principal, String codeValue) {
        CartRow cart = requireCart(token, principal);
        long subtotal = subtotal(cart.id());
        VoucherPolicy.Evaluation evaluation = evaluate(codeValue, subtotal);
        if (!evaluation.valid()) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "VOUCHER_INVALID", evaluation.message());
        }
        if (principal != null) {
            validateCustomerUsage(evaluation.couponId(), principal.id(), principal.email());
        }
        jdbc.sql("update carts set coupon_code=:code,updated_at=now() where id=:id")
            .params(Map.of("code", evaluation.code(), "id", cart.id())).update();
        return cart(token, principal);
    }

    @Transactional
    public Map<String, Object> removeVoucher(String token) {
        return removeVoucher(token, null);
    }

    @Transactional
    public Map<String, Object> removeVoucher(String token, AuthPrincipal principal) {
        CartRow cart = requireCart(token, principal);
        jdbc.sql("update carts set coupon_code=null,updated_at=now() where id=:id").param("id", cart.id()).update();
        return cart(token, principal);
    }

    public VoucherPolicy.Evaluation evaluate(String codeValue, long subtotal) {
        String code = codeValue.trim().toUpperCase(Locale.ROOT);
        VoucherRow row = jdbc.sql("""
            select p.id promotion_id,c.id coupon_id,c.code,p.name,p.type,p.value,p.min_subtotal_cents,
                   p.max_discount_cents,p.usage_limit promotion_limit,p.usage_count promotion_count,
                   c.usage_limit coupon_limit,c.usage_count coupon_count
            from coupons c join promotions p on p.id=c.promotion_id
            where upper(c.code)=:code and c.status='active' and p.status='active'
              and now() between p.starts_at and p.ends_at
            """).param("code", code).query(this::voucherRow).optional().orElse(null);
        if (row == null) return new VoucherPolicy.Evaluation(false, null, null, code, null, "Mã ưu đãi không hợp lệ, đã tạm dừng hoặc hết hạn.", 0, false);
        if (subtotal < row.minSubtotal()) return new VoucherPolicy.Evaluation(false, row.promotionId(), row.couponId(), code, row.name(), "Đơn hàng chưa đạt giá trị tối thiểu (" + row.minSubtotal() + "đ).", 0, false);
        if ((row.promotionLimit() != null && row.promotionCount() >= row.promotionLimit()) || (row.couponLimit() != null && row.couponCount() >= row.couponLimit())) {
            return new VoucherPolicy.Evaluation(false, row.promotionId(), row.couponId(), code, row.name(), "Mã ưu đãi đã hết lượt sử dụng.", 0, false);
        }
        long savings = VoucherPolicy.discount(row.type(), row.value(), row.maxDiscount(), subtotal);
        boolean freeShipping = "free_shipping".equals(row.type());
        String message = freeShipping ? "Đã miễn phí giao hàng cho đơn này." : "Bạn tiết kiệm " + savings + "đ.";
        return new VoucherPolicy.Evaluation(true, row.promotionId(), row.couponId(), code, row.name(), message, savings, freeShipping);
    }

    public void lockVoucher(String codeValue) {
        String code = codeValue.trim().toUpperCase(Locale.ROOT);
        jdbc.sql("""
            select c.id from coupons c join promotions p on p.id=c.promotion_id
            where upper(c.code)=:code for update of c,p
            """).param("code", code).query(String.class).optional();
    }

    public void validateCustomerUsage(String couponId, String userId, String email) {
        Map<String, Object> usage = jdbc.sql("""
            select c.usage_limit_per_customer,
              count(op.id) filter (
                where op.status in ('reserved','committed')
                  and o.status <> 'cancelled'
                  and ((:userId <> '' and o.user_id=:userId) or lower(o.email)=:email)
              ) customer_usage
            from coupons c
            left join order_promotions op on op.coupon_id=c.id
            left join customer_orders o on o.id=op.order_id
            where c.id=:couponId
            group by c.id,c.usage_limit_per_customer
            """).params(Map.of(
                "couponId", couponId,
                "userId", userId == null ? "" : userId,
                "email", email.trim().toLowerCase(Locale.ROOT)
            )).query((rs, rowNumber) -> Maps.of(
                "limit", rs.getInt("usage_limit_per_customer"),
                "used", rs.getLong("customer_usage")
            )).optional().orElseThrow(() -> new ApiException(
                HttpStatus.UNPROCESSABLE_ENTITY,
                "VOUCHER_INVALID",
                "Mã ưu đãi không tồn tại."
            ));

        if ((long) usage.get("used") >= (int) usage.get("limit")) {
            throw new ApiException(
                HttpStatus.UNPROCESSABLE_ENTITY,
                "VOUCHER_CUSTOMER_LIMIT",
                "Bạn đã sử dụng hết số lượt (" + usage.get("limit") + ") cho mã ưu đãi này."
            );
        }
    }

    public String cartId(String token) {
        return cartId(token, null);
    }

    public String cartId(String token, AuthPrincipal principal) {
        if (principal != null) {
            String userCartId = jdbc.sql("select id from carts where user_id=:userId").param("userId", principal.id())
                .query(String.class).optional().orElse(null);
            if (userCartId != null) return userCartId;
        }
        return token == null || token.isBlank() ? null : jdbc.sql("""
            select id from carts where guest_token=:token and (expires_at is null or expires_at>now())
            """).param("token", token).query(String.class).optional().orElse(null);
    }

    private CartRow resolveCart(AuthPrincipal principal, String token, boolean autoMerge) {
        if (principal != null) {
            if (autoMerge && token != null && !token.isBlank()) {
                mergeGuestIntoUser(principal.id(), token);
            }
            return jdbc.sql("select id,coupon_code from carts where user_id=:userId")
                .param("userId", principal.id())
                .query((rs, rowNum) -> new CartRow(rs.getString("id"), rs.getString("coupon_code"), false))
                .optional().orElse(null);
        }
        if (token == null || token.isBlank()) return null;
        return jdbc.sql("""
            select id,coupon_code from carts
            where guest_token=:token and (expires_at is null or expires_at>now())
            """).param("token", token)
            .query((rs, rowNum) -> new CartRow(rs.getString("id"), rs.getString("coupon_code"), false))
            .optional().orElse(null);
    }

    private CartRow resolveOrCreateCart(AuthPrincipal principal, String token) {
        if (principal != null) {
            CartRow existing = resolveCart(principal, token, true);
            if (existing != null) return existing;
            String id = UUID.randomUUID().toString();
            jdbc.sql("insert into carts(id,user_id,expires_at) values(:id,:userId,now()+interval '90 days') on conflict do nothing")
                .params(Map.of("id", id, "userId", principal.id())).update();
            return resolveCart(principal, null, false);
        }
        CartRow existing = resolveCart(null, token, false);
        if (existing != null) return existing;
        String id = UUID.randomUUID().toString();
        jdbc.sql("insert into carts(id,guest_token,expires_at) values(:id,:token,now()+interval '30 days')")
            .params(Map.of("id", id, "token", token)).update();
        return new CartRow(id, null, true);
    }

    private void mergeGuestIntoUser(String userId, String guestToken) {
        if (guestToken == null || guestToken.isBlank()) return;
        CartRow guestCart = jdbc.sql("""
            select id,coupon_code from carts
            where guest_token=:token and user_id is null and (expires_at is null or expires_at>now())
            for update
            """).param("token", guestToken)
            .query((rs, rowNum) -> new CartRow(rs.getString("id"), rs.getString("coupon_code"), false))
            .optional().orElse(null);
        if (guestCart == null) return;

        CartRow userCart = jdbc.sql("select id,coupon_code from carts where user_id=:userId for update")
            .param("userId", userId)
            .query((rs, rowNum) -> new CartRow(rs.getString("id"), rs.getString("coupon_code"), false))
            .optional().orElse(null);

        if (userCart == null) {
            jdbc.sql("""
                update carts
                set user_id=:userId,guest_token=null,expires_at=now()+interval '90 days',updated_at=now()
                where id=:guestId
                """).params(Map.of("userId", userId, "guestId", guestCart.id())).update();
            return;
        }

        List<MergeLine> guestLines = jdbc.sql("""
            select ci.variant_id,ci.quantity,ci.unit_price_cents,coalesce(ci.added_unit_price_cents,ci.unit_price_cents) added_price
            from cart_items ci where ci.cart_id=:guestId
            """).param("guestId", guestCart.id()).query((rs, rowNum) -> new MergeLine(
                rs.getString("variant_id"), rs.getInt("quantity"), rs.getLong("unit_price_cents"), rs.getLong("added_price")
            )).list();

        for (MergeLine line : guestLines) {
            Integer existingQty = jdbc.sql("select quantity from cart_items where cart_id=:cid and variant_id=:vid")
                .params(Map.of("cid", userCart.id(), "vid", line.variantId())).query(Integer.class).optional().orElse(0);
            int maxAvail = jdbc.sql("""
                select coalesce(sum(greatest(ii.on_hand-ii.reserved-ii.safety_stock,0)),0)
                from inventory_items ii join warehouses w on w.id=ii.warehouse_id and w.status='active'
                where ii.variant_id=:vid
                """).param("vid", line.variantId()).query(Integer.class).single();
            int combined = Math.min(10, existingQty + line.quantity());
            if (maxAvail > 0) combined = Math.min(combined, maxAvail);
            if (combined < 1) combined = Math.min(10, line.quantity());
            jdbc.sql("""
                insert into cart_items(id,cart_id,variant_id,quantity,unit_price_cents,added_unit_price_cents)
                values(:id,:cid,:vid,:qty,:price,:addedPrice)
                on conflict(cart_id,variant_id) do update
                set quantity=:qty,updated_at=now()
                """).params(Map.of(
                    "id", UUID.randomUUID().toString(),
                    "cid", userCart.id(),
                    "vid", line.variantId(),
                    "qty", combined,
                    "price", line.unitPrice(),
                    "addedPrice", line.addedPrice()
                )).update();
        }
        if ((userCart.couponCode() == null || userCart.couponCode().isBlank())
            && guestCart.couponCode() != null && !guestCart.couponCode().isBlank()) {
            jdbc.sql("update carts set coupon_code=:code,updated_at=now() where id=:id")
                .params(Map.of("code", guestCart.couponCode(), "id", userCart.id())).update();
        }
        jdbc.sql("delete from carts where id=:guestId").param("guestId", guestCart.id()).update();
    }

    private StoreSettingsService.StoreSettings currentStoreSettings() {
        StoreSettingsService svc = settingsProvider == null ? null : settingsProvider.getIfAvailable();
        return svc != null ? svc.current() : StoreSettingsService.StoreSettings.defaults();
    }

    private long subtotal(String cartId) {
        return jdbc.sql("""
            select coalesce(sum(ci.quantity*pv.price_cents),0)
            from cart_items ci
            join product_variants pv on pv.id=ci.variant_id
            join products p on p.id=pv.product_id
            where ci.cart_id=:id and pv.status='active' and p.status='active'
            """).param("id", cartId).query(Long.class).single();
    }

    private CartRow requireCart(String token, AuthPrincipal principal) {
        CartRow cart = resolveCart(principal, token, false);
        if (cart == null) throw new ApiException(HttpStatus.NOT_FOUND, "CART_NOT_FOUND", "Không tìm thấy giỏ hàng.");
        return cart;
    }

    private CartLineOwnership ownedItem(String token, AuthPrincipal principal, String itemId) {
        if (principal != null) {
            CartLineOwnership owned = jdbc.sql("""
                select ci.id,ci.variant_id from cart_items ci join carts c on c.id=ci.cart_id
                where ci.id=:itemId and c.user_id=:userId
                """).params(Map.of("itemId", itemId, "userId", principal.id()))
                .query((rs, rowNum) -> new CartLineOwnership(rs.getString("id"), rs.getString("variant_id")))
                .optional().orElse(null);
            if (owned != null) return owned;
        }
        return jdbc.sql("""
            select ci.id,ci.variant_id from cart_items ci join carts c on c.id=ci.cart_id
            where ci.id=:itemId and c.guest_token=:token
            """).params(Map.of("itemId", itemId, "token", token == null ? "" : token))
            .query((rs, rowNum) -> new CartLineOwnership(rs.getString("id"), rs.getString("variant_id")))
            .optional()
            .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "CART_ITEM_NOT_FOUND", "Không tìm thấy sản phẩm trong giỏ."));
    }

    private CartLineRow cartLineRow(ResultSet rs, int rowNum) throws SQLException {
        return new CartLineRow(
            rs.getString("id"),
            rs.getString("variant_id"),
            rs.getInt("quantity"),
            rs.getLong("unit_price_cents"),
            rs.getLong("added_price_cents"),
            rs.getString("sku"),
            rs.getString("size"),
            rs.getString("color"),
            rs.getString("color_hex"),
            (Long) rs.getObject("live_price_cents"),
            (Long) rs.getObject("compare_at_price_cents"),
            rs.getString("variant_status"),
            rs.getString("product_id"),
            rs.getString("slug"),
            rs.getString("product_name"),
            rs.getString("subtitle"),
            rs.getString("material"),
            rs.getString("product_status"),
            rs.getString("public_url"),
            rs.getString("alt_text"),
            rs.getInt("available_atp")
        );
    }

    private VoucherRow voucherRow(ResultSet rs, int rowNum) throws SQLException {
        return new VoucherRow(rs.getString("promotion_id"), rs.getString("coupon_id"), rs.getString("code"), rs.getString("name"), rs.getString("type"),
            rs.getLong("value"), rs.getLong("min_subtotal_cents"), (Long) rs.getObject("max_discount_cents"),
            (Integer) rs.getObject("promotion_limit"), rs.getInt("promotion_count"), (Integer) rs.getObject("coupon_limit"), rs.getInt("coupon_count"));
    }

    private Map<String, Object> voucherMap(VoucherPolicy.Evaluation value) {
        return Maps.of("valid", value.valid(), "code", value.code(), "name", value.name(), "message", value.message(), "savingsCents", value.savingsCents(), "freeShipping", value.freeShipping());
    }

    private Map<String, Object> empty() {
        StoreSettingsService.StoreSettings store = currentStoreSettings();
        return Maps.of(
            "id", null, "items", List.of(), "itemCount", 0, "validItemCount", 0, "issueItemCount", 0,
            "hasBlockingIssues", false, "canCheckout", false,
            "freeShippingThresholdCents", store.freeShippingThresholdCents(),
            "subtotalCents", 0L, "discountCents", 0L, "shippingCents", 0L, "grandTotalCents", 0L, "voucher", null
        );
    }

    public record CartMutation(String token, boolean newToken, Map<String, Object> data) {}
    private record CartRow(String id, String couponCode, boolean newlyCreated) {}
    private record CartLineOwnership(String id, String variantId) {}
    private record MergeLine(String variantId, int quantity, long unitPrice, long addedPrice) {}
    private record CartLineRow(
        String id, String variantId, int quantity, long unitPriceCents, long addedPriceCents,
        String sku, String size, String color, String colorHex, Long livePriceCents,
        Long compareAtPriceCents, String variantStatus, String productId, String slug,
        String productName, String subtitle, String material, String productStatus,
        String publicUrl, String altText, int availableAtp
    ) {}
    private record VoucherRow(String promotionId,String couponId,String code,String name,String type,long value,long minSubtotal,Long maxDiscount,Integer promotionLimit,int promotionCount,Integer couponLimit,int couponCount) {}
}
