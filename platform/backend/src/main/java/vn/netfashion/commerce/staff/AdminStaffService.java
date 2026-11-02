package vn.netfashion.commerce.staff;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.time.Instant;
import java.sql.Timestamp;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.netfashion.commerce.auth.AuthPrincipal;
import vn.netfashion.commerce.auth.JwtService;
import vn.netfashion.commerce.common.ApiException;
import vn.netfashion.commerce.common.Maps;
import vn.netfashion.commerce.config.AppProperties;
import vn.netfashion.commerce.notification.EmailNotificationService;

@Service
public class AdminStaffService {
    private static final Set<String> BACKOFFICE_ROLES = Set.of("staff", "manager", "admin");
    private static final Duration INVITE_TTL = Duration.ofHours(48);

    private final JdbcClient jdbc;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;
    private final EmailNotificationService emails;
    private final AppProperties properties;
    private final ObjectMapper objectMapper;

    public AdminStaffService(
        JdbcClient jdbc,
        PasswordEncoder passwordEncoder,
        JwtService jwtService,
        EmailNotificationService emails,
        AppProperties properties,
        ObjectMapper objectMapper
    ) {
        this.jdbc = jdbc;
        this.passwordEncoder = passwordEncoder;
        this.jwtService = jwtService;
        this.emails = emails;
        this.properties = properties;
        this.objectMapper = objectMapper;
    }

    public Map<String, Object> list(String search, String role, String status) {
        String pattern = search == null || search.isBlank() ? null : "%" + search.trim().toLowerCase(Locale.ROOT) + "%";
        String roleFilter = role == null || role.isBlank() ? null : role.trim().toLowerCase(Locale.ROOT);
        String statusFilter = status == null || status.isBlank() ? null : status.trim().toLowerCase(Locale.ROOT);

        List<Map<String, Object>> staff = jdbc.sql("""
            select distinct u.id,u.email,coalesce(u.full_name,u.email) full_name,u.phone,u.status,
              u.disabled_reason,u.last_login_at,u.created_at,u.updated_at,u.invited_by
            from users u
            join user_roles ur on ur.user_id=u.id
            join roles r on r.id=ur.role_id
            where r.code in ('staff','manager','admin')
              and u.status<>'deleted'
              and (cast(:pattern as text) is null or lower(u.email) like cast(:pattern as text) or lower(coalesce(u.full_name,'')) like cast(:pattern as text) or coalesce(u.phone,'') like cast(:pattern as text))
              and (cast(:role as text) is null or exists (select 1 from user_roles ur2 join roles r2 on r2.id=ur2.role_id where ur2.user_id=u.id and r2.code=cast(:role as text)))
              and (cast(:status as text) is null or u.status=cast(:status as text))
            order by u.created_at desc
            """)
            .params(Maps.of("pattern", pattern, "role", roleFilter, "status", statusFilter))
            .query((rs, rowNum) -> {
                String uid = rs.getString("id");
                return Maps.of(
                    "id", uid,
                    "email", rs.getString("email"),
                    "fullName", rs.getString("full_name"),
                    "phone", rs.getString("phone"),
                    "status", rs.getString("status"),
                    "disabledReason", rs.getString("disabled_reason"),
                    "lastLoginAt", rs.getTimestamp("last_login_at") == null ? null : rs.getTimestamp("last_login_at").toInstant().toString(),
                    "createdAt", rs.getTimestamp("created_at").toInstant().toString(),
                    "invitedBy", rs.getString("invited_by")
                );
            })
            .list();

        for (Map<String, Object> member : staff) {
            String uid = String.valueOf(member.get("id"));
            List<String> roles = jdbc.sql("""
                select r.code from roles r join user_roles ur on ur.role_id=r.id
                where ur.user_id=:id order by case r.code when 'admin' then 0 when 'manager' then 1 when 'staff' then 2 else 3 end
                """).param("id", uid).query(String.class).list();
            List<Map<String, Object>> overrides = jdbc.sql("""
                select permission_code,granted from user_permissions where user_id=:id order by permission_code
                """).param("id", uid).query((rs, rowNum) -> Maps.of(
                    "permission", rs.getString("permission_code"),
                    "granted", rs.getBoolean("granted")
                )).list();
            Set<String> effective = new LinkedHashSet<>(jdbc.sql("""
                select distinct rp.permission_code
                from role_permissions rp
                where rp.role_code in (:roles)
                """).param("roles", roles.isEmpty() ? List.of("staff") : roles).query(String.class).list());
            for (Map<String, Object> ov : overrides) {
                String perm = String.valueOf(ov.get("permission"));
                if (Boolean.TRUE.equals(ov.get("granted"))) effective.add(perm);
                else effective.remove(perm);
            }
            member.put("roles", roles);
            member.put("primaryRole", highestRole(roles));
            member.put("permissionOverrides", overrides);
            member.put("effectivePermissions", List.copyOf(effective));
        }

        List<Map<String, Object>> permissionCatalog = jdbc.sql("""
            select distinct permission_code,description from role_permissions order by permission_code
            """).query((rs, rowNum) -> Maps.of("code", rs.getString("permission_code"), "description", rs.getString("description"))).list();

        return Maps.of("items", staff, "total", staff.size(), "permissionCatalog", permissionCatalog);
    }

