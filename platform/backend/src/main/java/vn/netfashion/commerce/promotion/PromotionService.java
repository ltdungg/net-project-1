package vn.netfashion.commerce.promotion;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.netfashion.commerce.account.AccountService;
import vn.netfashion.commerce.auth.AuthPrincipal;
import vn.netfashion.commerce.common.ApiException;
import vn.netfashion.commerce.common.Maps;

@Service
public class PromotionService {
    private static final Set<String> VALID_TYPES = Set.of("percentage", "fixed", "free_shipping");

    private final JdbcClient jdbc;
    private final AccountService accounts;
    private final ObjectMapper objectMapper;

    public PromotionService(JdbcClient jdbc, AccountService accounts, ObjectMapper objectMapper) {
        this.jdbc = jdbc;
        this.accounts = accounts;
        this.objectMapper = objectMapper;
    }

    @Transactional(readOnly = true)
    public Map<String, Object> list(String statusFilter, String search) {
        String normStatus = statusFilter == null || statusFilter.isBlank() ? null : statusFilter.trim().toLowerCase(Locale.ROOT);
        String pattern = search == null || search.isBlank() ? null : "%" + search.trim().toLowerCase(Locale.ROOT) + "%";

        List<Map<String, Object>> items = jdbc.sql("""
            select p.id,p.name,p.description,p.type,p.value,p.min_subtotal_cents,p.max_discount_cents,
              p.usage_count,p.usage_limit,p.status,p.starts_at,p.ends_at,p.ended_early_at,p.ended_reason,
              c.id coupon_id,coalesce(c.code,'TỰ ĐỘNG') code,
              coalesce(c.usage_limit_per_customer,1) usage_limit_per_customer,
              coalesce(c.status,'active') coupon_status,
              coalesce((select count(*) from order_promotions op where op.promotion_id=p.id and op.status='reserved'),0) reserved_count,
              coalesce((select count(*) from order_promotions op where op.promotion_id=p.id and op.status='committed'),0) committed_count,
              coalesce((select count(*) from order_promotions op where op.promotion_id=p.id and op.status='released'),0) released_count,
              coalesce((select sum(op.discount_cents) from order_promotions op where op.promotion_id=p.id and op.status in ('reserved','committed')),0) total_discount_cents,
              coalesce((select sum(op.shipping_discount_cents) from order_promotions op where op.promotion_id=p.id and op.status in ('reserved','committed')),0) total_shipping_discount_cents
            from promotions p
            left join lateral (
              select id,code,usage_limit_per_customer,status from coupons where promotion_id=p.id order by created_at,id limit 1
            ) c on true
            where (cast(:status as text) is null or p.status=cast(:status as text))
              and (cast(:pattern as text) is null or lower(p.name) like cast(:pattern as text) or lower(coalesce(c.code,'')) like cast(:pattern as text))
            order by p.created_at desc, p.id
            """)
            .params(Maps.of("status", normStatus, "pattern", pattern))
            .query((rs, rowNum) -> Maps.of(
                "id", rs.getString("id"),
                "couponId", rs.getString("coupon_id"),
                "name", rs.getString("name"),
                "description", rs.getString("description"),
                "type", rs.getString("type"),
                "value", rs.getLong("value"),
                "minSubtotalCents", rs.getLong("min_subtotal_cents"),
                "maxDiscountCents", (Long) rs.getObject("max_discount_cents"),
                "usageCount", rs.getInt("usage_count"),
                "usageLimit", (Integer) rs.getObject("usage_limit"),
                "usageLimitPerCustomer", rs.getInt("usage_limit_per_customer"),
                "status", rs.getString("status"),
                "couponStatus", rs.getString("coupon_status"),
                "startsAt", rs.getTimestamp("starts_at").toInstant().toEpochMilli(),
                "endsAt", rs.getTimestamp("ends_at").toInstant().toEpochMilli(),
                "endedEarlyAt", rs.getTimestamp("ended_early_at") == null ? null : rs.getTimestamp("ended_early_at").toInstant().toEpochMilli(),
                "endedReason", rs.getString("ended_reason"),
                "code", rs.getString("code"),
                "reservedCount", rs.getLong("reserved_count"),
                "committedCount", rs.getLong("committed_count"),
                "releasedCount", rs.getLong("released_count"),
                "totalDiscountCents", rs.getLong("total_discount_cents"),
                "totalShippingDiscountCents", rs.getLong("total_shipping_discount_cents")
            ))
            .list();
        return Maps.of("items", items, "total", items.size());
    }

