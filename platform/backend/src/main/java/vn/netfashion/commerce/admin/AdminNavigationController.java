package vn.netfashion.commerce.admin;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vn.netfashion.commerce.common.ApiEnvelope;
import vn.netfashion.commerce.common.Maps;

@RestController
@RequestMapping("/api/admin")
@PreAuthorize("hasAnyRole('STAFF','MANAGER','ADMIN')")
public class AdminNavigationController {
    private final JdbcClient jdbc;

    public AdminNavigationController(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @GetMapping("/nav-summary")
    ApiEnvelope<Map<String, Object>> navSummary() {
        long pendingOrders = jdbc.sql("select count(*) from customer_orders where status in ('confirmed','processing','ready_to_ship')")
            .query(Long.class).single();
        long pendingCancelRequests = jdbc.sql("select count(*) from order_cancel_requests where status='pending_review'")
            .query(Long.class).single();
        long lowStockAndShortages = jdbc.sql("""
            select (select count(*) from inventory_items where on_hand-reserved<=reorder_point)
                 + (select count(*) from inventory_shortages where status='open')
            """).query(Long.class).single();
        long openReturns = jdbc.sql("select count(*) from return_requests where status in ('requested','approved','received','inspected')")
            .query(Long.class).single();
        long pendingRefunds = jdbc.sql("select count(*) from refunds where status in ('requested','approved','failed')")
            .query(Long.class).single();
        long pendingCod = jdbc.sql("select count(*) from cod_collections where status='collected_by_carrier'")
            .query(Long.class).single();

        return ApiEnvelope.ok(Maps.of(
            "pendingOrders", pendingOrders,
            "pendingCancelRequests", pendingCancelRequests,
            "lowStockAndShortages", lowStockAndShortages,
            "openReturns", openReturns,
            "pendingRefunds", pendingRefunds,
            "pendingCodCollections", pendingCod
        ));
    }

    @GetMapping("/quick-search")
    ApiEnvelope<Map<String, Object>> quickSearch(@RequestParam(required = false) String q) {
        String term = q == null ? "" : q.trim();
        if (term.isEmpty()) {
            return ApiEnvelope.ok(Maps.of("orders", List.of(), "products", List.of(), "customers", List.of()));
        }
        String pattern = "%" + term.toLowerCase(Locale.ROOT) + "%";

        List<Map<String, Object>> orders = jdbc.sql("""
            select id,order_number,email,status,grand_total_cents
            from customer_orders
            where lower(order_number) like :p or lower(email) like :p or phone like :p
            order by created_at desc limit 5
            """).param("p", pattern).query((rs, rowNum) -> Maps.of(
                "id", rs.getString("id"),
                "orderNumber", rs.getString("order_number"),
                "email", rs.getString("email"),
                "status", rs.getString("status"),
                "grandTotalCents", rs.getLong("grand_total_cents")
            )).list();

        List<Map<String, Object>> products = jdbc.sql("""
            select distinct p.id,p.name,p.slug,p.status
            from products p
            left join product_variants pv on pv.product_id=p.id
            where lower(p.name) like :p or lower(p.slug) like :p or lower(coalesce(pv.sku,'')) like :p
            order by p.name limit 5
            """).param("p", pattern).query((rs, rowNum) -> Maps.of(
                "id", rs.getString("id"),
                "name", rs.getString("name"),
                "slug", rs.getString("slug"),
                "status", rs.getString("status")
            )).list();

        List<Map<String, Object>> customers = jdbc.sql("""
            select id,email,coalesce(full_name,email) full_name,segment_code
            from admin_customer_segments
            where lower(email) like :p or lower(coalesce(full_name,'')) like :p or lower(coalesce(phone,'')) like :p
            order by total_revenue_cents desc limit 5
            """).param("p", pattern).query((rs, rowNum) -> Maps.of(
                "id", rs.getString("id"),
                "email", rs.getString("email"),
                "fullName", rs.getString("full_name"),
                "segment", rs.getString("segment_code")
            )).list();

        return ApiEnvelope.ok(Maps.of("orders", orders, "products", products, "customers", customers));
    }
}
