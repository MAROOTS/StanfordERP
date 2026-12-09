package com.stanford.erp;

import static org.assertj.core.api.Assertions.assertThat;

import com.stanford.erp.identity.SystemRoleSync;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

class SystemRoleSyncTest extends AbstractPostgresTest {

    @Autowired JdbcTemplate jdbc;
    @Autowired SystemRoleSync sync;

    @Test
    void tenantAdminRolesReceiveEveryPermissionAndNothingElseIsTouched() {
        String slug = "t-" + UUID.randomUUID().toString().substring(0, 8);
        UUID tenant = jdbc.queryForObject("insert into platform.tenants (slug, name) values (?, ?) returning id",
                UUID.class, slug, slug);
        asContext(null, tenant, () -> {
            jdbc.update("insert into identity.roles (tenant_id, name, is_system) values (?, 'Tenant Admin', true)", tenant);
            jdbc.update("insert into identity.roles (tenant_id, name, is_system) values (?, 'Clerks', false)", tenant);
            jdbc.update("insert into identity.roles (tenant_id, name, is_system) values (?, 'Platform Thing', true)", tenant);
            return null;
        });
        int catalogue = jdbc.queryForObject("select count(*) from identity.permissions", Integer.class);

        assertThat(sync.syncAll()).isGreaterThanOrEqualTo(catalogue);

        int adminPerms = asContext(null, tenant, () -> jdbc.queryForObject(
                "select count(*) from identity.role_permissions rp join identity.roles r on r.id = rp.role_id "
                        + "where r.name = 'Tenant Admin'", Integer.class));
        int otherPerms = asContext(null, tenant, () -> jdbc.queryForObject(
                "select count(*) from identity.role_permissions rp join identity.roles r on r.id = rp.role_id "
                        + "where r.name <> 'Tenant Admin'", Integer.class));
        assertThat(adminPerms).isEqualTo(catalogue);
        assertThat(otherPerms).isZero();

        assertThat(sync.syncAll()).isZero();   // idempotent
    }
}