package com.stanford.erp;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.stanford.erp.identity.PasswordPolicy;
import com.stanford.erp.platform.web.BusinessRuleException;
import org.junit.jupiter.api.Test;

class PasswordPolicyTest {

    @Test
    void acceptsALongVariedPassword() {
        assertThatCode(() -> PasswordPolicy.check("Correct-Horse-9", "ada@example.com", "Ada"))
                .doesNotThrowAnyException();
    }

    @Test
    void rejectsWeakPasswords() {
        for (String weak : new String[] {
                "short", "aaaaaaaaaaaaaaaa", "password1234", "ada@example.com", "ada", "Ab1-".repeat(19)}) {
            assertThatThrownBy(() -> PasswordPolicy.check(weak, "ada@example.com", "Ada"))
                    .isInstanceOf(BusinessRuleException.class)
                    .hasMessage("weak_password");
        }
    }
}