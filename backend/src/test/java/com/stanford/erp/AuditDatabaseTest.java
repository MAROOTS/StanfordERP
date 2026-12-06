package com.stanford.erp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

class AuditDatabaseTest extends AbstractPostgresTest {

    @Autowired
    JdbcTemplate jdbc;

    @Test
    void auditTrailIsAppendOnly() {
        UUID tenant = newTenant();
        asContext(null, tenant, () -> insertEvent(tenant));

        assertThatThrownBy(() -> asContext(null, tenant, () ->
                jdbc.update("update platform.audit_events set action = 'tampered'")))
                .satisfies(error -> assertPostgresCauseContains(error, "permission denied"));
        assertThatThrownBy(() -> asContext(null, tenant, () ->
                jdbc.update("delete from platform.audit_events")))
                .satisfies(error -> assertPostgresCauseContains(error, "permission denied"));
    }

    @Test
    void cannotWriteAnEventForAnotherTenant() {
        UUID tenantA = newTenant();
        UUID tenantB = newTenant();
        assertThatThrownBy(() -> asContext(null, tenantA, () -> insertEvent(tenantB)))
                .satisfies(error -> assertPostgresCauseContains(error, "row-level security"));
    }

    @Test
    void eventsAreVisibleOnlyToTheirOwnTenant() {
        UUID tenantA = newTenant();
        UUID tenantB = newTenant();
        asContext(null, tenantA, () -> insertEvent(tenantA));

        int seenByA = asContext(null, tenantA, () ->
                jdbc.queryForObject("select count(*) from platform.audit_events", Integer.class));
        int seenByB = asContext(null, tenantB, () ->
                jdbc.queryForObject("select count(*) from platform.audit_events", Integer.class));
        int seenWithoutContext = jdbc.queryForObject("select count(*) from platform.audit_events", Integer.class);

        assertThat(seenByA).isEqualTo(1);
        assertThat(seenByB).isZero();
        assertThat(seenWithoutContext).isZero();
    }

    private int insertEvent(UUID tenant) {
        return jdbc.update(
                "insert into platform.audit_events (tenant_id, action, entity_type) values (?, 'test.created', 'test')",
                tenant);
    }

    private UUID newTenant() {
        String slug = "t-" + UUID.randomUUID().toString().substring(0, 8);
        return jdbc.queryForObject(
                "insert into platform.tenants (slug, name) values (?, ?) returning id", UUID.class, slug, slug);
    }
}
