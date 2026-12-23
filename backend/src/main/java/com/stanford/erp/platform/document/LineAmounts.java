package com.stanford.erp.platform.document;

import java.math.BigDecimal;

/** The money on one document line. Rounded per line; tax is computed on the rounded net amount. */
public record LineAmounts(BigDecimal unitPrice, BigDecimal taxPercent, BigDecimal net, BigDecimal tax) {

    private static final BigDecimal HUNDRED = new BigDecimal(100);
    private static final BigDecimal MAX_PRICE = new BigDecimal("999999999999");

    public static BigDecimal checkedPrice(BigDecimal unitPrice) {
        return Decimals.checked(unitPrice, MAX_PRICE, 6, "invalid_price");
    }

    public static LineAmounts of(BigDecimal quantity, BigDecimal unitPrice, BigDecimal taxPercent, String currency) {
        checkedPrice(unitPrice);
        Decimals.checked(taxPercent, HUNDRED, 4, "invalid_tax");
        BigDecimal net = Decimals.round(quantity.multiply(unitPrice), currency);
        return new LineAmounts(unitPrice, taxPercent, net, Decimals.round(net.multiply(taxPercent).divide(HUNDRED), currency));
    }
}
