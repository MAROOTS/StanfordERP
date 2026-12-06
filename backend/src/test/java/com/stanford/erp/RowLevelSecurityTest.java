package com.stanford.erp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** Queries here are deliberately UNFILTERED: only the database is allowed to enforce isolation. */
class RowLevelSecurityTest extends AbstractPostgresTest {

    @Autowired
    JdbcTemplate jdbc;

    UUID tenantA;
    UUID tenantB;
    UUID userA;   // member of tenant A and tenant B
    UUID userB;   // member of tenant B only

    @BeforeEach
    void setUp() {
        tenantA = newTenant();
        tenantB = newTenant();
        userA = newUser();
        userB = newUser();
        asContext(null, tenantA, () -> {
            addMembership(tenantA, userA);
            addRole(tenantA, "admin-a");
            addRole(tenantA, "viewer-a");
            return null;
        });
        asContext(null, tenantB, () -> {
            addMembership(tenantB, userB);
            addMembership(tenantB, userA);
            addRole(tenantB, "admin-b");
            return null;
        });
    }

    @Test
    void noContextSeesNothingAndCannotWrite() {
        assertThat(jdbc.queryForObject("select count(*) from identity.roles", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from identity.tenant_memberships", Integer.class)).isZero();
        assertThatThrownBy(() -> jdbc.update(
                "insert into identity.roles (tenant_id, name) values (?, 'x')", tenantA))
                .satisfies(error -> assertPostgresCauseContains(error, "row-level security"));
    }

    @Test
    void tenantContextSeesOnlyItsOwnRows() {
        List<UUID> seen = visibleRoleTenants(null, tenantA);
        assertThat(seen).hasSize(2).containsOnly(tenantA);
    }

    @Test
    void cannotWriteIntoAnotherTenant() {
        assertThatThrownBy(() -> asContext(null, tenantA, () -> jdbc.update(
                "insert into identity.roles (tenant_id, name) values (?, 'evil')", tenantB)))
                .satisfies(error -> assertPostgresCauseContains(error, "row-level security"));
    }

    @Test
    void cannotUpdateOrDeleteAnotherTenantsRows() {
        int updated = asContext(null, tenantA, () -> jdbc.update(
                "update identity.roles set description = 'hacked' where tenant_id = ?", tenantB));
        int deleted = asContext(null, tenantA, () -> jdbc.update(
                "delete from identity.roles where tenant_id = ?", tenantB));
        assertThat(updated).isZero();
        assertThat(deleted).isZero();

        List<String> names = asContext(null, tenantB, () -> jdbc.queryForList(
                "select name from identity.roles where description is null", String.class));
        assertThat(names).containsExactly("admin-b");
    }

    @Test
    void userContextSeesOnlyOwnMembershipsAndNoBusinessRows() {
        List<UUID> members = asContext(userA, null, () -> jdbc.queryForList(
                "select user_id from identity.tenant_memberships", UUID.class));
        assertThat(members).hasSize(2).containsOnly(userA);

        assertThat(visibleRoleTenants(userA, null)).isEmpty();
    }

    @Test
    void poolNeverLeaksContextBetweenTransactions() {
        for (int i = 0; i < 40; i++) {
            assertThat(visibleRoleTenants(null, tenantA)).hasSize(2);
            assertThat(jdbc.queryForObject("select count(*) from identity.roles", Integer.class)).isZero();
            assertThat(visibleRoleTenants(null, tenantB)).hasSize(1);
        }
    }

    @Test
    void concurrentRequestsNeverSeeEachOthersTenant() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(16);
        try {
            List<Future<Boolean>> results = new ArrayList<>();
            for (int i = 0; i < 200; i++) {
                final UUID expected = (i % 2 == 0) ? tenantA : tenantB;
                results.add(pool.submit(() -> {
                    List<UUID> seen = visibleRoleTenants(null, expected);
                    return !seen.isEmpty() && seen.stream().allMatch(expected::equals);
                }));
            }
            for (Future<Boolean> f : results) {
                assertThat(f.get()).isTrue();
            }
        } finally {
            pool.shutdown();
        }
    }

    private List<UUID> visibleRoleTenants(UUID user, UUID tenant) {
        return asContext(user, tenant, () -> jdbc.queryForList("select tenant_id from identity.roles", UUID.class));
    }

    private UUID newTenant() {
        String slug = "t-" + UUID.randomUUID().toString().substring(0, 8);
        return jdbc.queryForObject(
                "insert into platform.tenants (slug, name) values (?, ?) returning id", UUID.class, slug, slug);
    }

    private UUID newUser() {
        return jdbc.queryForObject(
                "insert into identity.users (email, display_name) values (?, 'T') returning id",
                UUID.class, "u-" + UUID.randomUUID() + "@example.com");
    }

    private void addMembership(UUID tenant, UUID user) {
        jdbc.update("insert into identity.tenant_memberships (tenant_id, user_id) values (?, ?)", tenant, user);
    }

    private void addRole(UUID tenant, String name) {
        jdbc.update("insert into identity.roles (tenant_id, name) values (?, ?)", tenant, name);
    }
}
