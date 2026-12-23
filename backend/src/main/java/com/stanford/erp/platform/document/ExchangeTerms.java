package com.stanford.erp.platform.document;

import com.stanford.erp.platform.web.BusinessRuleException;
import java.math.BigDecimal;
import java.util.Locale;
import org.springframework.http.HttpStatus;

/** A document's currency, and the rate that turns it into the company's: base currency per 1 unit. */
public record ExchangeTerms(String currency, BigDecimal rate) {

    private static final BigDecimal MAX_RATE = new BigDecimal("999999999");

    /** A foreign currency needs a rate. In the base currency the rate is always 1, whatever was sent. */
    public static ExchangeTerms resolve(String requested, String fallback, String baseCurrency, BigDecimal rate) {
        String currency = (requested == null || requested.isBlank() ? fallback : requested.trim()).toUpperCase(Locale.ROOT);
        if (Decimals.currencyDecimals(currency) < 0) {
            throw new BusinessRuleException(HttpStatus.BAD_REQUEST, "invalid_currency");
        }
        if (currency.equals(baseCurrency)) {
            return new ExchangeTerms(currency, BigDecimal.ONE);
        }
        if (rate == null) {
            throw new BusinessRuleException(HttpStatus.BAD_REQUEST, "exchange_rate_required");
        }
        Decimals.checked(rate, MAX_RATE, 10, "invalid_exchange_rate");
        if (rate.signum() == 0) {
            throw new BusinessRuleException(HttpStatus.BAD_REQUEST, "invalid_exchange_rate");
        }
        return new ExchangeTerms(currency, rate);
    }
}
