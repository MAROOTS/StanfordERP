package com.stanford.erp.identity;

import com.stanford.erp.identity.AccessDtos.PermissionView;
import com.stanford.erp.identity.AccessDtos.RoleRef;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

/** Every query takes the tenant explicitly (belt and braces); RLS enforces isolation regardless. */
@Repository
public class AccessRepository {

    public record RoleRow(UUID id, String name, String description, boolean system) {}
    public record MembershipRow(UUID id, UUID userId, String status) {}
    public record UserRow(UUID id, String displayName) {}
    public record MemberRow(UUID membershipId, UUID userId, String email, String displayName, String status) {}

    private static final RowMapper<RoleRow> ROLE = (rs, i) -> new RoleRow(
            rs.getObject("id", UUID.class), rs.getString("name"), rs.getString("description"),
            rs.getBoolean("is_system"));

    private static final RowMapper<MembershipRow> MEMBERSHIP = (rs, i) -> new MembershipRow(
            rs.getObject("id", UUID.class), rs.getObject("user_id", UUID.class), rs.getString("status"));

    private static final String MEMBER_SELECT = """
            select m.id as membership_id, m.status, u.id as user_id, u.email, u.display_name
            from identity.tenant_memberships m
            join identity.users u on u.id = m.user_id
            where m.tenant_id = ? and m.status <> 'REMOVED'
            """;

    private static final RowMapper<MemberRow> MEMBER = (rs, i) -> new MemberRow(
            rs.getObject("membership_id", UUID.class), rs.getObject("user_id", UUID.class),
            rs.getString("email"), rs.getString("display_name"), rs.getString("status"));

    private final JdbcTemplate jdbc;

    public AccessRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private static String marks(int n) {
        return String.join(", ", Collections.nCopies(n, "?"));
    }

    private static Object[] args(UUID first, Collection<UUID> rest) {
        List<Object> all = new ArrayList<>();
        all.add(first);
        all.addAll(rest);
        return all.toArray();
    }

    // ---- permission catalogue ----

    public List<PermissionView> catalogue() {
        return jdbc.query("select code, module, description from identity.permissions order by module, code",
                (rs, i) -> new PermissionView(rs.getString("code"), rs.getString("module"),
                        rs.getString("description")));
    }

    // ---- roles ----

    public List<RoleRow> listRoles(UUID tenantId) {
        return jdbc.query("select id, name, description, is_system from identity.roles "
                + "where tenant_id = ? order by lower(name)", ROLE, tenantId);
    }

    public Optional<RoleRow> findRole(UUID tenantId, UUID id) {
        return jdbc.query("select id, name, description, is_system from identity.roles "
                + "where tenant_id = ? and id = ?", ROLE, tenantId, id).stream().findFirst();
    }

    public Map<UUID, List<String>> permissionsByRole(UUID tenantId) {
        Map<UUID, List<String>> out = new HashMap<>();
        jdbc.query("select role_id, permission_code from identity.role_permissions "
                        + "where tenant_id = ? order by permission_code",
                (RowCallbackHandler) rs -> out
                        .computeIfAbsent(rs.getObject("role_id", UUID.class), k -> new ArrayList<>())
                        .add(rs.getString("permission_code")),
                tenantId);
        return out;
    }

    public Set<String> permissionsOfRole(UUID tenantId, UUID roleId) {
        return new TreeSet<>(jdbc.queryForList("select permission_code from identity.role_permissions "
                + "where tenant_id = ? and role_id = ?", String.class, tenantId, roleId));
    }

    public Map<UUID, Integer> memberCountsByRole(UUID tenantId) {
        Map<UUID, Integer> out = new HashMap<>();
        jdbc.query("""
                        select mr.role_id, count(*) as n
                        from identity.membership_roles mr
                        join identity.tenant_memberships m on m.id = mr.membership_id and m.tenant_id = mr.tenant_id
                        where mr.tenant_id = ? and m.status <> 'REMOVED'
                        group by mr.role_id
                        """,
                (RowCallbackHandler) rs -> out.put(rs.getObject("role_id", UUID.class), rs.getInt("n")),
                tenantId);
        return out;
    }

