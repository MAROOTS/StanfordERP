package com.stanford.erp.identity;

import com.stanford.erp.platform.tenancy.ContextHolder;
import com.stanford.erp.platform.tenancy.RequestContext;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Keeps every organization's "Tenant Admin" system role complete. When a later module adds permissions to the
 * catalogue, existing organizations pick them up at the next start. Idempotent, and run under each tenant's own
 * context exactly like a request would be.
 */
@Component
public class SystemRoleSync implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(SystemRoleSync.class);

    private static final String SYNC_SQL = """
            insert into identity.role_permissions (tenant_id, role_id, permission_code)
            select r.tenant_id, r.id, p.code
            from identity.roles r cross join identity.permissions p
            where r.tenant_id = ? and r.is_system and lower(r.name) = 'tenant admin'
            on conflict do nothing
            """;

    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;

    public SystemRoleSync(JdbcTemplate jdbc, TransactionTemplate tx) {
        this.jdbc = jdbc;
        this.tx = tx;
    }

    @Override
    public void run(ApplicationArguments args) {
        int added = syncAll();
        if (added > 0) {
            log.info("Granted {} missing permission(s) to Tenant Admin roles", added);
        }
    }

    /** @return how many role-permission rows were added across all tenants */
    public int syncAll() {
        int total = 0;
        for (UUID tenant : jdbc.queryForList("select id from platform.tenants", UUID.class)) {
            Integer added = ContextHolder.callWith(new RequestContext(null, tenant, null),
                    () -> tx.execute(status -> jdbc.update(SYNC_SQL, tenant)));
            total += added == null ? 0 : added;
        }
        return total;
    }
}