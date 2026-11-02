package vn.netfashion.commerce.settings;

import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.text.Normalizer;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.netfashion.commerce.auth.AuthPrincipal;
import vn.netfashion.commerce.common.ApiException;
import vn.netfashion.commerce.common.Maps;

@Service
public class StoreSettingsService {
    private static final String DEFAULT_ID = "default";
    private final JdbcClient jdbc;
    private final ObjectMapper objectMapper;

    public StoreSettingsService(JdbcClient jdbc, ObjectMapper objectMapper) {
        this.jdbc = jdbc;
        this.objectMapper = objectMapper;
    }

    public StoreSettings current() {
        return jdbc.sql("""
            select id,store_name,support_email,hotline,support_hours,store_address,
              instagram_url,facebook_url,free_shipping_threshold_cents,
              standard_shipping_fee_cents,express_shipping_fee_cents,
              standard_eta_min_days,standard_eta_max_days,express_eta_min_days,express_eta_max_days,
              return_window_days,return_policy_summary,shipping_policy_summary,
              privacy_policy_summary,terms_policy_summary,care_default_note,
              cod_enabled,max_delivery_attempts,redelivery_fee_cents,return_shipping_fee_cents,
              version,updated_by,updated_at
            from store_settings where id=:id
            """)
            .param("id", DEFAULT_ID)
            .query((rs, rowNum) -> mapSettings(rs))
            .optional()
            .orElseGet(StoreSettings::defaults);
    }

    public Map<String, Object> publicPayload() {
        StoreSettings settings = current();
        List<ShippingZone> zones = zones();
        Map<String, Object> data = new LinkedHashMap<>(settings.toMap());
        data.put("shippingZones", zones.stream().filter(z -> "active".equals(z.status())).map(ShippingZone::toMap).toList());
        return data;
    }

    public Map<String, Object> adminPayload() {
        StoreSettings settings = current();
        List<Map<String, Object>> revisions = jdbc.sql("""
            select r.id,r.version,r.snapshot_json,r.change_reason,r.created_at,
              coalesce(u.full_name,u.email,'Hệ thống') changed_by_name
            from store_setting_revisions r
            left join users u on u.id=r.changed_by
            where r.setting_id=:id
            order by r.version desc
            limit 20
            """)
            .param("id", DEFAULT_ID)
            .query((rs, rowNum) -> Maps.of(
                "id", rs.getString("id"),
                "version", rs.getInt("version"),
                "changeReason", rs.getString("change_reason"),
                "changedBy", rs.getString("changed_by_name"),
                "createdAt", rs.getTimestamp("created_at").toInstant().toString(),
                "snapshot", parseJsonMap(rs.getString("snapshot_json"))
            ))
            .list();
        return Maps.of(
            "settings", settings.toMap(),
            "shippingZones", zones().stream().map(ShippingZone::toMap).toList(),
            "revisions", revisions
        );
    }

    public List<ShippingZone> zones() {
        return jdbc.sql("""
            select id,code,name,provinces_json,serviceable,cod_supported,
              standard_fee_cents,express_fee_cents,express_supported,
              eta_min_days,eta_max_days,remote_surcharge_cents,status,sort_order,updated_at
            from shipping_zones
            order by sort_order asc, code asc
            """)
            .query((rs, rowNum) -> mapZone(rs))
            .list();
    }

    public ShippingZone matchZone(String province, String district) {
        List<ShippingZone> active = zones().stream().filter(z -> "active".equals(z.status())).toList();
        String normProvince = normalizeGeo(province);
        String normDistrict = normalizeGeo(district);
        for (ShippingZone zone : active) {
            if (zone.provinces().isEmpty()) continue;
            for (String keyword : zone.provinces()) {
                String normKey = normalizeGeo(keyword);
                if (!normKey.isEmpty() && (normProvince.contains(normKey) || normDistrict.contains(normKey) || normKey.contains(normProvince) && !normProvince.isEmpty())) {
                    return zone;
                }
            }
        }
        return active.stream()
            .filter(z -> "NATIONWIDE_STANDARD".equals(z.code()))
            .findFirst()
            .orElseGet(() -> {
                StoreSettings s = current();
                return new ShippingZone(
                    "zone-default", "NATIONWIDE_STANDARD", "Toàn quốc", List.of(),
                    true, s.codEnabled(), s.standardShippingFeeCents(), s.expressShippingFeeCents(),
                    false, s.standardEtaMinDays(), s.standardEtaMaxDays(), 0, "active", 99
                );
            });
    }

