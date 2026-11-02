package vn.netfashion.commerce.review;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.netfashion.commerce.auth.AuthPrincipal;
import vn.netfashion.commerce.common.ApiException;
import vn.netfashion.commerce.common.Maps;

@Service
public class ReviewService {
    private static final Set<String> MODERATION_STATUSES = Set.of("published", "hidden", "flagged", "rejected");
    private final JdbcClient jdbc;

    public ReviewService(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public Map<String, Object> productReviews(String slug, Integer ratingFilter, int page, int size) {
        String productId = jdbc.sql("select id from products where slug=:slug")
            .param("slug", slug)
            .query(String.class)
            .optional()
            .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "PRODUCT_NOT_FOUND", "Không tìm thấy sản phẩm."));

        int safePage = Math.max(page, 1);
        int safeSize = Math.min(Math.max(size, 1), 50);
        int offset = (safePage - 1) * safeSize;

        Map<String, Object> summary = jdbc.sql("""
            select
              count(*) total_count,
              avg(rating)::double precision avg_rating,
              count(*) filter (where rating=5) r5,
              count(*) filter (where rating=4) r4,
              count(*) filter (where rating=3) r3,
              count(*) filter (where rating=2) r2,
              count(*) filter (where rating=1) r1,
              count(*) filter (where fit_feedback='runs_small') fit_small,
              count(*) filter (where fit_feedback='true_to_size') fit_true,
              count(*) filter (where fit_feedback='runs_large') fit_large
            from product_reviews
            where product_id=:productId and status='published'
            """)
            .param("productId", productId)
            .query((rs, rowNum) -> {
                long count = rs.getLong("total_count");
                Double avg = rs.getObject("avg_rating") == null ? null : Math.round(rs.getDouble("avg_rating") * 10.0) / 10.0;
                long fitTotal = rs.getLong("fit_small") + rs.getLong("fit_true") + rs.getLong("fit_large");
                Map<String, Object> dist = new LinkedHashMap<>();
                dist.put("5", rs.getLong("r5"));
                dist.put("4", rs.getLong("r4"));
                dist.put("3", rs.getLong("r3"));
                dist.put("2", rs.getLong("r2"));
                dist.put("1", rs.getLong("r1"));
                Map<String, Object> fit = fitTotal == 0 ? null : Maps.of(
                    "total", fitTotal,
                    "runsSmallPct", Math.round(rs.getLong("fit_small") * 100.0 / fitTotal),
                    "trueToSizePct", Math.round(rs.getLong("fit_true") * 100.0 / fitTotal),
                    "runsLargePct", Math.round(rs.getLong("fit_large") * 100.0 / fitTotal)
                );
                return Maps.of(
                    "reviewCount", count,
                    "averageRating", avg,
                    "distribution", dist,
                    "fitSummary", fit
                );
            })
            .single();

        long filteredTotal = jdbc.sql("""
            select count(*) from product_reviews
            where product_id=:productId and status='published'
              and (cast(:rating as integer) is null or rating=cast(:rating as integer))
            """)
            .params(Maps.of("productId", productId, "rating", ratingFilter))
            .query(Long.class)
            .single();

        List<Map<String, Object>> items = jdbc.sql("""
            select r.id,r.author_name,r.rating,r.fit_feedback,r.title,r.content,r.verified_purchase,r.created_at,
              oi.variant_name,pv.color,pv.size
            from product_reviews r
            left join order_items oi on oi.id=r.order_item_id
            left join product_variants pv on pv.id=r.variant_id
            where r.product_id=:productId and r.status='published'
              and (cast(:rating as integer) is null or r.rating=cast(:rating as integer))
            order by r.created_at desc
            limit :limit offset :offset
            """)
            .params(Maps.of("productId", productId, "rating", ratingFilter, "limit", safeSize, "offset", offset))
            .query((rs, rowNum) -> Maps.of(
                "id", rs.getString("id"),
                "authorName", rs.getString("author_name"),
                "rating", rs.getInt("rating"),
                "fitFeedback", rs.getString("fit_feedback"),
                "title", rs.getString("title"),
                "content", rs.getString("content"),
                "verifiedPurchase", rs.getBoolean("verified_purchase"),
                "variantName", rs.getString("variant_name"),
                "color", rs.getString("color"),
                "size", rs.getString("size"),
                "createdAt", rs.getTimestamp("created_at").toInstant().toString()
            ))
            .list();

