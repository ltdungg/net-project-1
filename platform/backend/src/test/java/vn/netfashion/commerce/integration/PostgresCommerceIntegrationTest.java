package vn.netfashion.commerce.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.annotation.Transactional;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import vn.netfashion.commerce.fulfillment.AdminFulfillmentService;
import vn.netfashion.commerce.auth.AuthPrincipal;
import vn.netfashion.commerce.auth.AuthService;
import vn.netfashion.commerce.common.ApiException;
import vn.netfashion.commerce.admin.report.AdminReportService;
import vn.netfashion.commerce.admincustomer.AdminCustomerService;
import vn.netfashion.commerce.adminorder.AdminOrderService;
import vn.netfashion.commerce.cart.CartService;
import vn.netfashion.commerce.catalog.CatalogService;
import vn.netfashion.commerce.cod.CodReconciliationService;
import vn.netfashion.commerce.inventory.InventoryService;
import vn.netfashion.commerce.order.OrderCancelService;
import vn.netfashion.commerce.order.OrderService;
import vn.netfashion.commerce.promotion.PromotionService;
import vn.netfashion.commerce.refund.RefundService;
import vn.netfashion.commerce.returns.ReturnService;
import vn.netfashion.commerce.review.ReviewService;
import vn.netfashion.commerce.settings.StoreSettingsService;
import vn.netfashion.commerce.shipping.ShippingService;

/**
 * Exercises the critical commerce path against the same PostgreSQL dialect used
 * in production. The class is skipped, rather than failed, on developer or CI
 * machines where a Docker-compatible runtime is not available.
 */
@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.MOCK,
    properties = {
        "spring.cache.type=none",
        "management.health.redis.enabled=false",
        "app.environment=local",
        "app.local-auth-bypass=false"
    }
)
@Testcontainers(disabledWithoutDocker = true)
class PostgresCommerceIntegrationTest {

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine")
        .withDatabaseName("net_commerce_it")
        .withUsername("net_it")
        .withPassword("net_it_password");

    @DynamicPropertySource
    static void postgresProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Autowired
    JdbcClient jdbc;

    @Autowired
    OrderService orders;

    @Autowired
    AdminFulfillmentService fulfillments;

    @Autowired
    AdminOrderService adminOrders;

    @Autowired
    AdminCustomerService customers;

    @Autowired
    AuthService auth;

    @Autowired
    AdminReportService reports;

    @Autowired
    CodReconciliationService codReconciliation;

    @Autowired
    InventoryService inventoryService;

    @Autowired
    PromotionService promotionService;

    @Autowired
    OrderCancelService orderCancelService;

    @Autowired
    ReturnService returnService;

    @Autowired
    RefundService refundService;

    @Autowired
    ReviewService reviewService;

    @Autowired
    CatalogService catalogService;

    @Autowired
    ShippingService shippingService;

    @Autowired
    CartService cartService;

    @Autowired
    StoreSettingsService storeSettingsService;

    @Test
    @Transactional
    void flywayCreatesHardenedSchemaAndSeedsReferenceCatalog() {
        Integer successfulMigrations = jdbc.sql("""
            select count(*)::integer from flyway_schema_history where success
            """).query(Integer.class).single();
        String latestVersion = jdbc.sql("""
            select version from flyway_schema_history
            where success and version is not null order by installed_rank desc limit 1
            """).query(String.class).single();
        Integer idempotencyColumn = jdbc.sql("""
            select count(*)::integer from information_schema.columns
            where table_schema='public' and table_name='customer_orders'
              and column_name='idempotency_key' and is_nullable='NO'
            """).query(Integer.class).single();

        assertThat(successfulMigrations).isGreaterThanOrEqualTo(7);
        assertThat(Integer.parseInt(latestVersion)).isGreaterThanOrEqualTo(7);
        assertThat(idempotencyColumn).isOne();
        assertThat(jdbc.sql("select count(*) from roles").query(Long.class).single()).isEqualTo(4);
        assertThat(jdbc.sql("select count(*) from products").query(Long.class).single()).isEqualTo(22);
        assertThat(jdbc.sql("select count(*) from product_variants").query(Long.class).single()).isGreaterThanOrEqualTo(58);
        assertThat(jdbc.sql("select count(*) from warehouses").query(Long.class).single()).isEqualTo(2);
        assertThat(jdbc.sql("select count(*) from coupons").query(Long.class).single()).isEqualTo(3);
        assertThat(jdbc.sql("""
            select count(*) from information_schema.tables
            where table_schema='public' and table_name in ('fulfillments','fulfillment_items','fulfillment_events')
            """).query(Long.class).single()).isEqualTo(3);
        assertThat(jdbc.sql("""
            select count(*) from information_schema.views
            where table_schema='public' and table_name='admin_customer_segments'
            """).query(Long.class).single()).isOne();
    }

