package com.stanford.erp.platform.document;

import com.stanford.erp.platform.web.BusinessRuleException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Currency;
import org.springframework.http.HttpStatus;

/** Exact decimal text and the one rounding rule for money: half up, to the currency's own number of decimals. */
public final class Decimals {
    private Decimals() {}

    /** @return the decimals of a real currency (KES 2, JPY 0), or -1 when the code is not one */
    public static int currencyDecimals(String code) {
        try {
            return Currency.getInstance(code).getDefaultFractionDigits();
        } catch (IllegalArgumentException e) {
            return -1;
        }
    }

    /** Zero up to max, with at most this many decimals. */
    public static BigDecimal checked(BigDecimal value, BigDecimal max, int decimals, String error) {
        if (value.signum() < 0 || value.compareTo(max) > 0 || value.stripTrailingZeros().scale() > decimals) {
            throw new BusinessRuleException(HttpStatus.BAD_REQUEST, error);
        }
        return value;
    }

    public static BigDecimal round(BigDecimal amount, String currency) {
        return amount.setScale(Math.max(currencyDecimals(currency), 0), RoundingMode.HALF_UP);
    }

    public static String plain(BigDecimal value) {
        return atLeast(value, 0);
    }

    /** At least this many decimals, more when the value needs them, never scientific. */
    public static String atLeast(BigDecimal value, int decimals) {
        BigDecimal v = value.stripTrailingZeros();
        return (v.scale() < decimals ? v.setScale(decimals) : v).toPlainString();
    }

    public static String money(BigDecimal value, String currency) {
        return atLeast(value, Math.max(currencyDecimals(currency), 0));
    }
}