        return Maps.of(
            "summary", summary,
            "items", items,
            "total", filteredTotal,
            "page", safePage,
            "size", safeSize,
            "hasMore", (long) offset + items.size() < filteredTotal
        );
    }

    public Map<String, Object> eligibility(String slug, AuthPrincipal principal) {
        if (principal == null) {
            return Maps.of("eligible", false, "items", List.of());
        }
        String productId = jdbc.sql("select id from products where slug=:slug")
            .param("slug", slug)
            .query(String.class)
            .optional()
            .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "PRODUCT_NOT_FOUND", "Không tìm thấy sản phẩm."));

        List<Map<String, Object>> items = jdbc.sql("""
            select oi.id order_item_id,oi.order_id,co.order_number,oi.variant_id,oi.variant_name,co.placed_at
            from order_items oi
            join customer_orders co on co.id=oi.order_id
            join product_variants pv on pv.id=oi.variant_id
            where pv.product_id=:productId
              and co.user_id=:userId
              and co.status in ('delivered','partially_delivered','partially_returned')
              and not exists (
                select 1 from product_reviews pr
                where pr.order_item_id=oi.id and pr.user_id=:userId
              )
              and not exists (
                select 1 from fulfillment_items fi
                where fi.order_item_id=oi.id and fi.returned_quantity >= fi.quantity
              )
            order by co.placed_at desc nulls last
            """)
            .params(Map.of("productId", productId, "userId", principal.id()))
            .query((rs, rowNum) -> Maps.of(
                "orderItemId", rs.getString("order_item_id"),
                "orderId", rs.getString("order_id"),
                "orderNumber", rs.getString("order_number"),
                "variantId", rs.getString("variant_id"),
                "variantName", rs.getString("variant_name")
            ))
            .list();

        return Maps.of("eligible", !items.isEmpty(), "items", items);
    }

    @Transactional
    @CacheEvict(cacheNames = "catalog", allEntries = true)
    public Map<String, Object> create(String slug, CreateReviewCommand command, AuthPrincipal principal) {
        if (principal == null) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "AUTH_REQUIRED", "Vui lòng đăng nhập để đánh giá sản phẩm.");
        }
        String productId = jdbc.sql("select id from products where slug=:slug")
            .param("slug", slug)
            .query(String.class)
            .optional()
            .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "PRODUCT_NOT_FOUND", "Không tìm thấy sản phẩm."));

        PurchasedLine line = jdbc.sql("""
            select oi.id order_item_id,oi.order_id,oi.variant_id,co.status order_status
            from order_items oi
            join customer_orders co on co.id=oi.order_id
            join product_variants pv on pv.id=oi.variant_id
            where oi.id=:orderItemId
              and pv.product_id=:productId
              and co.user_id=:userId
            """)
            .params(Map.of("orderItemId", command.orderItemId(), "productId", productId, "userId", principal.id()))
            .query((rs, rowNum) -> new PurchasedLine(
                rs.getString("order_item_id"),
                rs.getString("order_id"),
                rs.getString("variant_id"),
                rs.getString("order_status")
            ))
            .optional()
            .orElseThrow(() -> new ApiException(HttpStatus.FORBIDDEN, "PURCHASE_REQUIRED", "Chỉ khách hàng đã nhận sản phẩm này mới có thể đánh giá."));

        if (!Set.of("delivered", "partially_delivered", "partially_returned").contains(line.orderStatus())) {
            throw new ApiException(HttpStatus.CONFLICT, "ORDER_NOT_DELIVERED", "Chỉ có thể đánh giá sau khi đơn hàng đã được giao thành công.");
        }

        Boolean alreadyReviewed = jdbc.sql("""
            select exists(select 1 from product_reviews where order_item_id=:orderItemId and user_id=:userId)
            """)
            .params(Map.of("orderItemId", line.orderItemId(), "userId", principal.id()))
            .query(Boolean.class)
            .single();
        if (Boolean.TRUE.equals(alreadyReviewed)) {
            throw new ApiException(HttpStatus.CONFLICT, "REVIEW_EXISTS", "Bạn đã đánh giá sản phẩm này cho đơn hàng tương ứng.");
        }

        String id = UUID.randomUUID().toString();
        String fit = command.fitFeedback() == null || command.fitFeedback().isBlank() ? null : command.fitFeedback().trim();
        String authorName = principal.fullName() == null || principal.fullName().isBlank() ? "Khách hàng NÉT" : principal.fullName().trim();

        jdbc.sql("""
            insert into product_reviews(
              id,product_id,order_id,order_item_id,variant_id,user_id,author_name,
              rating,fit_feedback,title,content,verified_purchase,status
            ) values (
              :id,:productId,:orderId,:orderItemId,:variantId,:userId,:authorName,
              :rating,:fit,:title,:content,true,'published'
            )
            """)
            .params(Maps.of(
                "id", id,
                "productId", productId,
                "orderId", line.orderId(),
                "orderItemId", line.orderItemId(),
                "variantId", line.variantId(),
                "userId", principal.id(),
                "authorName", authorName,
                "rating", command.rating(),
                "fit", fit,
                "title", command.title() == null ? null : command.title().trim(),
                "content", command.content().trim()
            ))
            .update();

        return Maps.of("id", id, "productId", productId, "rating", command.rating(), "status", "published");
    }

    public Map<String, Object> adminList(String status, String search, int page, int size) {
        int safePage = Math.max(page, 1);
        int safeSize = Math.min(Math.max(size, 1), 100);
        int offset = (safePage - 1) * safeSize;
        String normStatus = status == null || status.isBlank() ? null : status.trim().toLowerCase(Locale.ROOT);
        String pattern = search == null || search.isBlank() ? null : "%" + search.trim().toLowerCase(Locale.ROOT) + "%";

        long total = jdbc.sql("""
            select count(*) from product_reviews r
            join products p on p.id=r.product_id
            where (cast(:status as text) is null or r.status=cast(:status as text))
              and (cast(:pattern as text) is null or lower(p.name) like cast(:pattern as text) or lower(r.author_name) like cast(:pattern as text) or lower(r.content) like cast(:pattern as text))
            """)
            .params(Maps.of("status", normStatus, "pattern", pattern))
            .query(Long.class).single();

        List<Map<String, Object>> items = jdbc.sql("""
            select r.id,r.product_id,p.name product_name,p.slug product_slug,r.author_name,r.rating,r.fit_feedback,
              r.title,r.content,r.status,r.moderation_reason,r.moderated_at,r.created_at,co.order_number
            from product_reviews r
            join products p on p.id=r.product_id
            join customer_orders co on co.id=r.order_id
            where (cast(:status as text) is null or r.status=cast(:status as text))
              and (cast(:pattern as text) is null or lower(p.name) like cast(:pattern as text) or lower(r.author_name) like cast(:pattern as text) or lower(r.content) like cast(:pattern as text))
            order by r.created_at desc
            limit :limit offset :offset
            """)
            .params(Maps.of("status", normStatus, "pattern", pattern, "limit", safeSize, "offset", offset))
            .query((rs, rowNum) -> Maps.of(
                "id", rs.getString("id"),
                "productId", rs.getString("product_id"),
                "productName", rs.getString("product_name"),
                "productSlug", rs.getString("product_slug"),
                "orderNumber", rs.getString("order_number"),
                "authorName", rs.getString("author_name"),
                "rating", rs.getInt("rating"),
                "fitFeedback", rs.getString("fit_feedback"),
                "title", rs.getString("title"),
                "content", rs.getString("content"),
                "status", rs.getString("status"),
                "moderationReason", rs.getString("moderation_reason"),
                "moderatedAt", rs.getTimestamp("moderated_at") == null ? null : rs.getTimestamp("moderated_at").toInstant().toString(),
                "createdAt", rs.getTimestamp("created_at").toInstant().toString()
            ))
            .list();

        return Maps.of("items", items, "total", total, "page", safePage, "size", safeSize, "hasMore", (long) offset + items.size() < total);
    }

    @Transactional
    @CacheEvict(cacheNames = "catalog", allEntries = true)
    public Map<String, Object> moderate(String reviewId, String statusRaw, String reason, AuthPrincipal actor, String correlationId) {
        String nextStatus = statusRaw.trim().toLowerCase(Locale.ROOT);
        if (!MODERATION_STATUSES.contains(nextStatus)) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "REVIEW_STATUS_INVALID", "Trạng thái kiểm duyệt không hợp lệ.");
        }
        if (!"published".equals(nextStatus) && (reason == null || reason.isBlank())) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "REASON_REQUIRED", "Vui lòng nêu lý do khi ẩn hoặc từ chối đánh giá.");
        }
        String beforeStatus = jdbc.sql("select status from product_reviews where id=:id")
            .param("id", reviewId)
            .query(String.class)
            .optional()
            .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "REVIEW_NOT_FOUND", "Không tìm thấy đánh giá."));

        jdbc.sql("""
            update product_reviews
            set status=:status,
                moderation_reason=:reason,
                moderated_by=:actor,
                moderated_at=now(),
                updated_at=now()
            where id=:id
            """)
            .params(Maps.of(
                "id", reviewId,
                "status", nextStatus,
                "reason", reason == null || reason.isBlank() ? null : reason.trim(),
                "actor", actor == null ? null : actor.id()
            ))
            .update();

        jdbc.sql("""
            insert into audit_logs(id,actor_user_id,action,entity_type,entity_id,before_json,after_json,correlation_id)
            values(:id,:actor,'review.moderate','product_review',:entityId,
              jsonb_build_object('status',:beforeStatus),
              jsonb_build_object('status',:nextStatus,'reason',:reason),
              :correlationId)
            """)
            .params(Maps.of(
                "id", UUID.randomUUID().toString(),
                "actor", actor == null ? null : actor.id(),
                "entityId", reviewId,
                "beforeStatus", beforeStatus,
                "nextStatus", nextStatus,
                "reason", reason == null ? "" : reason.trim(),
                "correlationId", correlationId == null || correlationId.isBlank() ? UUID.randomUUID().toString() : correlationId
            ))
            .update();

        return Maps.of("id", reviewId, "status", nextStatus, "moderationReason", reason);
    }

    public record CreateReviewCommand(String orderItemId, int rating, String fitFeedback, String title, String content) {}
    private record PurchasedLine(String orderItemId, String orderId, String variantId, String orderStatus) {}
}