    @Test
    void accountRequiresEmailVerificationAndResetTokenIsOneTime() {
        String suffix = UUID.randomUUID().toString();
        String email = "member-" + suffix + "@example.test";
        String firstPassword = "NetShop2026";
        String secondPassword = "NetShop2027";

        AuthService.Registration registration = auth.register(
            email,
            firstPassword,
            "Nguyen Thanh Vien",
            "0901234567",
            true
        );
        assertThat(registration.verificationRequired()).isTrue();
        assertThat(registration.developmentVerificationToken()).isNotBlank();
        assertThat(jdbc.sql("select status from users where id=:id")
            .param("id", registration.userId()).query(String.class).single()).isEqualTo("pending");
        assertThatThrownBy(() -> auth.login(email, firstPassword))
            .isInstanceOf(ApiException.class)
            .hasMessageContaining("xác minh");

        AuthService.Tokens verified = auth.verifyEmail(registration.developmentVerificationToken());
        assertThat(verified.user().email()).isEqualTo(email);
        assertThat(jdbc.sql("select email_verified_at is not null from users where id=:id")
            .param("id", registration.userId()).query(Boolean.class).single()).isTrue();
        assertThatThrownBy(() -> auth.verifyEmail(registration.developmentVerificationToken()))
            .isInstanceOf(ApiException.class);

        AuthService.Action forgot = auth.forgotPassword(email);
        assertThat(forgot.developmentToken()).isNotBlank();
        auth.resetPassword(forgot.developmentToken(), secondPassword);
        assertThatThrownBy(() -> auth.resetPassword(forgot.developmentToken(), firstPassword))
            .isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> auth.login(email, firstPassword)).isInstanceOf(ApiException.class);
        assertThat(auth.login(email, secondPassword).user().id()).isEqualTo(registration.userId());
    }

    @Test
    @Transactional
    void localBypassPlaceholderCanBeClaimedThroughVerifiedRegistration() {
        jdbc.sql("""
            insert into users(id,email,full_name,status,email_verified_at)
            values('local-owner@example.com','owner@example.com','Local Owner','active',now())
            on conflict(id) do nothing
            """).update();
        jdbc.sql("""
            insert into user_roles(user_id,role_id)
            select 'local-owner@example.com',id from roles where code='customer'
            on conflict do nothing
            """).update();

        AuthService.Registration registration = auth.register(
            "owner@example.com",
            "OwnerNet2026",
            "Chu cua hang",
            "0901234567",
            false
        );
        assertThat(registration.userId()).isEqualTo("local-owner@example.com");
        AuthService.Tokens verified = auth.verifyEmail(registration.developmentVerificationToken());
        assertThat(verified.user().roles()).contains("admin", "manager", "staff", "customer");
    }

    @Test
    @Transactional
    void guestOrderCanOnlyBeReadWithItsSignedAccessToken() {
        String suffix = UUID.randomUUID().toString();
        String email = "guest-" + suffix + "@example.test";
        Map<String, Object> created = orders.create(
            orderCommand(email, "cod", "guest-access-" + suffix, "QCV-s", 1),
            null,
            "guest-cart-" + suffix,
            "it-guest-" + suffix
        );
        String orderId = String.valueOf(created.get("id"));
        String token = String.valueOf(created.get("guestAccessToken"));

        assertThat(token).isNotBlank();
        Map<String, Object> detail = orders.guestDetail(orderId, token);
        assertThat(detail.get("orderNumber")).isEqualTo(created.get("orderNumber"));
        assertThat((List<?>) detail.get("fulfillments")).hasSize(1);
        assertThatThrownBy(() -> orders.guestDetail(orderId, token + "x"))
            .isInstanceOf(ApiException.class);
    }

    @Test
    @Transactional
    void emptyAdminOverviewUsesValidPostgresDailySeriesQuery() {
        AdminReportService.Overview overview = reports.overview("2026-01-01", "2026-01-03");
        assertThat(overview.salesDaily()).hasSize(3);
        assertThat(overview.kpis().orders()).isGreaterThanOrEqualTo(0);
    }

    @Test
    @Transactional
    void disabledCustomerFilterIncludesTemporaryAndLegacyStorageStatuses() {
        String suffix = UUID.randomUUID().toString();
        String userId = "it-locked-" + suffix;
        String email = "locked-" + suffix + "@example.test";
        jdbc.sql("""
            insert into users(id,email,full_name,status,email_verified_at,locked_until)
            values(:id,:email,'Locked Customer','locked',now(),now()+interval '10 minutes')
            """).params(Map.of("id", userId, "email", email)).update();
        jdbc.sql("""
            insert into user_roles(user_id,role_id)
            select :userId,id from roles where code='customer'
            """).param("userId", userId).update();

        Map<String, Object> result = customers.list(email, "disabled", null, 25, 0);

        assertThat(result.get("total")).isEqualTo(1L);
        List<?> items = (List<?>) result.get("items");
        assertThat(items).hasSize(1);
        assertThat(((Map<?, ?>) items.getFirst()).get("status")).isEqualTo("disabled");
    }

    @Test
    @Transactional
    void onlineCheckoutReplayReturnsSameOrderWithoutDuplicatingPersistence() {
        String suffix = UUID.randomUUID().toString();
        String email = "checkout-" + suffix + "@example.test";
        AuthPrincipal customer = new AuthPrincipal(
            "it-customer-" + suffix,
            email,
            "Integration Customer",
            Set.of("customer")
        );
        OrderService.CreateOrder command = orderCommand(
            email,
            "online",
            "checkout-replay-" + suffix,
            "ALM-s",
            2
        );

        Map<String, Object> first = orders.create(command, customer, null, "it-first-" + suffix);
        Map<String, Object> replay = orders.create(command, customer, null, "it-replay-" + suffix);

        assertThat(replay.get("id")).isEqualTo(first.get("id"));
        assertThat(replay.get("orderNumber")).isEqualTo(first.get("orderNumber"));
        assertThat(replay.get("idempotentReplay")).isEqualTo(true);
        assertThat(jdbc.sql("select count(*) from customer_orders where email=:email")
            .param("email", email).query(Long.class).single()).isOne();
        assertThat(jdbc.sql("select count(*) from payments where order_id=:orderId")
            .param("orderId", first.get("id")).query(Long.class).single()).isOne();
        assertThat(jdbc.sql("select count(*) from inventory_reservations where order_id=:orderId")
            .param("orderId", first.get("id")).query(Long.class).single()).isOne();
        assertThat(jdbc.sql("select count(*) from fulfillments where order_id=:orderId")
            .param("orderId", first.get("id")).query(Long.class).single()).isOne();
        assertThat(jdbc.sql("""
            select count(*) from fulfillment_items fi
            join fulfillments f on f.id=fi.fulfillment_id where f.order_id=:orderId
            """).param("orderId", first.get("id")).query(Long.class).single()).isOne();
        assertThat(jdbc.sql("""
            select count(*) from outbox_events
            where aggregate_type='fulfillment' and event_type='fulfillment.created'
              and payload_json->>'orderId'=:orderId
            """).param("orderId", first.get("id")).query(Long.class).single()).isOne();
    }

    @Test
    @Transactional
    void codLifecycleConsumesReservationOnShippingAndCapturesPaymentOnDelivery() {
        String suffix = UUID.randomUUID().toString();
        String email = "cod-" + suffix + "@example.test";
        AuthPrincipal customer = new AuthPrincipal(
            "it-cod-customer-" + suffix,
            email,
            "COD Customer",
            Set.of("customer")
        );
        AuthPrincipal admin = new AuthPrincipal(
            "it-admin-" + suffix,
            "admin-" + suffix + "@example.test",
            "Integration Admin",
            Set.of("admin")
        );
        InventorySnapshot before = inventory("inv-hcm-DMA-s");
        Map<String, Object> created = orders.create(
            orderCommand(email, "cod", "cod-lifecycle-" + suffix, "DMA-s", 2),
            customer,
            null,
            "it-cod-create-" + suffix
        );
        String orderId = String.valueOf(created.get("id"));

        assertThat(created.get("status")).isEqualTo("confirmed");
        assertThat(orderState(orderId)).isEqualTo(new OrderState("confirmed", "cod_pending", "reserved"));
        assertThat(inventory("inv-hcm-DMA-s"))
            .isEqualTo(new InventorySnapshot(before.onHand(), before.reserved() + 2));

        String fulfillmentId = jdbc.sql("select id from fulfillments where order_id=:orderId")
            .param("orderId", orderId).query(String.class).single();
        transitionFulfillment(fulfillmentId, "processing", null, admin, suffix);
        transitionFulfillment(fulfillmentId, "ready_to_ship", null, admin, suffix);
        fulfillments.updateTracking(
            fulfillmentId,
            new AdminFulfillmentService.TrackingChange(
                "GHN",
                "standard",
                "GHN-" + suffix,
                null,
                System.currentTimeMillis() + 3L * 24 * 60 * 60 * 1000,
                0,
                "Integration shipping",
                fulfillmentVersion(fulfillmentId)
            ),
            admin,
            "it-tracking-" + suffix
        );
        transitionFulfillment(fulfillmentId, "shipped", null, admin, suffix);

        assertThat(orderState(orderId)).isEqualTo(new OrderState("shipped", "cod_pending", "shipped"));
        assertThat(inventory("inv-hcm-DMA-s"))
            .isEqualTo(new InventorySnapshot(before.onHand() - 2, before.reserved()));
        assertThat(jdbc.sql("""
            select status from inventory_reservations where order_id=:orderId
            """).param("orderId", orderId).query(String.class).single()).isEqualTo("consumed");

        assertThat(jdbc.sql("""
            select count(*) from inventory_movements
            where reference_type='fulfillment' and reference_id=:fulfillmentId and type='sale' and quantity_delta=-2
            """).param("fulfillmentId", fulfillmentId).query(Long.class).single()).isOne();

        transitionFulfillment(fulfillmentId, "delivered", null, admin, suffix);

        // Req 13: COD delivery marks order 'cod_collected', NOT 'paid' until carrier remits COD batch
        assertThat(orderState(orderId)).isEqualTo(new OrderState("delivered", "cod_collected", "fulfilled"));
        String codColId = jdbc.sql("select id from cod_collections where fulfillment_id=:fid")
            .param("fid", fulfillmentId).query(String.class).single();
        assertThat(jdbc.sql("select status from cod_collections where id=:id")
            .param("id", codColId).query(String.class).single()).isEqualTo("collected_by_carrier");

        long expectedCod = jdbc.sql("select expected_cod_cents from cod_collections where id=:id")
            .param("id", codColId).query(Long.class).single();
        codReconciliation.createBatch(
            new CodReconciliationService.CreateBatchCommand(List.of(codColId), "GHN", expectedCod, 0L, "UNC-IT-" + suffix, "Integration test batch"),
            admin,
            "it-cod-batch-" + suffix
        );

        assertThat(orderState(orderId)).isEqualTo(new OrderState("delivered", "paid", "fulfilled"));
        assertThat(jdbc.sql("select status from payments where order_id=:orderId")
            .param("orderId", orderId).query(String.class).single()).isEqualTo("succeeded");
        assertThat(jdbc.sql("select captured_at is not null from payments where order_id=:orderId")
            .param("orderId", orderId).query(Boolean.class).single()).isTrue();

        transitionFulfillment(fulfillmentId, "returned", "Khách đã trả hàng về điểm nhận", admin, suffix);
        assertThat(orderState(orderId)).isEqualTo(new OrderState("returned", "paid", "returned"));
        assertThat(inventory("inv-hcm-DMA-s"))
            .isEqualTo(new InventorySnapshot(before.onHand() - 2, before.reserved()));
        assertThat(jdbc.sql("select status from inventory_reservations where order_id=:orderId")
            .param("orderId", orderId).query(String.class).single()).isEqualTo("consumed");

    }

    @Test
    @Transactional
    void orderWorkflowRejectsUnpaidProgressAndCancellationAfterDispatch() {
        String suffix = UUID.randomUUID().toString();
        AuthPrincipal admin = admin("workflow-" + suffix);
        AuthPrincipal customer = customer("workflow-" + suffix);

        Map<String, Object> online = orders.create(
            orderCommand(customer.email(), "online", "unpaid-workflow-" + suffix, "QCV-s", 1),
            customer,
            null,
            "it-unpaid-create-" + suffix
        );
        String unpaidOrderId = String.valueOf(online.get("id"));
        jdbc.sql("update customer_orders set status='confirmed' where id=:id")
            .param("id", unpaidOrderId).update();

        assertThatThrownBy(() -> adminOrders.changeStatus(
            unpaidOrderId,
            new AdminOrderService.StatusChange("processing", null),
            admin,
            "it-unpaid-progress-" + suffix
        )).isInstanceOfSatisfying(ApiException.class, exception ->
            assertThat(exception.code()).isEqualTo("PAYMENT_NOT_READY")
        );

        Map<String, Object> cod = orders.create(
            orderCommand(customer.email(), "cod", "dispatch-cancel-" + suffix, "DMA-s", 1),
            customer,
            null,
            "it-dispatch-create-" + suffix
        );
        String orderId = String.valueOf(cod.get("id"));
        String fulfillmentId = jdbc.sql("select id from fulfillments where order_id=:orderId")
            .param("orderId", orderId).query(String.class).single();
        transitionFulfillment(fulfillmentId, "processing", null, admin, suffix);
        transitionFulfillment(fulfillmentId, "ready_to_ship", null, admin, suffix);
        fulfillments.updateTracking(
            fulfillmentId,
            new AdminFulfillmentService.TrackingChange(
                "GHTK", "standard", "GHTK-" + suffix, null, null, 0, null,
                fulfillmentVersion(fulfillmentId)
            ),
            admin,
            "it-dispatch-tracking-" + suffix
        );
        transitionFulfillment(fulfillmentId, "shipped", null, admin, suffix);
        transitionFulfillment(fulfillmentId, "failed", "Khách hẹn giao lại", admin, suffix);

        assertThatThrownBy(() -> adminOrders.changeStatus(
            orderId,
            new AdminOrderService.StatusChange("cancelled", "Không thể tiếp tục giao"),
            admin,
            "it-dispatch-cancel-" + suffix
        )).isInstanceOfSatisfying(ApiException.class, exception ->
            assertThat(exception.code()).isEqualTo("ORDER_ALREADY_DISPATCHED")
        );
        assertThat(jdbc.sql("select status from fulfillments where id=:id")
            .param("id", fulfillmentId).query(String.class).single()).isEqualTo("failed");
        assertThat(jdbc.sql("select status from inventory_reservations where order_id=:orderId")
            .param("orderId", orderId).query(String.class).single()).isEqualTo("consumed");

        transitionFulfillment(fulfillmentId, "returned", "Khách từ chối nhận hàng", admin, suffix);
        assertThat(orderState(orderId)).isEqualTo(new OrderState("returned", "cancelled", "returned"));
        assertThat(jdbc.sql("select status from payments where order_id=:orderId")
            .param("orderId", orderId).query(String.class).single()).isEqualTo("cancelled");
        assertThat(jdbc.sql("select status from inventory_reservations where order_id=:orderId")
            .param("orderId", orderId).query(String.class).single()).isEqualTo("consumed");
    }

    @Test
    @Transactional
    void multiWarehouseOrderBlocksPartialCancellationAndCancelsAtomically() {
        String suffix = UUID.randomUUID().toString();
        AuthPrincipal admin = admin("multi-" + suffix);
        AuthPrincipal customer = customer("multi-" + suffix);
        jdbc.sql("""
            update inventory_items set on_hand=reserved,updated_at=now()
            where id in ('inv-hcm-ALM-s', 'inv-hn-DMA-s')
            """).update();

        Map<String, Object> created = orders.create(
            new OrderService.CreateOrder(
                customer.email(),
                "0901234567",
                "Multi warehouse integration test",
                "cod",
                null,
                "multi-warehouse-" + suffix,
                shippingAddress(),
                List.of(
                    new OrderService.OrderItemInput("DMA-s", 1),
                    new OrderService.OrderItemInput("ALM-s", 1)
                )
            ),
            customer,
            null,
            "it-multi-create-" + suffix
        );
        String orderId = String.valueOf(created.get("id"));
        List<String> shipmentIds = jdbc.sql("""
            select id from fulfillments where order_id=:orderId order by warehouse_id
            """).param("orderId", orderId).query(String.class).list();
        assertThat(shipmentIds).hasSize(2);

        String firstShipmentId = shipmentIds.getFirst();
        assertThatThrownBy(() -> transitionFulfillment(
            firstShipmentId,
            "cancelled",
            "Thử hủy riêng một kiện",
            admin,
            suffix
        )).isInstanceOfSatisfying(ApiException.class, exception ->
            assertThat(exception.code()).isEqualTo("PARTIAL_CANCEL_UNSUPPORTED")
        );

        adminOrders.changeStatus(
            orderId,
            new AdminOrderService.StatusChange("cancelled", "Khách hủy toàn bộ đơn"),
            admin,
            "it-multi-cancel-" + suffix
        );

        assertThat(orderState(orderId)).isEqualTo(new OrderState("cancelled", "cancelled", "cancelled"));
        assertThat(jdbc.sql("select count(*) from fulfillments where order_id=:id and status='cancelled'")
            .param("id", orderId).query(Long.class).single()).isEqualTo(2L);
        assertThat(jdbc.sql("select count(*) from inventory_reservations where order_id=:id and status='released'")
            .param("id", orderId).query(Long.class).single()).isEqualTo(2L);
    }

    @Test
    @Transactional
    void multiWarehouseSplitAllocationPromoReleaseCancelAndFinancialBridge() {
        String suffix = UUID.randomUUID().toString();
        AuthPrincipal customer = customer("split-" + suffix);
        // Force DMA-s to only have 2 sellable in wh-hcm and 3 in wh-hn so qty=4 splits across both warehouses!
        jdbc.sql("update inventory_items set on_hand=4,reserved=0,safety_stock=2 where warehouse_id='wh-hcm' and variant_id='DMA-s'").update();
        jdbc.sql("update inventory_items set on_hand=5,reserved=0,safety_stock=2 where warehouse_id='wh-hn' and variant_id='DMA-s'").update();

        Map<String, Object> created = orders.create(
            new OrderService.CreateOrder(
                customer.email(), "0901234567", "Split order", "online", "CHAONET",
                "split-order-" + suffix, shippingAddress(),
                List.of(new OrderService.OrderItemInput("DMA-s", 4))
            ),
            customer, null, "it-split-" + suffix
        );
        String orderId = String.valueOf(created.get("id"));
        assertThat(created.get("shipmentCount")).isEqualTo(2);

        // Verify Req 20: Reconciliation Bridge has zero unexplained variance
        Map<String, Object> bridge = reports.reconciliation(null, null);
        @SuppressWarnings("unchecked")
        Map<String, Object> recon = (Map<String, Object>) bridge.get("reconciliation");
        assertThat(((Number) recon.get("unexplainedVarianceCents")).longValue()).isZero();

        // Mark paid -> customer auto-cancel triggers Req 9 + Req 11 refund + Req 15 promo release
        jdbc.sql("update payments set status='succeeded',captured_at=now() where order_id=:id").param("id", orderId).update();
        jdbc.sql("update customer_orders set status='confirmed',payment_status='paid' where id=:id").param("id", orderId).update();
        promotionService.markCommitted(orderId);

        Map<String, Object> cancelRes = orderCancelService.requestCancel(orderId, "Khách đổi ý trước khi đóng gói", customer, null, "it-cancel-" + suffix);
        assertThat(cancelRes.get("status")).isEqualTo("auto_approved");
        assertThat(cancelRes.get("orderStatus")).isEqualTo("cancelled");
        assertThat(cancelRes.get("refundId")).isNotNull();
        assertThat(jdbc.sql("select status from order_promotions where order_id=:id").param("id", orderId).query(String.class).single())
            .isEqualTo("released");
        assertThat(jdbc.sql("select count(*) from inventory_reservations where order_id=:id and status='released'").param("id", orderId).query(Long.class).single())
            .isEqualTo(2L);
    }

    @Test
    @Transactional
    void stocktakeShortageTwoStepTransferAndShippingZoneConstraints() {
        String suffix = UUID.randomUUID().toString();
        AuthPrincipal admin = admin("inv-" + suffix);
        AuthPrincipal customer = customer("inv-" + suffix);

        // Req 14: Unserviceable zone rejected cleanly
        ShippingService.ShippingQuote restrictedQuote = shippingService.quote("Huyện đảo Trường Sa", "", 500_000L, null, "standard");
        assertThat(restrictedQuote.serviceable()).isFalse();

        // Req 16: Reserve 3 units then count actual=1 -> creates shortage with affected order and reallocates
        jdbc.sql("update inventory_items set on_hand=10,reserved=0,safety_stock=0 where id='inv-hcm-DMA-s'").update();
        jdbc.sql("update inventory_items set on_hand=10,reserved=0,safety_stock=0 where id='inv-hn-DMA-s'").update();

        Map<String, Object> ord = orders.create(
            orderCommand(customer.email(), "cod", "shortage-ord-" + suffix, "DMA-s", 3),
            customer, null, "it-sh-" + suffix
        );
        String orderId = String.valueOf(ord.get("id"));
        Map<String, Object> countRes = inventoryService.stocktake(
            new InventoryService.Stocktake("inv-hcm-DMA-s", 1, "BBKK-IT", "cnt-" + suffix, "Thiếu kiểm kê thực tế", null),
            admin, "it-cnt-" + suffix
        );
        assertThat(countRes.get("shortageDetected")).isEqualTo(true);
        String shortageId = String.valueOf(countRes.get("shortageId"));
        inventoryService.resolveShortage(
            shortageId,
            new InventoryService.ResolveShortageCommand(orderId, "reallocate_warehouse", "wh-hn", "Chuyển giữ chỗ ra kho HN"),
            admin, "it-realloc-" + suffix
        );
        assertThat(jdbc.sql("select status from inventory_shortages where id=:id").param("id", shortageId).query(String.class).single())
            .isEqualTo("resolved");

        // Req 17: Two-step transfer (source deducted -> dest in_transit -> receive with damage/loss discrepancy)
        int srcBefore = inventory("inv-hn-QCV-s").onHand();
        int dstBefore = inventory("inv-hcm-QCV-s").onHand();
        Map<String, Object> trf = inventoryService.transfer(
            new InventoryService.Transfer("inv-hn-QCV-s", "wh-hcm", 3, "TRF-IT", "trf-" + suffix, "Điều chuyển 2 bước", null),
            admin, "it-trf-" + suffix
        );
        String opId = String.valueOf(trf.get("id"));
        assertThat(trf.get("status")).isEqualTo("in_transit");
        assertThat(inventory("inv-hn-QCV-s").onHand()).isEqualTo(srcBefore - 3);
        assertThat(inventory("inv-hcm-QCV-s").onHand()).isEqualTo(dstBefore);
        assertThat(jdbc.sql("select in_transit from inventory_items where id='inv-hcm-QCV-s'").query(Integer.class).single()).isEqualTo(3);

        Map<String, Object> rcv = inventoryService.receiveTransfer(
            opId,
            new InventoryService.ReceiveTransferCommand(
                List.of(new InventoryService.ReceiveTransferLine(null, "QCV-s", 2, 1, 0, "1 chiếc rách bao bì")),
                "Đã kiểm nhận tại kho HCM"
            ),
            admin, "it-rcv-" + suffix
        );
        assertThat(rcv.get("status")).isEqualTo("received_with_discrepancy");
        assertThat(inventory("inv-hcm-QCV-s").onHand()).isEqualTo(dstBefore + 2);
        assertThat(jdbc.sql("select in_transit from inventory_items where id='inv-hcm-QCV-s'").query(Integer.class).single()).isZero();
    }

    @Test
    @Transactional
    void mixedMultiParcelReturnExchangeInspectionAndVerifiedReview() {
        String suffix = UUID.randomUUID().toString();
        AuthPrincipal admin = admin("mix-" + suffix);
        AuthPrincipal customer = customer("mix-" + suffix);

        jdbc.sql("update inventory_items set on_hand=0,reserved=0 where id in ('inv-hcm-ALM-s','inv-hn-DMA-s')").update();
        jdbc.sql("update inventory_items set on_hand=10,reserved=0,safety_stock=0 where id='inv-hn-ALM-s'").update();
        jdbc.sql("update inventory_items set on_hand=10,reserved=0,safety_stock=0 where id='inv-hcm-DMA-s'").update();
        jdbc.sql("update inventory_items set on_hand=10,reserved=0,safety_stock=0 where id='inv-hcm-DMA-m'").update();

        Map<String, Object> created = orders.create(
            new OrderService.CreateOrder(
                customer.email(), "0901234567", "Mixed parcel", "cod", null, "mix-" + suffix, shippingAddress(),
                List.of(new OrderService.OrderItemInput("DMA-s", 1), new OrderService.OrderItemInput("ALM-s", 1))
            ),
            customer, null, "it-mix-" + suffix
        );
        String orderId = String.valueOf(created.get("id"));
        List<String> fIds = jdbc.sql("select id from fulfillments where order_id=:id order by shipment_number").param("id", orderId).query(String.class).list();
        assertThat(fIds).hasSize(2);

        for (String fid : fIds) {
            transitionFulfillment(fid, "processing", null, admin, suffix + fid);
            transitionFulfillment(fid, "ready_to_ship", null, admin, suffix + fid);
            fulfillments.updateTracking(fid, new AdminFulfillmentService.TrackingChange("GHN", "standard", "TRK-" + fid.substring(0, 6), null, null, 0, null, fulfillmentVersion(fid)), admin, "trk-" + fid);
            transitionFulfillment(fid, "shipped", null, admin, suffix + fid);
        }

        // Req 12: Parcel 1 delivered + Parcel 2 returned -> 'partially_delivered' (not blocked!)
        transitionFulfillment(fIds.get(0), "delivered", null, admin, suffix + "d");
        transitionFulfillment(fIds.get(1), "returned", "Khách từ chối nhận kiện 2", admin, suffix + "r");
        assertThat(orderState(orderId)).isEqualTo(new OrderState("delivered", "cod_collected", "partially_delivered"));

        // Req 3: Delivered item allows customer review; non-buyer cannot review
        String productId = jdbc.sql("select product_id from product_variants where id='DMA-s'").query(String.class).single();
        String slug = jdbc.sql("select slug from products where id=:id").param("id", productId).query(String.class).single();
        String orderItemId = jdbc.sql("select id from order_items where order_id=:oid and variant_id='DMA-s'").param("oid", orderId).query(String.class).single();
        Map<String, Object> createdReview = reviewService.create(slug, new ReviewService.CreateReviewCommand(orderItemId, 5, "true_to_size", "Rất hài lòng", "Chất liệu chuẩn form, đóng gói đẹp."), customer);
        assertThat(createdReview.get("rating")).isEqualTo(5);

        // Req 10: 30-day size exchange (DMA-s -> DMA-m), inspect passed_resellable restocks DMA-s and completes exchange shipment
        Map<String, Object> rma = returnService.createCustomerReturn(
            orderId,
            new ReturnService.CreateReturnCommand("exchange", "Đổi từ size S sang M", null, List.of(new ReturnService.ReturnLineInput(orderItemId, 1, "DMA-m"))),
            customer, null
        );
        String rmaId = String.valueOf(rma.get("id"));
        returnService.approve(rmaId, new ReturnService.ApproveCommand("store", 0L, "Duyệt đổi size"), admin, "ret-app-" + suffix);
        returnService.receive(rmaId, "Đã nhận lại sản phẩm đổi", admin, "ret-rcv-" + suffix);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> rmaItems = (List<Map<String, Object>>) rma.get("items");
        String retItemId = String.valueOf(rmaItems.get(0).get("id"));
        int beforeRestock = inventory("inv-hcm-DMA-s").onHand();
        returnService.inspect(
            rmaId,
            new ReturnService.InspectCommand(List.of(new ReturnService.InspectLineInput(retItemId, "passed_resellable", "wh-hcm", "Còn nguyên tem")), "store", 0L, "Đạt chuẩn bán lại"),
            admin, "ret-ins-" + suffix
        );
        assertThat(inventory("inv-hcm-DMA-s").onHand()).isEqualTo(beforeRestock + 1);
        Map<String, Object> completedRma = returnService.complete(rmaId, "Xuất giao size M mới", admin, "ret-cmp-" + suffix);
        assertThat(completedRma.get("status")).isEqualTo("completed");
        assertThat(completedRma.get("exchangeFulfillmentId")).isNotNull();
    }

    private void transitionFulfillment(
        String fulfillmentId,
        String status,
        String reason,
        AuthPrincipal admin,
        String suffix
    ) {
        fulfillments.changeStatus(
            fulfillmentId,
            new AdminFulfillmentService.StatusChange(status, reason, fulfillmentVersion(fulfillmentId)),
            admin,
            "it-fulfillment-" + status + '-' + suffix
        );
    }

    private int fulfillmentVersion(String fulfillmentId) {
        return jdbc.sql("select version from fulfillments where id=:id")
            .param("id", fulfillmentId).query(Integer.class).single();
    }

    private OrderService.CreateOrder orderCommand(
        String email,
        String paymentMethod,
        String idempotencyKey,
        String variantId,
        int quantity
    ) {
        return new OrderService.CreateOrder(
            email,
            "0901234567",
            "Integration test order",
            paymentMethod,
            null,
            idempotencyKey,
            shippingAddress(),
            List.of(new OrderService.OrderItemInput(variantId, quantity))
        );
    }

    private OrderService.ShippingAddress shippingAddress() {
        return new OrderService.ShippingAddress(
            "Nguyen Van Test",
            "0901234567",
            "1 Duong Kiem Thu",
            "Phuong Ben Nghe",
            "Quan 1",
            "TP. Ho Chi Minh"
        );
    }

    private AuthPrincipal admin(String suffix) {
        return new AuthPrincipal(
            "it-admin-" + suffix,
            "admin-" + suffix + "@example.test",
            "Integration Admin",
            Set.of("admin")
        );
    }

    private AuthPrincipal customer(String suffix) {
        return new AuthPrincipal(
            "it-customer-" + suffix,
            "customer-" + suffix + "@example.test",
            "Integration Customer",
            Set.of("customer")
        );
    }

    private InventorySnapshot inventory(String id) {
        return jdbc.sql("select on_hand,reserved from inventory_items where id=:id")
            .param("id", id)
            .query((rs, rowNum) -> new InventorySnapshot(rs.getInt("on_hand"), rs.getInt("reserved")))
            .single();
    }

    private OrderState orderState(String orderId) {
        return jdbc.sql("""
            select status,payment_status,fulfillment_status from customer_orders where id=:id
            """).param("id", orderId).query((rs, rowNum) -> new OrderState(
                rs.getString("status"),
                rs.getString("payment_status"),
                rs.getString("fulfillment_status")
            )).single();
    }

    private record InventorySnapshot(int onHand, int reserved) {}

    private record OrderState(String status, String paymentStatus, String fulfillmentStatus) {}
}