    public int countAssignments(UUID tenantId, UUID roleId) {
        Integer n = jdbc.queryForObject("select count(*) from identity.membership_roles "
                + "where tenant_id = ? and role_id = ?", Integer.class, tenantId, roleId);
        return n == null ? 0 : n;
    }

    public UUID insertRole(UUID tenantId, String name, String description) {
        return jdbc.queryForObject("insert into identity.roles (tenant_id, name, description) "
                + "values (?, ?, ?) returning id", UUID.class, tenantId, name, description);
    }

    public void updateRole(UUID tenantId, UUID id, String name, String description) {
        jdbc.update("update identity.roles set name = ?, description = ?, updated_at = now(), version = version + 1 "
                + "where tenant_id = ? and id = ?", name, description, tenantId, id);
    }

    public void replaceRolePermissions(UUID tenantId, UUID roleId, Collection<String> codes) {
        jdbc.update("delete from identity.role_permissions where tenant_id = ? and role_id = ?", tenantId, roleId);
        jdbc.batchUpdate("insert into identity.role_permissions (tenant_id, role_id, permission_code) values (?, ?, ?)",
                codes, 100, (ps, code) -> {
                    ps.setObject(1, tenantId);
                    ps.setObject(2, roleId);
                    ps.setString(3, code);
                });
    }

    public void deleteRole(UUID tenantId, UUID id) {
        jdbc.update("delete from identity.roles where tenant_id = ? and id = ?", tenantId, id);
    }

    public Map<UUID, String> rolesByIds(UUID tenantId, Collection<UUID> ids) {
        if (ids.isEmpty()) {
            return Map.of();
        }
        Map<UUID, String> out = new LinkedHashMap<>();
        jdbc.query("select id, name from identity.roles where tenant_id = ? and id in (" + marks(ids.size()) + ")",
                (RowCallbackHandler) rs -> out.put(rs.getObject("id", UUID.class), rs.getString("name")),
                args(tenantId, ids));
        return out;
    }

    public Set<String> permissionsOfRoles(UUID tenantId, Collection<UUID> roleIds) {
        if (roleIds.isEmpty()) {
            return Set.of();
        }
        return new TreeSet<>(jdbc.queryForList("select distinct permission_code from identity.role_permissions "
                        + "where tenant_id = ? and role_id in (" + marks(roleIds.size()) + ")",
                String.class, args(tenantId, roleIds)));
    }

    // ---- members ----

    public List<MemberRow> listMembers(UUID tenantId) {
        return jdbc.query(MEMBER_SELECT + " order by lower(u.display_name)", MEMBER, tenantId);
    }

    public Optional<MemberRow> findMember(UUID tenantId, UUID membershipId) {
        return jdbc.query(MEMBER_SELECT + " and m.id = ?", MEMBER, tenantId, membershipId).stream().findFirst();
    }

    public Map<UUID, List<RoleRef>> memberRoles(UUID tenantId) {
        Map<UUID, List<RoleRef>> out = new HashMap<>();
        jdbc.query("""
                        select mr.membership_id, r.id, r.name
                        from identity.membership_roles mr
                        join identity.roles r on r.id = mr.role_id and r.tenant_id = mr.tenant_id
                        where mr.tenant_id = ? order by r.name
                        """,
                (RowCallbackHandler) rs -> out
                        .computeIfAbsent(rs.getObject("membership_id", UUID.class), k -> new ArrayList<>())
                        .add(new RoleRef(rs.getObject("id", UUID.class), rs.getString("name"))),
                tenantId);
        return out;
    }

