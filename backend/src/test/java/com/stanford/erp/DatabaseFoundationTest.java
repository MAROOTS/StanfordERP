package com.stanford.erp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

class DatabaseFoundationTest extends AbstractPostgresTest {

    @Autowired
    JdbcTemplate jdbc;

    @Test
    void appRoleIsNotPrivileged() {
        Map<String, Object> role = jdbc.queryForMap(
                "select rolsuper, rolbypassrls from pg_roles where rolname = current_user");
        assertThat(jdbc.queryForObject("select current_user", String.class)).isEqualTo("stanford_app");
        assertThat(role.get("rolsuper")).isEqualTo(false);
        assertThat(role.get("rolbypassrls")).isEqualTo(false);
    }

    @Test
    void appRoleCannotRunDdl() {
        assertThatThrownBy(() -> jdbc.execute("create table platform.hack (id int)"))
                .isInstanceOf(DataAccessException.class)
                .satisfies(error -> assertPostgresCauseContains(error, "permission denied"));
    }

    @Test
    void loginEventsAreAppendOnly() {
        assertThatCode(() -> jdbc.update(
                "insert into identity.login_events (event_type, success) values ('LOGIN', false)"))
                .doesNotThrowAnyException();
        assertThatThrownBy(() -> jdbc.update("update identity.login_events set success = true"))
                .satisfies(error -> assertPostgresCauseContains(error, "permission denied"));
        assertThatThrownBy(() -> jdbc.update("delete from identity.login_events"))
                .satisfies(error -> assertPostgresCauseContains(error, "permission denied"));
    }

    @Test
    void permissionCatalogueIsReadOnlyForApp() {
        assertThatThrownBy(() -> jdbc.update(
                "insert into identity.permissions (code, module, description) values ('x.y.z','x','x')"))
                .satisfies(error -> assertPostgresCauseContains(error, "permission denied"));
    }

    /** Safety net: any future table with a tenant_id column must have FORCED RLS, or this test fails. */
    @Test
    void everyTenantOwnedTableHasForcedRls() {
        List<String> unprotected = jdbc.queryForList("""
                select n.nspname || '.' || k.relname
                from pg_attribute a
                join pg_class k on k.oid = a.attrelid
                join pg_namespace n on n.oid = k.relnamespace
                where a.attname = 'tenant_id' and not a.attisdropped and k.relkind = 'r'
                and n.nspname in ('identity', 'platform', 'organization', 'inventory','procurement')
                  and not (k.relrowsecurity and k.relforcerowsecurity)
                """, String.class);
        // login_events.tenant_id is a nullable audit reference, deliberately not RLS-protected.
        assertThat(unprotected).containsExactlyInAnyOrder("identity.login_events");
    }

    @Test
    void compositeForeignKeyBlocksCrossTenantRoleAssignment() {
        UUID tenantA = newTenant();
        UUID tenantB = newTenant();
        UUID user = jdbc.queryForObject(
                "insert into identity.users (email, display_name) values (?, 'Test') returning id",
                UUID.class, "u-" + UUID.randomUUID() + "@example.com");

        UUID membershipA = asContext(null, tenantA, () -> jdbc.queryForObject(
                "insert into identity.tenant_memberships (tenant_id, user_id) values (?, ?) returning id",
                UUID.class, tenantA, user));
        UUID roleA = asContext(null, tenantA, () -> newRole(tenantA));
        UUID roleB = asContext(null, tenantB, () -> newRole(tenantB));

        // same tenant: allowed
        assertThatCode(() -> asContext(null, tenantA, () -> jdbc.update(
                "insert into identity.membership_roles (tenant_id, membership_id, role_id) values (?,?,?)",
                tenantA, membershipA, roleA))).doesNotThrowAnyException();

        // tenant A context passes RLS, but the composite FK still rejects another tenant's role
        assertThatThrownBy(() -> asContext(null, tenantA, () -> jdbc.update(
                "insert into identity.membership_roles (tenant_id, membership_id, role_id) values (?,?,?)",
                tenantA, membershipA, roleB))).isInstanceOf(DataIntegrityViolationException.class);
    }

    private UUID newTenant() {
        String slug = "t-" + UUID.randomUUID().toString().substring(0, 8);
        return jdbc.queryForObject(
                "insert into platform.tenants (slug, name) values (?, ?) returning id",
                UUID.class, slug, slug);
    }

    private UUID newRole(UUID tenantId) {
        return jdbc.queryForObject(
                "insert into identity.roles (tenant_id, name) values (?, ?) returning id",
                UUID.class, tenantId, "role-" + UUID.randomUUID());
    }
}