    @Transactional
    public Map<String, Object> inviteOrCreate(InviteStaffCommand command, AuthPrincipal actor, String correlationId) {
        String email = command.email().trim().toLowerCase(Locale.ROOT);
        String primaryRole = command.role().trim().toLowerCase(Locale.ROOT);
        if (!BACKOFFICE_ROLES.contains(primaryRole)) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "ROLE_INVALID", "Vai trò nhân viên không hợp lệ.");
        }

        ExistingUser existing = jdbc.sql("select id,status,password_hash from users where lower(email)=:email")
            .param("email", email)
            .query((rs, rowNum) -> new ExistingUser(rs.getString("id"), rs.getString("status"), rs.getString("password_hash")))
            .optional()
            .orElse(null);

        String userId;
        String rawInviteToken = null;
        if (existing != null) {
            userId = existing.id();
            boolean alreadyStaff = jdbc.sql("""
                select count(*) from user_roles ur join roles r on r.id=ur.role_id
                where ur.user_id=:id and r.code in ('staff','manager','admin')
                """).param("id", userId).query(Long.class).single() > 0;
            if (alreadyStaff) {
                throw new ApiException(HttpStatus.CONFLICT, "STAFF_EXISTS", "Tài khoản nhân viên với email này đã tồn tại.");
            }
        } else {
            userId = UUID.randomUUID().toString();
            String passwordHash = command.initialPassword() != null && !command.initialPassword().isBlank()
                ? passwordEncoder.encode(command.initialPassword())
                : null;
            jdbc.sql("""
                insert into users(id,email,password_hash,full_name,phone,status,email_verified_at,invited_by)
                values(:id,:email,:password,:fullName,:phone,'active',now(),:invitedBy)
                """)
                .params(Maps.of(
                    "id", userId,
                    "email", email,
                    "password", passwordHash,
                    "fullName", command.fullName().trim(),
                    "phone", command.phone() == null ? null : command.phone().trim(),
                    "invitedBy", actor == null ? null : actor.id()
                ))
                .update();
        }

        Set<String> rolesToAssign = expandRoles(primaryRole);
        jdbc.sql("""
            insert into user_roles(user_id,role_id)
            select :userId,id from roles where code in (:roles)
            on conflict do nothing
            """)
            .param("userId", userId)
            .param("roles", rolesToAssign)
            .update();

        applyPermissionOverrides(userId, command.permissions(), actor);

        if (existing == null && (command.initialPassword() == null || command.initialPassword().isBlank())) {
            rawInviteToken = jwtService.randomRefreshToken();
            Instant expiresAt = Instant.now().plus(INVITE_TTL);
            jdbc.sql("""
                insert into auth_tokens(id,user_id,type,token_hash,expires_at)
                values(:id,:userId,'password_reset',:hash,:expiresAt)
                """)
                .params(Maps.of(
                    "id", UUID.randomUUID().toString(),
                    "userId", userId,
                    "hash", jwtService.hash(rawInviteToken),
                    "expiresAt", Timestamp.from(expiresAt)
                ))
                .update();
            emails.sendStaffInvite(email, command.fullName().trim(), roleDisplay(primaryRole), rawInviteToken, expiresAt);
        }

        writeAudit(actor, "staff.create", userId, null, Maps.of(
            "email", email,
            "role", primaryRole,
            "roles", rolesToAssign,
            "permissions", command.permissions() == null ? List.of() : command.permissions()
        ), correlationId);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", userId);
        result.put("email", email);
        result.put("fullName", command.fullName().trim());
        result.put("primaryRole", primaryRole);
        result.put("inviteSent", rawInviteToken != null);
        if ("local".equalsIgnoreCase(properties.environment()) && rawInviteToken != null) {
            result.put("developmentInviteToken", rawInviteToken);
        }
        return result;
    }

    @Transactional
    public Map<String, Object> updateRoles(String targetUserId, UpdateRolesCommand command, AuthPrincipal actor, String correlationId) {
        String primaryRole = command.role().trim().toLowerCase(Locale.ROOT);
        if (!BACKOFFICE_ROLES.contains(primaryRole)) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "ROLE_INVALID", "Vai trò không hợp lệ.");
        }
        if (actor != null && actor.id().equals(targetUserId) && !"admin".equals(primaryRole)) {
            throw new ApiException(HttpStatus.CONFLICT, "CANNOT_DEMOTE_SELF", "Không thể tự hạ quyền quản trị viên của chính mình.");
        }
        UserSnapshot target = loadUser(targetUserId);
        List<String> currentRoles = jdbc.sql("select r.code from roles r join user_roles ur on ur.role_id=r.id where ur.user_id=:id")
            .param("id", targetUserId).query(String.class).list();
        if (currentRoles.contains("admin") && !"admin".equals(primaryRole) && activeAdminCount() <= 1) {
            throw new ApiException(HttpStatus.CONFLICT, "LAST_ADMIN_PROTECTED", "Phải giữ lại ít nhất một quản trị viên đang hoạt động.");
        }

        jdbc.sql("""
            delete from user_roles
            where user_id=:userId
              and role_id in (select id from roles where code in ('staff','manager','admin'))
            """).param("userId", targetUserId).update();
        Set<String> nextRoles = expandRoles(primaryRole);
        jdbc.sql("""
            insert into user_roles(user_id,role_id)
            select :userId,id from roles where code in (:roles)
            on conflict do nothing
            """).param("userId", targetUserId).param("roles", nextRoles).update();

        jdbc.sql("delete from user_permissions where user_id=:userId").param("userId", targetUserId).update();
        applyPermissionOverrides(targetUserId, command.permissions(), actor);

        jdbc.sql("update users set token_version=token_version+1,updated_at=now() where id=:id").param("id", targetUserId).update();
        jdbc.sql("update refresh_tokens set revoked_at=now() where user_id=:id and revoked_at is null").param("id", targetUserId).update();

        writeAudit(actor, "staff.roles.update", targetUserId, Maps.of("roles", currentRoles), Maps.of(
            "role", primaryRole,
            "roles", nextRoles,
            "permissions", command.permissions() == null ? List.of() : command.permissions(),
            "reason", command.reason()
        ), correlationId);

        return Maps.of("id", targetUserId, "email", target.email(), "primaryRole", primaryRole, "roles", nextRoles);
    }

    @Transactional
    public Map<String, Object> changeStatus(String targetUserId, String nextStatusRaw, String reason, AuthPrincipal actor, String correlationId) {
        String nextStatus = nextStatusRaw.trim().toLowerCase(Locale.ROOT);
        if (!Set.of("active", "locked", "disabled").contains(nextStatus)) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "STATUS_INVALID", "Trạng thái nhân sự không hợp lệ.");
        }
        if (actor != null && actor.id().equals(targetUserId) && !"active".equals(nextStatus)) {
            throw new ApiException(HttpStatus.CONFLICT, "CANNOT_DISABLE_SELF", "Không thể tự khóa hoặc vô hiệu hóa tài khoản của chính mình.");
        }
        UserSnapshot target = loadUser(targetUserId);
        List<String> roles = jdbc.sql("select r.code from roles r join user_roles ur on ur.role_id=r.id where ur.user_id=:id")
            .param("id", targetUserId).query(String.class).list();
        if (roles.contains("admin") && !"active".equals(nextStatus) && "active".equals(target.status()) && activeAdminCount() <= 1) {
            throw new ApiException(HttpStatus.CONFLICT, "LAST_ADMIN_PROTECTED", "Không thể khóa quản trị viên hoạt động cuối cùng.");
        }

        String trimmedReason = reason == null || reason.isBlank() ? null : reason.trim();
        jdbc.sql("""
            update users
            set status=:status,
                locked_until=case when :status='locked' then now()+interval '3650 days' else null end,
                disabled_reason=case when :status='active' then null else :reason end,
                token_version=token_version+1,
                updated_at=now()
            where id=:id
            """)
            .params(Maps.of("id", targetUserId, "status", nextStatus, "reason", trimmedReason))
            .update();

        if (!"active".equals(nextStatus)) {
            jdbc.sql("update refresh_tokens set revoked_at=now() where user_id=:id and revoked_at is null")
                .param("id", targetUserId).update();
        }

        writeAudit(actor, "staff.status.change", targetUserId, Maps.of("status", target.status()), Maps.of("status", nextStatus, "reason", trimmedReason), correlationId);
        return Maps.of("id", targetUserId, "status", nextStatus, "reason", trimmedReason);
    }

    public Map<String, Object> auditLogs(String entityType, String entityId, String action, String search, int page, int size) {
        int safePage = Math.max(page, 1);
        int safeSize = Math.min(Math.max(size, 1), 100);
        int offset = (safePage - 1) * safeSize;
        String eType = blankToNull(entityType);
        String eId = blankToNull(entityId);
        String act = blankToNull(action);
        String pattern = search == null || search.isBlank() ? null : "%" + search.trim().toLowerCase(Locale.ROOT) + "%";

        long total = jdbc.sql("""
            select count(*) from audit_logs a
            left join users u on u.id=a.actor_user_id
            where (cast(:entityType as text) is null or a.entity_type=cast(:entityType as text))
              and (cast(:entityId as text) is null or a.entity_id=cast(:entityId as text))
              and (cast(:action as text) is null or a.action like cast(:action as text) || '%')
              and (cast(:pattern as text) is null or lower(a.action) like cast(:pattern as text) or lower(coalesce(a.entity_id,'')) like cast(:pattern as text) or lower(coalesce(u.email,'')) like cast(:pattern as text))
            """)
            .params(Maps.of("entityType", eType, "entityId", eId, "action", act, "pattern", pattern))
            .query(Long.class).single();

        List<Map<String, Object>> items = jdbc.sql("""
            select a.id,a.actor_user_id,coalesce(u.email,'Hệ thống') actor_email,coalesce(u.full_name,u.email,'Hệ thống') actor_name,
              a.action,a.entity_type,a.entity_id,a.before_json,a.after_json,a.correlation_id,a.created_at
            from audit_logs a
            left join users u on u.id=a.actor_user_id
            where (cast(:entityType as text) is null or a.entity_type=cast(:entityType as text))
              and (cast(:entityId as text) is null or a.entity_id=cast(:entityId as text))
              and (cast(:action as text) is null or a.action like cast(:action as text) || '%')
              and (cast(:pattern as text) is null or lower(a.action) like cast(:pattern as text) or lower(coalesce(a.entity_id,'')) like cast(:pattern as text) or lower(coalesce(u.email,'')) like cast(:pattern as text))
            order by a.created_at desc
            limit :limit offset :offset
            """)
            .params(Maps.of("entityType", eType, "entityId", eId, "action", act, "pattern", pattern, "limit", safeSize, "offset", offset))
            .query((rs, rowNum) -> Maps.of(
                "id", rs.getString("id"),
                "actorUserId", rs.getString("actor_user_id"),
                "actorEmail", rs.getString("actor_email"),
                "actorName", rs.getString("actor_name"),
                "action", rs.getString("action"),
                "entityType", rs.getString("entity_type"),
                "entityId", rs.getString("entity_id"),
                "beforeJson", rs.getString("before_json"),
                "afterJson", rs.getString("after_json"),
                "correlationId", rs.getString("correlation_id"),
                "createdAt", rs.getTimestamp("created_at").toInstant().toString()
            ))
            .list();

        return Maps.of("items", items, "total", total, "page", safePage, "size", safeSize, "hasMore", offset + items.size() < total);
    }

    private void applyPermissionOverrides(String userId, List<String> requestedPermissions, AuthPrincipal actor) {
        if (requestedPermissions == null) return;
        Set<String> valid = new LinkedHashSet<>(jdbc.sql("select distinct permission_code from role_permissions").query(String.class).list());
        for (String perm : requestedPermissions) {
            if (perm == null || perm.isBlank()) continue;
            String code = perm.trim();
            if (!valid.contains(code)) {
                throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "PERMISSION_INVALID", "Quyền không hợp lệ: " + code);
            }
            jdbc.sql("""
                insert into user_permissions(user_id,permission_code,granted,granted_by)
                values(:userId,:perm,true,:actor)
                on conflict(user_id,permission_code) do update set granted=true,granted_by=:actor,updated_at=now()
                """)
                .params(Maps.of("userId", userId, "perm", code, "actor", actor == null ? null : actor.id()))
                .update();
        }
    }

    private Set<String> expandRoles(String primaryRole) {
        return switch (primaryRole) {
            case "admin" -> Set.of("staff", "manager", "admin");
            case "manager" -> Set.of("staff", "manager");
            default -> Set.of("staff");
        };
    }

    private String highestRole(List<String> roles) {
        if (roles.contains("admin")) return "admin";
        if (roles.contains("manager")) return "manager";
        if (roles.contains("staff")) return "staff";
        return "customer";
    }

    private String roleDisplay(String role) {
        return switch (role) {
            case "admin" -> "Quản trị viên (Admin)";
            case "manager" -> "Quản lý (Manager)";
            default -> "Nhân viên (Staff)";
        };
    }

    private long activeAdminCount() {
        return jdbc.sql("""
            select count(distinct u.id)
            from users u
            join user_roles ur on ur.user_id=u.id
            join roles r on r.id=ur.role_id
            where r.code='admin' and u.status='active'
            """).query(Long.class).single();
    }

    private UserSnapshot loadUser(String id) {
        return jdbc.sql("select id,email,status from users where id=:id")
            .param("id", id)
            .query((rs, rowNum) -> new UserSnapshot(rs.getString("id"), rs.getString("email"), rs.getString("status")))
            .optional()
            .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "STAFF_NOT_FOUND", "Không tìm thấy nhân viên."));
    }

    private void writeAudit(AuthPrincipal actor, String action, String entityId, Object before, Object after, String correlationId) {
        jdbc.sql("""
            insert into audit_logs(id,actor_user_id,action,entity_type,entity_id,before_json,after_json,correlation_id)
            values(:id,:actor,:action,'staff',:entityId,cast(:before as jsonb),cast(:after as jsonb),:correlationId)
            """)
            .params(Maps.of(
                "id", UUID.randomUUID().toString(),
                "actor", actor == null ? null : actor.id(),
                "action", action,
                "entityId", entityId,
                "before", before == null ? null : toJson(before),
                "after", toJson(after),
                "correlationId", correlationId == null || correlationId.isBlank() ? UUID.randomUUID().toString() : correlationId
            ))
            .update();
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

    public record InviteStaffCommand(String email, String fullName, String phone, String role, List<String> permissions, String initialPassword) {}
    public record UpdateRolesCommand(String role, List<String> permissions, String reason) {}
    private record ExistingUser(String id, String status, String passwordHash) {}
    private record UserSnapshot(String id, String email, String status) {}
}
