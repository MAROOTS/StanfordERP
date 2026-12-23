package com.stanford.erp.platform.document;

import com.stanford.erp.platform.web.BusinessRuleException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import org.springframework.http.HttpStatus;

/** Tells an honest retry from an idempotency key reused for something else. */
public final class RequestFingerprint {
    private RequestFingerprint() {}

    public static void requireSame(String original, String current) {
        if (!original.equals(current)) {
            throw new BusinessRuleException(HttpStatus.CONFLICT, "idempotency_conflict");
        }
    }

    /** Length-prefixed, so no text can imitate the boundary between two fields. */
    public static String text(Object value) {
        return value == null ? "-" : value.toString().length() + ":" + value;
    }

    /** 5 and 5.00 are the same request. */
    public static String number(BigDecimal value) {
        return value == null ? "-" : value.stripTrailingZeros().toString();
    }

    public static String of(List<Object> parts) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(parts.toString().getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
