package com.stanford.erp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

class PlatformOperatorPrivilegeTest extends AbstractPostgresTest {

    @Autowired
    JdbcTemplate jdbc;

    @Test
    void theApplicationRoleCannotCreateOrPromoteOperators() {
        UUID user = jdbc.queryForObject(
                "insert into identity.users (email, display_name) values (?, 'Plain') returning id",
                UUID.class, "p-" + UUID.randomUUID() + "@example.com");

        assertThatThrownBy(() -> jdbc.update("update identity.users set platform_operator = true where id = ?", user))
                .satisfies(error -> assertPostgresCauseContains(error, "permission denied"));
        assertThatThrownBy(() -> jdbc.update(
                "insert into identity.users (email, display_name, platform_operator) values (?, 'X', true)",
                "x-" + UUID.randomUUID() + "@example.com"))
                .satisfies(error -> assertPostgresCauseContains(error, "permission denied"));

        // everything the application legitimately does to users still works
        assertThatCode(() -> jdbc.update("update identity.users set display_name = 'Renamed' where id = ?", user))
                .doesNotThrowAnyException();

        // a database administrator can promote
        makePlatformOperator(user);
        assertThat(jdbc.queryForObject("select platform_operator from identity.users where id = ?",
                Boolean.class, user)).isTrue();
    }
}