    @Transactional
    public Map<String, Object> create(CreateCommand cmd, AuthPrincipal actor, String correlationId) {
        accounts.ensure(actor);
        validateWindowAndValue(cmd.name(), cmd.type(), cmd.value(), cmd.startsAt(), cmd.endsAt());
        String initialStatus = cmd.status() == null || cmd.status().isBlank() ? "active" : cmd.status().trim().toLowerCase(Locale.ROOT);
        if (!Set.of("draft", "active").contains(initialStatus)) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "PROMOTION_STATUS_INVALID", "Trạng thái khởi tạo chỉ hỗ trợ draft hoặc active.");
        }
        String code = cmd.code().trim().toUpperCase(Locale.ROOT);
        if (Boolean.TRUE.equals(jdbc.sql("select exists(select 1 from coupons where lower(code)=lower(:code))").param("code", code).query(Boolean.class).single())) {
            throw new ApiException(HttpStatus.CONFLICT, "COUPON_EXISTS", "Mã voucher đã tồn tại.");
        }

        String promotionId = UUID.randomUUID().toString();
        String couponId = UUID.randomUUID().toString();
        long value = "free_shipping".equals(cmd.type()) ? 0 : cmd.value();
        int perCustomer = cmd.usageLimitPerCustomer() == null || cmd.usageLimitPerCustomer() < 1 ? 1 : cmd.usageLimitPerCustomer();
        String couponStatus = "draft".equals(initialStatus) ? "inactive" : "active";

        try {
            jdbc.sql("""
                insert into promotions(
                  id,name,description,type,value,min_subtotal_cents,max_discount_cents,
                  usage_limit,usage_count,starts_at,ends_at,status,rules_json,updated_by
                ) values(
                  :id,:name,:description,:type,:value,:minimum,:maximum,
                  :usageLimit,0,:startsAt,:endsAt,:status,cast(:rules as jsonb),:actor
                )
                """).params(Maps.of(
                    "id", promotionId,
                    "name", cmd.name().trim(),
                    "description", blankToNull(cmd.description()),
                    "type", cmd.type(),
                    "value", value,
                    "minimum", cmd.minSubtotalCents(),
                    "maximum", cmd.maxDiscountCents(),
                    "usageLimit", cmd.usageLimit(),
                    "startsAt", Timestamp.from(Instant.ofEpochMilli(cmd.startsAt())),
                    "endsAt", Timestamp.from(Instant.ofEpochMilli(cmd.endsAt())),
                    "status", initialStatus,
                    "rules", toJson(Map.of("couponCode", code, "usageLimitPerCustomer", perCustomer)),
                    "actor", actor.id()
                )).update();

            jdbc.sql("""
                insert into coupons(
                  id,promotion_id,code,usage_limit,usage_limit_per_customer,usage_count,status
                ) values(:id,:promotionId,:code,:usageLimit,:perCustomer,0,:couponStatus)
                """).params(Maps.of(
                    "id", couponId,
                    "promotionId", promotionId,
                    "code", code,
                    "usageLimit", cmd.usageLimit(),
                    "perCustomer", perCustomer,
                    "couponStatus", couponStatus
                )).update();

            writeAudit(actor.id(), "promotion.create", promotionId, null, Maps.of("code", code, "status", initialStatus, "perCustomer", perCustomer), correlationId);
        } catch (DuplicateKeyException ignored) {
            throw new ApiException(HttpStatus.CONFLICT, "COUPON_EXISTS", "Mã voucher đã tồn tại.");
        }
        return Maps.of("promotionId", promotionId, "couponId", couponId, "code", code, "status", initialStatus);
    }

    @Transactional
    public Map<String, Object> update(String id, UpdateCommand cmd, AuthPrincipal actor, String correlationId) {
        accounts.ensure(actor);
        Map<String, Object> current = jdbc.sql("""
            select id,name,type,value,usage_count,status from promotions where id=:id for update
            """).param("id", id).query((rs, rowNum) -> Maps.of(
                "id", rs.getString("id"),
                "name", rs.getString("name"),
                "type", rs.getString("type"),
                "value", rs.getLong("value"),
                "usageCount", rs.getInt("usage_count"),
                "status", rs.getString("status")
            )).optional().orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "PROMOTION_NOT_FOUND", "Không tìm thấy chương trình khuyến mãi."));

        if ("ended".equals(current.get("status")) || "archived".equals(current.get("status"))) {
            throw new ApiException(HttpStatus.CONFLICT, "PROMOTION_TERMINAL", "Chương trình đã kết thúc hoặc lưu trữ không thể chỉnh sửa.");
        }
        validateWindowAndValue(cmd.name(), String.valueOf(current.get("type")), cmd.value(), cmd.startsAt(), cmd.endsAt());
        int usageCount = (int) current.get("usageCount");
        if (cmd.usageLimit() != null && cmd.usageLimit() < usageCount) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "USAGE_LIMIT_BELOW_USED", "Tổng lượt giới hạn mới không thể nhỏ hơn số lượt đã giữ/dùng (" + usageCount + ").");
        }
        long value = "free_shipping".equals(current.get("type")) ? 0 : cmd.value();
        int perCustomer = cmd.usageLimitPerCustomer() == null || cmd.usageLimitPerCustomer() < 1 ? 1 : cmd.usageLimitPerCustomer();

        jdbc.sql("""
            update promotions
            set name=:name,description=:description,value=:value,min_subtotal_cents=:minSub,
                max_discount_cents=:maxDisc,usage_limit=:usageLimit,starts_at=:startsAt,ends_at=:endsAt,
                updated_by=:actor,updated_at=now()
            where id=:id
            """)
            .params(Maps.of(
                "id", id,
                "name", cmd.name().trim(),
                "description", blankToNull(cmd.description()),
                "value", value,
                "minSub", cmd.minSubtotalCents(),
                "maxDisc", cmd.maxDiscountCents(),
                "usageLimit", cmd.usageLimit(),
                "startsAt", Timestamp.from(Instant.ofEpochMilli(cmd.startsAt())),
                "endsAt", Timestamp.from(Instant.ofEpochMilli(cmd.endsAt())),
                "actor", actor.id()
            ))
            .update();

        jdbc.sql("""
            update coupons
            set usage_limit=:usageLimit,
                usage_limit_per_customer=:perCustomer,
                status=case when status='exhausted' and (cast(:usageLimit as integer) is null or usage_count < cast(:usageLimit as integer)) then 'active' else status end,
                updated_at=now()
            where promotion_id=:id
            """)
            .params(Maps.of("id", id, "usageLimit", cmd.usageLimit(), "perCustomer", perCustomer))
            .update();

        writeAudit(actor.id(), "promotion.update", id, current, Maps.of("name", cmd.name(), "value", value, "usageLimit", cmd.usageLimit(), "perCustomer", perCustomer), correlationId);
        return Maps.of("id", id, "updated", true);
    }

    @Transactional
    public Map<String, Object> changeStatus(String id, String actionRaw, String reason, AuthPrincipal actor, String correlationId) {
        accounts.ensure(actor);
        String action = actionRaw.trim().toLowerCase(Locale.ROOT);
        Map<String, Object> current = jdbc.sql("select id,status,usage_count,usage_limit from promotions where id=:id for update")
            .param("id", id).query((rs, rowNum) -> Maps.of(
                "id", rs.getString("id"),
                "status", rs.getString("status"),
                "usageCount", rs.getInt("usage_count"),
                "usageLimit", (Integer) rs.getObject("usage_limit")
            )).optional().orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "PROMOTION_NOT_FOUND", "Không tìm thấy chương trình."));

        String fromStatus = String.valueOf(current.get("status"));
        String targetStatus = switch (action) {
            case "activate", "resume" -> "active";
            case "pause" -> "paused";
            case "end" -> "ended";
            case "archive" -> "archived";
            default -> throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "ACTION_INVALID", "Thao tác trạng thái khuyến mãi không hợp lệ.");
        };

        if ("active".equals(targetStatus) && !Set.of("draft", "paused", "inactive").contains(fromStatus)) {
            throw new ApiException(HttpStatus.CONFLICT, "PROMOTION_TRANSITION_INVALID", "Không thể kích hoạt từ trạng thái " + fromStatus + ".");
        }
        if ("paused".equals(targetStatus) && !"active".equals(fromStatus)) {
            throw new ApiException(HttpStatus.CONFLICT, "PROMOTION_TRANSITION_INVALID", "Chỉ có thể tạm dừng chương trình đang hoạt động.");
        }
        if ("ended".equals(targetStatus) && !Set.of("active", "paused", "draft").contains(fromStatus)) {
            throw new ApiException(HttpStatus.CONFLICT, "PROMOTION_TRANSITION_INVALID", "Chương trình đã kết thúc hoặc lưu trữ.");
        }

        String couponStatus = switch (targetStatus) {
            case "active" -> "active";
            case "paused" -> "inactive";
            case "ended" -> "expired";
            default -> "archived";
        };

        jdbc.sql("""
            update promotions
            set status=:status,
                ended_early_at=case when :status='ended' then now() else ended_early_at end,
                ended_reason=case when :status='ended' then :reason else ended_reason end,
                updated_by=:actor,
                updated_at=now()
            where id=:id
            """)
            .params(Maps.of("id", id, "status", targetStatus, "reason", blankToNull(reason), "actor", actor.id()))
            .update();

        jdbc.sql("update coupons set status=:couponStatus,updated_at=now() where promotion_id=:id")
            .params(Map.of("couponStatus", couponStatus, "id", id))
            .update();

        writeAudit(actor.id(), "promotion.status." + action, id, Maps.of("status", fromStatus), Maps.of("status", targetStatus, "reason", reason), correlationId);
        return Maps.of("id", id, "fromStatus", fromStatus, "status", targetStatus);
    }

    @Transactional
    public void markCommitted(String orderId) {
        jdbc.sql("""
            update order_promotions
            set status='committed'
            where order_id=:orderId and status='reserved'
            """).param("orderId", orderId).update();
    }

    @Transactional
    public void releaseOrderPromotions(String orderId) {
        List<OrderPromoRow> rows = jdbc.sql("""
            select id,promotion_id,coupon_id
            from order_promotions
            where order_id=:orderId and status in ('reserved','committed')
            for update
            """).param("orderId", orderId)
            .query((rs, rowNum) -> new OrderPromoRow(rs.getString("id"), rs.getString("promotion_id"), rs.getString("coupon_id")))
            .list();

        for (OrderPromoRow row : rows) {
            jdbc.sql("update order_promotions set status='released',released_at=now() where id=:id")
                .param("id", row.id()).update();
            if (row.promotionId() != null) {
                jdbc.sql("update promotions set usage_count=greatest(0,usage_count-1),updated_at=now() where id=:id")
                    .param("id", row.promotionId()).update();
            }
            if (row.couponId() != null) {
                jdbc.sql("""
                    update coupons
                    set usage_count=greatest(0,usage_count-1),
                        status=case when status='exhausted' then 'active' else status end,
                        updated_at=now()
                    where id=:id
                    """).param("id", row.couponId()).update();
            }
        }
    }

    private void validateWindowAndValue(String name, String type, long value, long startsAt, long endsAt) {
        if (name == null || name.trim().length() < 2) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "VALIDATION_ERROR", "Tên chương trình cần có ít nhất 2 ký tự.");
        }
        if (!VALID_TYPES.contains(type)) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "VALIDATION_ERROR", "Loại khuyến mãi không hợp lệ.");
        }
        if (endsAt <= startsAt) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "VALIDATION_ERROR", "Thời gian kết thúc phải sau thời gian bắt đầu.");
        }
        if ("percentage".equals(type) && (value < 0 || value > 100)) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "VALIDATION_ERROR", "Khuyến mãi phần trăm phải từ 0 đến 100.");
        }
    }

    private void writeAudit(String actorId, String action, String entityId, Object before, Object after, String correlationId) {
        jdbc.sql("""
            insert into audit_logs(id,actor_user_id,action,entity_type,entity_id,before_json,after_json,correlation_id)
            values(:id,:actorId,:action,'promotion',:entityId,cast(:before as jsonb),cast(:after as jsonb),:corr)
            """).params(Maps.of(
                "id", UUID.randomUUID().toString(),
                "actorId", actorId,
                "action", action,
                "entityId", entityId,
                "before", before == null ? null : toJson(before),
                "after", toJson(after),
                "corr", correlationId == null || correlationId.isBlank() ? UUID.randomUUID().toString() : correlationId
            )).update();
    }

    private String toJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JacksonException exception) {
            return "{}";
        }
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    public record CreateCommand(
        String name, String description, String code, String type, long value,
        long minSubtotalCents, Long maxDiscountCents, Integer usageLimit,
        Integer usageLimitPerCustomer, long startsAt, long endsAt, String status
    ) {}

    public record UpdateCommand(
        String name, String description, long value, long minSubtotalCents,
        Long maxDiscountCents, Integer usageLimit, Integer usageLimitPerCustomer,
        long startsAt, long endsAt
    ) {}

    private record OrderPromoRow(String id, String promotionId, String couponId) {}
}