    public Map<String, Object> policySnapshot() {
        StoreSettings s = current();
        return Maps.of(
            "storeName", s.storeName(),
            "supportEmail", s.supportEmail(),
            "hotline", s.hotline(),
            "returnWindowDays", s.returnWindowDays(),
            "freeShippingThresholdCents", s.freeShippingThresholdCents(),
            "standardShippingFeeCents", s.standardShippingFeeCents(),
            "expressShippingFeeCents", s.expressShippingFeeCents(),
            "maxDeliveryAttempts", s.maxDeliveryAttempts(),
            "redeliveryFeeCents", s.redeliveryFeeCents(),
            "returnShippingFeeCents", s.returnShippingFeeCents(),
            "returnPolicySummary", s.returnPolicySummary(),
            "shippingPolicySummary", s.shippingPolicySummary(),
            "settingsVersion", s.version()
        );
    }

    @Transactional
    public Map<String, Object> update(UpdateSettingsCommand command, AuthPrincipal actor, String correlationId) {
        if (command.standardEtaMaxDays() < command.standardEtaMinDays()) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "INVALID_ETA", "Thời gian giao tiêu chuẩn tối đa phải lớn hơn hoặc bằng tối thiểu.");
        }
        if (command.expressEtaMaxDays() < command.expressEtaMinDays()) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "INVALID_ETA", "Thời gian giao hỏa tốc tối đa phải lớn hơn hoặc bằng tối thiểu.");
        }
        StoreSettings before = current();
        int updated = jdbc.sql("""
            update store_settings
            set store_name=:storeName,
                support_email=:supportEmail,
                hotline=:hotline,
                support_hours=:supportHours,
                store_address=:storeAddress,
                instagram_url=:instagramUrl,
                facebook_url=:facebookUrl,
                free_shipping_threshold_cents=:freeThreshold,
                standard_shipping_fee_cents=:standardFee,
                express_shipping_fee_cents=:expressFee,
                standard_eta_min_days=:stdEtaMin,
                standard_eta_max_days=:stdEtaMax,
                express_eta_min_days=:expEtaMin,
                express_eta_max_days=:expEtaMax,
                return_window_days=:returnDays,
                return_policy_summary=:returnPolicy,
                shipping_policy_summary=:shippingPolicy,
                privacy_policy_summary=:privacyPolicy,
                terms_policy_summary=:termsPolicy,
                care_default_note=:careNote,
                cod_enabled=:codEnabled,
                max_delivery_attempts=:maxAttempts,
                redelivery_fee_cents=:redeliveryFee,
                return_shipping_fee_cents=:returnFee,
                version=version+1,
                updated_by=:actorId,
                updated_at=now()
            where id=:id and version=:expectedVersion
            """)
            .params(Maps.of(
                "id", DEFAULT_ID,
                "expectedVersion", command.expectedVersion() == null ? before.version() : command.expectedVersion(),
                "storeName", command.storeName().trim(),
                "supportEmail", command.supportEmail().trim(),
                "hotline", command.hotline().trim(),
                "supportHours", command.supportHours().trim(),
                "storeAddress", command.storeAddress().trim(),
                "instagramUrl", blankToNull(command.instagramUrl()),
                "facebookUrl", blankToNull(command.facebookUrl()),
                "freeThreshold", command.freeShippingThresholdCents(),
                "standardFee", command.standardShippingFeeCents(),
                "expressFee", command.expressShippingFeeCents(),
                "stdEtaMin", command.standardEtaMinDays(),
                "stdEtaMax", command.standardEtaMaxDays(),
                "expEtaMin", command.expressEtaMinDays(),
                "expEtaMax", command.expressEtaMaxDays(),
                "returnDays", command.returnWindowDays(),
                "returnPolicy", command.returnPolicySummary().trim(),
                "shippingPolicy", command.shippingPolicySummary().trim(),
                "privacyPolicy", command.privacyPolicySummary().trim(),
                "termsPolicy", command.termsPolicySummary().trim(),
                "careNote", command.careDefaultNote().trim(),
                "codEnabled", command.codEnabled(),
                "maxAttempts", command.maxDeliveryAttempts(),
                "redeliveryFee", command.redeliveryFeeCents(),
                "returnFee", command.returnShippingFeeCents(),
                "actorId", actor == null ? null : actor.id()
            ))
            .update();
        if (updated != 1) {
            throw new ApiException(HttpStatus.CONFLICT, "SETTINGS_VERSION_CONFLICT", "Cài đặt cửa hàng đã được cập nhật bởi người khác. Vui lòng tải lại.");
        }
        StoreSettings after = current();
        String afterJson = toJson(after.toMap());
        jdbc.sql("""
            insert into store_setting_revisions(id,setting_id,version,snapshot_json,changed_by,change_reason)
            values(:id,:settingId,:version,cast(:snapshot as jsonb),:changedBy,:reason)
            """)
            .params(Maps.of(
                "id", UUID.randomUUID().toString(),
                "settingId", DEFAULT_ID,
                "version", after.version(),
                "snapshot", afterJson,
                "changedBy", actor == null ? null : actor.id(),
                "reason", blankToNull(command.changeReason()) == null ? "Cập nhật cài đặt cửa hàng" : command.changeReason().trim()
            ))
            .update();
        writeAudit(actor, "store_settings.update", "store_settings", DEFAULT_ID, toJson(before.toMap()), afterJson, correlationId);
        return adminPayload();
    }

    @Transactional
    public ShippingZone updateZone(String id, UpdateZoneCommand command, AuthPrincipal actor, String correlationId) {
        if (command.etaMaxDays() < command.etaMinDays()) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "INVALID_ETA", "ETA tối đa phải lớn hơn hoặc bằng ETA tối thiểu.");
        }
        ShippingZone before = zones().stream()
            .filter(z -> z.id().equals(id))
            .findFirst()
            .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "ZONE_NOT_FOUND", "Không tìm thấy khu vực vận chuyển."));
        jdbc.sql("""
            update shipping_zones
            set name=:name,
                provinces_json=cast(:provinces as jsonb),
                serviceable=:serviceable,
                cod_supported=:codSupported,
                standard_fee_cents=:standardFee,
                express_fee_cents=:expressFee,
                express_supported=:expressSupported,
                eta_min_days=:etaMin,
                eta_max_days=:etaMax,
                remote_surcharge_cents=:remoteSurcharge,
                status=:status,
                updated_at=now()
            where id=:id
            """)
            .params(Maps.of(
                "id", id,
                "name", command.name().trim(),
                "provinces", toJson(command.provinces() == null ? List.of() : command.provinces()),
                "serviceable", command.serviceable(),
                "codSupported", command.codSupported(),
                "standardFee", command.standardFeeCents(),
                "expressFee", command.expressFeeCents(),
                "expressSupported", command.expressSupported(),
                "etaMin", command.etaMinDays(),
                "etaMax", command.etaMaxDays(),
                "remoteSurcharge", command.remoteSurchargeCents(),
                "status", command.status()
            ))
            .update();
        ShippingZone after = zones().stream().filter(z -> z.id().equals(id)).findFirst().orElse(before);
        writeAudit(actor, "shipping_zone.update", "shipping_zones", id, toJson(before.toMap()), toJson(after.toMap()), correlationId);
        return after;
    }

    private void writeAudit(AuthPrincipal actor, String action, String entityType, String entityId, String beforeJson, String afterJson, String correlationId) {
        jdbc.sql("""
            insert into audit_logs(id,actor_user_id,action,entity_type,entity_id,before_json,after_json,correlation_id)
            values(:id,:actor,:action,:entityType,:entityId,cast(:before as jsonb),cast(:after as jsonb),:correlationId)
            """)
            .params(Maps.of(
                "id", UUID.randomUUID().toString(),
                "actor", actor == null ? null : actor.id(),
                "action", action,
                "entityType", entityType,
                "entityId", entityId,
                "before", beforeJson,
                "after", afterJson,
                "correlationId", correlationId == null || correlationId.isBlank() ? UUID.randomUUID().toString() : correlationId
            ))
            .update();
    }

    private StoreSettings mapSettings(ResultSet rs) throws SQLException {
        return new StoreSettings(
            rs.getString("id"),
            rs.getString("store_name"),
            rs.getString("support_email"),
            rs.getString("hotline"),
            rs.getString("support_hours"),
            rs.getString("store_address"),
            rs.getString("instagram_url"),
            rs.getString("facebook_url"),
            rs.getLong("free_shipping_threshold_cents"),
            rs.getLong("standard_shipping_fee_cents"),
            rs.getLong("express_shipping_fee_cents"),
            rs.getInt("standard_eta_min_days"),
            rs.getInt("standard_eta_max_days"),
            rs.getInt("express_eta_min_days"),
            rs.getInt("express_eta_max_days"),
            rs.getInt("return_window_days"),
            rs.getString("return_policy_summary"),
            rs.getString("shipping_policy_summary"),
            rs.getString("privacy_policy_summary"),
            rs.getString("terms_policy_summary"),
            rs.getString("care_default_note"),
            rs.getBoolean("cod_enabled"),
            rs.getInt("max_delivery_attempts"),
            rs.getLong("redelivery_fee_cents"),
            rs.getLong("return_shipping_fee_cents"),
            rs.getInt("version"),
            rs.getTimestamp("updated_at") == null ? null : rs.getTimestamp("updated_at").toInstant().toString()
        );
    }

    private ShippingZone mapZone(ResultSet rs) throws SQLException {
        return new ShippingZone(
            rs.getString("id"),
            rs.getString("code"),
            rs.getString("name"),
            parseJsonList(rs.getString("provinces_json")),
            rs.getBoolean("serviceable"),
            rs.getBoolean("cod_supported"),
            rs.getLong("standard_fee_cents"),
            rs.getLong("express_fee_cents"),
            rs.getBoolean("express_supported"),
            rs.getInt("eta_min_days"),
            rs.getInt("eta_max_days"),
            rs.getLong("remote_surcharge_cents"),
            rs.getString("status"),
            rs.getInt("sort_order")
        );
    }

    private List<String> parseJsonList(String json) {
        if (json == null || json.isBlank()) return List.of();
        try {
            return objectMapper.readValue(json, new TypeReference<>() {});
        } catch (JacksonException ignored) {
            return List.of();
        }
    }

    private Map<String, Object> parseJsonMap(String json) {
        if (json == null || json.isBlank()) return Map.of();
        try {
            return objectMapper.readValue(json, new TypeReference<>() {});
        } catch (JacksonException ignored) {
            return Map.of();
        }
    }

    private String toJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JacksonException exception) {
            throw new IllegalStateException("Không thể tuần tự hóa dữ liệu cài đặt", exception);
        }
    }

    private static String normalizeGeo(String value) {
        if (value == null) return "";
        String decomposed = Normalizer.normalize(value.trim().toLowerCase(Locale.ROOT), Normalizer.Form.NFKD);
        return decomposed.replaceAll("\\p{M}+", "").replace('đ', 'd').replaceAll("[^a-z0-9\\s]", " ").replaceAll("\\s+", " ").trim();
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    public record StoreSettings(
        String id,
        String storeName,
        String supportEmail,
        String hotline,
        String supportHours,
        String storeAddress,
        String instagramUrl,
        String facebookUrl,
        long freeShippingThresholdCents,
        long standardShippingFeeCents,
        long expressShippingFeeCents,
        int standardEtaMinDays,
        int standardEtaMaxDays,
        int expressEtaMinDays,
        int expressEtaMaxDays,
        int returnWindowDays,
        String returnPolicySummary,
        String shippingPolicySummary,
        String privacyPolicySummary,
        String termsPolicySummary,
        String careDefaultNote,
        boolean codEnabled,
        int maxDeliveryAttempts,
        long redeliveryFeeCents,
        long returnShippingFeeCents,
        int version,
        String updatedAt
    ) {
        public static StoreSettings defaults() {
            return new StoreSettings(
                DEFAULT_ID, "NÉT Fashion", "hello@netfashion.vn", "1900 636 468", "09:00–21:00",
                "42 Nguyễn Huệ, Quận 1, TP.HCM", "https://instagram.com/netfashion.vn", "https://facebook.com/netfashion.vn",
                799000L, 35000L, 65000L, 2, 5, 1, 2, 30,
                "Hỗ trợ đổi size và trả hàng trong 30 ngày kể từ ngày nhận hàng nếu sản phẩm còn nguyên tem mác, chưa qua sử dụng và chưa giặt ủi.",
                "Miễn phí giao hàng tiêu chuẩn cho đơn từ 799.000đ.",
                "Thông tin cá nhân được bảo vệ và chỉ dùng cho xử lý đơn hàng.",
                "Đơn hàng tuân theo chính sách đã xác nhận tại thời điểm đặt.",
                "Vui lòng xem hướng dẫn bảo quản cụ thể theo chất liệu trên từng trang sản phẩm.",
                true, 3, 20000L, 30000L, 1, null
            );
        }

        public Map<String, Object> toMap() {
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("id", id);
            map.put("storeName", storeName);
            map.put("supportEmail", supportEmail);
            map.put("hotline", hotline);
            map.put("supportHours", supportHours);
            map.put("storeAddress", storeAddress);
            map.put("instagramUrl", instagramUrl);
            map.put("facebookUrl", facebookUrl);
            map.put("freeShippingThresholdCents", freeShippingThresholdCents);
            map.put("standardShippingFeeCents", standardShippingFeeCents);
            map.put("expressShippingFeeCents", expressShippingFeeCents);
            map.put("standardEtaMinDays", standardEtaMinDays);
            map.put("standardEtaMaxDays", standardEtaMaxDays);
            map.put("expressEtaMinDays", expressEtaMinDays);
            map.put("expressEtaMaxDays", expressEtaMaxDays);
            map.put("returnWindowDays", returnWindowDays);
            map.put("returnPolicySummary", returnPolicySummary);
            map.put("shippingPolicySummary", shippingPolicySummary);
            map.put("privacyPolicySummary", privacyPolicySummary);
            map.put("termsPolicySummary", termsPolicySummary);
            map.put("careDefaultNote", careDefaultNote);
            map.put("codEnabled", codEnabled);
            map.put("maxDeliveryAttempts", maxDeliveryAttempts);
            map.put("redeliveryFeeCents", redeliveryFeeCents);
            map.put("returnShippingFeeCents", returnShippingFeeCents);
            map.put("version", version);
            map.put("updatedAt", updatedAt);
            return map;
        }
    }

    public record ShippingZone(
        String id,
        String code,
        String name,
        List<String> provinces,
        boolean serviceable,
        boolean codSupported,
        long standardFeeCents,
        long expressFeeCents,
        boolean expressSupported,
        int etaMinDays,
        int etaMaxDays,
        long remoteSurchargeCents,
        String status,
        int sortOrder
    ) {
        public Map<String, Object> toMap() {
            return Maps.of(
                "id", id,
                "code", code,
                "name", name,
                "provinces", provinces,
                "serviceable", serviceable,
                "codSupported", codSupported,
                "standardFeeCents", standardFeeCents,
                "expressFeeCents", expressFeeCents,
                "expressSupported", expressSupported,
                "etaMinDays", etaMinDays,
                "etaMaxDays", etaMaxDays,
                "remoteSurchargeCents", remoteSurchargeCents,
                "status", status,
                "sortOrder", sortOrder
            );
        }
    }

    public record UpdateSettingsCommand(
        String storeName,
        String supportEmail,
        String hotline,
        String supportHours,
        String storeAddress,
        String instagramUrl,
        String facebookUrl,
        long freeShippingThresholdCents,
        long standardShippingFeeCents,
        long expressShippingFeeCents,
        int standardEtaMinDays,
        int standardEtaMaxDays,
        int expressEtaMinDays,
        int expressEtaMaxDays,
        int returnWindowDays,
        String returnPolicySummary,
        String shippingPolicySummary,
        String privacyPolicySummary,
        String termsPolicySummary,
        String careDefaultNote,
        boolean codEnabled,
        int maxDeliveryAttempts,
        long redeliveryFeeCents,
        long returnShippingFeeCents,
        Integer expectedVersion,
        String changeReason
    ) {}

    public record UpdateZoneCommand(
        String name,
        List<String> provinces,
        boolean serviceable,
        boolean codSupported,
        long standardFeeCents,
        long expressFeeCents,
        boolean expressSupported,
        int etaMinDays,
        int etaMaxDays,
        long remoteSurchargeCents,
        String status
    ) {}
}
