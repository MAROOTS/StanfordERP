package com.stanford.erp.procurement;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Currency;

/** Exact decimal text and the one rounding rule for money: half up, to the currency's own number of decimals. */
final class Decimals {
    private Decimals() {}

    /** @return the decimals of a real currency (KES 2, JPY 0), or -1 when the code is not one */
    static int currencyDecimals(String code) {
        try {
            return Currency.getInstance(code).getDefaultFractionDigits();
        } catch (IllegalArgumentException e) {
            return -1;
        }
    }

    static BigDecimal round(BigDecimal amount, String currency) {
        return amount.setScale(Math.max(currencyDecimals(currency), 0), RoundingMode.HALF_UP);
    }

    static String plain(BigDecimal value) {
        return atLeast(value, 0);
    }

    /** At least this many decimals, more when the value needs them, never scientific. */
    static String atLeast(BigDecimal value, int decimals) {
        BigDecimal v = value.stripTrailingZeros();
        return (v.scale() < decimals ? v.setScale(decimals) : v).toPlainString();
    }

    static String money(BigDecimal value, String currency) {
        return atLeast(value, Math.max(currencyDecimals(currency), 0));
    }
}
