package com.stanford.erp;

import static org.assertj.core.api.Assertions.assertThat;

import com.stanford.erp.platform.tenancy.ContextHolder;
import com.stanford.erp.platform.tenancy.RequestContext;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.postgresql.util.PSQLException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;

/** Shared real-PostgreSQL setup: Flyway as the migrator role, the app as the restricted role. */
@SpringBootTest
public abstract class AbstractPostgresTest {

    static final PostgreSQLContainer<?> PG = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("stanforderp")
            .withUsername("stanford_admin")
            .withPassword("admin_test")
            .withInitScript("db/test-roles.sql");

    static {
        PG.start(); // one container for the whole test run; Testcontainers cleans it up on exit
    }

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url", PG::getJdbcUrl);
        r.add("spring.datasource.username", () -> "stanford_app");
        r.add("spring.datasource.password", () -> "app_test");
        r.add("spring.flyway.url", PG::getJdbcUrl);
        r.add("spring.flyway.user", () -> "stanford_migrator");
        r.add("spring.flyway.password", () -> "migrator_test");
        r.add("app.outbox.enabled", () -> "false");
        r.add("app.rate-limit.enabled", () -> "false");
    }

    @Autowired
    protected TransactionTemplate txTemplate;

    @Autowired
    private JdbcTemplate baseJdbc;

    /** Runs work in ONE transaction under the given context, the same way a real request does. */
    protected <T> T asContext(UUID userId, UUID tenantId, Supplier<T> work) {
        return ContextHolder.callWith(new RequestContext(userId, tenantId, null),
                () -> txTemplate.execute(status -> work.get()));
    }

    /** A database administrator promotes an operator. The application role itself cannot do this. */
    protected void makePlatformOperator(UUID userId) {
        new JdbcTemplate(new DriverManagerDataSource(PG.getJdbcUrl(), "stanford_admin", "admin_test"))
                .update("update identity.users set platform_operator = true where id = ?", userId);
    }

    /** Gives an existing member of the tenant a new role holding exactly these permissions. */
    protected void grantPermissions(UUID tenantId, UUID userId, String... codes) {
        asContext(userId, tenantId, () -> {
            UUID roleId = baseJdbc.queryForObject(
                    "insert into identity.roles (tenant_id, name) values (?, ?) returning id",
                    UUID.class, tenantId, "perm-role-" + UUID.randomUUID());
            for (String code : codes) {
                baseJdbc.update("insert into identity.role_permissions (tenant_id, role_id, permission_code) values (?,?,?)",
                        tenantId, roleId, code);
            }
            baseJdbc.update("""
                    insert into identity.membership_roles (tenant_id, membership_id, role_id)
                    select ?, id, ? from identity.tenant_memberships where tenant_id = ? and user_id = ?
                    """, tenantId, roleId, tenantId, userId);
            return null;
        });
    }

    /** Assert against PostgreSQL's server message, beneath Spring's translated JDBC exception. */
    protected static void assertPostgresCauseContains(Throwable thrown, String expectedMessage) {
        Throwable cause = thrown;
        while (cause.getCause() != null && cause.getCause() != cause) {
            cause = cause.getCause();
        }
        assertThat(cause).isInstanceOf(PSQLException.class);
        assertThat(cause.getMessage()).contains(expectedMessage);
    }

    /** A JDBC connection as the database superuser: tests use it to tamper with data the application cannot touch. */
    protected JdbcTemplate adminJdbc() {
        return new JdbcTemplate(new DriverManagerDataSource(PG.getJdbcUrl(), "stanford_admin", "admin_test"));
    }
}
