package com.stanford.erp.identity;

import com.stanford.erp.platform.web.BusinessRuleException;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Set;
import org.springframework.http.HttpStatus;

public final class PasswordPolicy {
    private PasswordPolicy() {}

    public static final int MIN_LENGTH = 12;
    public static final int MAX_BYTES = 72; // bcrypt ignores everything after 72 bytes

    private static final Set<String> COMMON = Set.of(
            "password1234", "123456789012", "qwertyuiop12", "letmein12345",
            "administrator", "iloveyou1234", "welcome12345", "stanforderp1");

    /** @throws BusinessRuleException 400 weak_password */
    public static void check(String password, String email, String displayName) {
        boolean ok = password != null
                && password.codePointCount(0, password.length()) >= MIN_LENGTH
                && password.getBytes(StandardCharsets.UTF_8).length <= MAX_BYTES;
        if (ok) {
            String lower = password.toLowerCase(Locale.ROOT);
            String mail = email == null ? "" : email.toLowerCase(Locale.ROOT);
            String localPart = mail.contains("@") ? mail.substring(0, mail.indexOf('@')) : mail;
            String name = displayName == null ? "" : displayName.trim().toLowerCase(Locale.ROOT);
            ok = !lower.equals(mail) && !lower.equals(localPart) && !lower.equals(name)
                    && !COMMON.contains(lower)
                    && lower.chars().distinct().count() >= 4;
        }
        if (!ok) {
            throw new BusinessRuleException(HttpStatus.BAD_REQUEST, "weak_password");
        }
    }
}