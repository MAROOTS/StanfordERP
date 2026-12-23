package com.stanford.erp.platform.document;

import com.stanford.erp.platform.web.BusinessRuleException;
import java.util.Locale;
import java.util.regex.Pattern;
import org.springframework.http.HttpStatus;

/** Contact details shared by suppliers and customers. Blank means absent and is stored as null. */
public final class PartyFields {
    private PartyFields() {}

    private static final Pattern EMAIL = Pattern.compile("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$");
    private static final Pattern PHONE = Pattern.compile("^[0-9+()\\-.\\s]{3,40}$");
    private static final Pattern TAX_PIN = Pattern.compile("^[A-Z0-9]{5,20}$");

    public static String email(String raw) {
        return matching(blankToNull(raw), EMAIL, "invalid_email");
    }

    public static String phone(String raw) {
        return matching(blankToNull(raw), PHONE, "invalid_phone");
    }

    public static String taxPin(String raw) {
        String value = blankToNull(raw);
        return matching(value == null ? null : value.replace(" ", "").toUpperCase(Locale.ROOT), TAX_PIN, "invalid_tax_pin");
    }

    public static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    private static String matching(String value, Pattern pattern, String error) {
        if (value != null && !pattern.matcher(value).matches()) {
            throw new BusinessRuleException(HttpStatus.BAD_REQUEST, error);
        }
        return value;
    }
}