    public List<RoleRef> rolesOfMembership(UUID tenantId, UUID membershipId) {
        return jdbc.query("""
                select r.id, r.name
                from identity.membership_roles mr
                join identity.roles r on r.id = mr.role_id and r.tenant_id = mr.tenant_id
                where mr.tenant_id = ? and mr.membership_id = ? order by r.name
                """, (rs, i) -> new RoleRef(rs.getObject("id", UUID.class), rs.getString("name")),
                tenantId, membershipId);
    }

    public Optional<UserRow> findActiveUserByEmail(String email) {
        return jdbc.query("select id, display_name from identity.users where lower(email) = lower(?) "
                                + "and status = 'ACTIVE'",
                        (rs, i) -> new UserRow(rs.getObject("id", UUID.class), rs.getString("display_name")), email)
                .stream().findFirst();
    }

    public Optional<MembershipRow> findMembershipByUser(UUID tenantId, UUID userId) {
        return jdbc.query("select id, user_id, status from identity.tenant_memberships "
                + "where tenant_id = ? and user_id = ?", MEMBERSHIP, tenantId, userId).stream().findFirst();
    }

    public Optional<MembershipRow> findMembership(UUID tenantId, UUID id) {
        return jdbc.query("select id, user_id, status from identity.tenant_memberships "
                + "where tenant_id = ? and id = ?", MEMBERSHIP, tenantId, id).stream().findFirst();
    }

    public UUID insertMembership(UUID tenantId, UUID userId) {
        return jdbc.queryForObject("insert into identity.tenant_memberships (tenant_id, user_id) "
                + "values (?, ?) returning id", UUID.class, tenantId, userId);
    }

    public void setMembershipStatus(UUID tenantId, UUID id, String status) {
        jdbc.update("update identity.tenant_memberships set status = ?, updated_at = now(), version = version + 1 "
                + "where tenant_id = ? and id = ?", status, tenantId, id);
    }

    public void replaceMemberRoles(UUID tenantId, UUID membershipId, Collection<UUID> roleIds) {
        jdbc.update("delete from identity.membership_roles where tenant_id = ? and membership_id = ?",
                tenantId, membershipId);
        jdbc.batchUpdate("insert into identity.membership_roles (tenant_id, membership_id, role_id) values (?, ?, ?)",
                roleIds, 100, (ps, roleId) -> {
                    ps.setObject(1, tenantId);
                    ps.setObject(2, membershipId);
                    ps.setObject(3, roleId);
                });
    }

    public UUID insertSystemRole(UUID tenantId, String name, String description) {
        return jdbc.queryForObject("insert into identity.roles (tenant_id, name, description, is_system) "
                + "values (?, ?, ?, true) returning id", UUID.class, tenantId, name, description);
    }

    public Set<String> permissionsOfMembership(UUID tenantId, UUID membershipId) {
        return new TreeSet<>(jdbc.queryForList("""
                select distinct rp.permission_code
                from identity.membership_roles mr
                join identity.role_permissions rp on rp.tenant_id = mr.tenant_id and rp.role_id = mr.role_id
                where mr.tenant_id = ? and mr.membership_id = ?
                """, String.class, tenantId, membershipId));
    }

    /** Active members of active accounts who hold the permission through at least one role. */
    public int countActiveHolders(UUID tenantId, String permissionCode) {
        Integer n = jdbc.queryForObject("""
                select count(*) from identity.tenant_memberships m
                where m.tenant_id = ? and m.status = 'ACTIVE'
                  and exists (select 1 from identity.users u where u.id = m.user_id and u.status = 'ACTIVE')
                  and exists (
                    select 1 from identity.membership_roles mr
                    join identity.role_permissions rp on rp.tenant_id = mr.tenant_id and rp.role_id = mr.role_id
                    where mr.membership_id = m.id and rp.permission_code = ?)
                """, Integer.class, tenantId, permissionCode);
        return n == null ? 0 : n;
    }
}