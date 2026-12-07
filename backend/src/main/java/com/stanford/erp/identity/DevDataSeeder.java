package com.stanford.erp.identity;

import com.stanford.erp.platform.tenancy.ContextHolder;
import com.stanford.erp.platform.tenancy.RequestContext;
import java.util.UUID;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/** Local development only. Active with SPRING_PROFILES_ACTIVE=dev. Safe to run on every startup. */
@Slf4j
@Component
@Profile("dev")
public class DevDataSeeder implements ApplicationRunner {

    private record Ids(UUID tenantId, UUID userId) {}

    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final PasswordEncoder encoder;
    private final String email;
    private final String password;

    public DevDataSeeder(JdbcTemplate jdbc, TransactionTemplate tx, PasswordEncoder encoder,
                         @Value("${app.dev-seed.admin-email}") String email,
                         @Value("${app.dev-seed.admin-password}") String password) {
        this.jdbc = jdbc;
        this.tx = tx;
        this.encoder = encoder;
        this.email = email;
        this.password = password;
    }

    @Override
    public void run(ApplicationArguments args) {
        // 1) Global rows (no RLS): tenant and user.
        Ids ids = tx.execute(status -> {
            UUID tenantId = jdbc.queryForObject("""
                    insert into platform.tenants (slug, name, status) values ('demo', 'Demo Company', 'ACTIVE')
                    on conflict (slug) do update set name = excluded.name returning id
                    """, UUID.class);
            jdbc.update("""
                    insert into identity.users (email, display_name, password_hash, email_verified_at)
                    values (?, 'Demo Admin', ?, now())
                    on conflict (lower(email)) do nothing
                    """, email, encoder.encode(password));
            jdbc.update("""
                    insert into identity.users (email, display_name, password_hash, email_verified_at)
                    values ('member@stanforderp.local', 'Demo Member', ?, now())
                    on conflict (lower(email)) do nothing
                    """, encoder.encode(password));
            UUID userId = jdbc.queryForObject(
                    "select id from identity.users where lower(email) = lower(?)", UUID.class, email);
            return new Ids(tenantId, userId);
        });

        // 2) Tenant-owned rows under the tenant's context, exactly like a real request.
        ContextHolder.runWith(new RequestContext(ids.userId(), ids.tenantId(), null),
                () -> tx.executeWithoutResult(status -> {
                    jdbc.update("""
                            insert into identity.tenant_memberships (tenant_id, user_id) values (?, ?)
                            on conflict (tenant_id, user_id) do nothing
                            """, ids.tenantId(), ids.userId());
                    jdbc.update("""
                            insert into identity.roles (tenant_id, name, is_system) values (?, 'Tenant Admin', true)
                            on conflict (tenant_id, lower(name)) do nothing
                            """, ids.tenantId());
                    UUID membershipId = jdbc.queryForObject(
                            "select id from identity.tenant_memberships where tenant_id = ? and user_id = ?",
                            UUID.class, ids.tenantId(), ids.userId());
                    UUID roleId = jdbc.queryForObject(
                            "select id from identity.roles where tenant_id = ? and lower(name) = 'tenant admin'",
                            UUID.class, ids.tenantId());
                    jdbc.update("""
                            insert into identity.membership_roles (tenant_id, membership_id, role_id)
                            values (?, ?, ?) on conflict do nothing
                            """, ids.tenantId(), membershipId, roleId);
                    // The dev admin always holds every permission currently in the catalogue.
                    jdbc.update("""
                            insert into identity.role_permissions (tenant_id, role_id, permission_code)
                            select ?, ?, code from identity.permissions on conflict do nothing
                            """, ids.tenantId(), roleId);
                }));

        log.info("DEV SEED ensured tenant 'demo' and user {}", email);
    }
}