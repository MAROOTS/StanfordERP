package com.stanford.erp.inventory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.stanford.erp.platform.web.BusinessRuleException;
import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

/** The moving average rule without a database. */
class StockCostTest {

    private static BigDecimal n(String s) {
        return s == null ? null : new BigDecimal(s);
    }

    private static StockCost in(StockCost s, String quantity, String cost) {
        return s.plus(n(quantity), s.valueIn(n(quantity), n(cost), 2));
    }

    private static StockCost out(StockCost s, String quantity, String receiptCost) {
        return s.minus(n(quantity), s.valueOut(n(quantity), n(receiptCost), 2));
    }

    private static void is(StockCost s, String quantity, String value, String unitCost) {
        assertThat(s.quantity()).isEqualByComparingTo(quantity);
        assertThat(s.value()).isEqualByComparingTo(value);
        assertThat(s.unitCost()).isEqualByComparingTo(unitCost);
    }

    @Test
    void receiptsMoveTheAverageAndIssuesDoNot() {
        StockCost s = in(in(StockCost.NONE, "10", "100"), "10", "130");
        is(s, "20", "2300", "115");
        is(out(s, "5", null), "15", "1725", "115");
        is(in(s, "4", null), "24", "2760", "115");
    }

    @Test
    void roundingNeverLeavesValueBehind() {
        StockCost s = in(StockCost.NONE, "3", "33.333333");
        is(s, "3", "100", "33.3333333333");
        s = out(s, "1", null);
        assertThat(s.value()).isEqualByComparingTo("66.67");
        s = out(s, "1", null);
        assertThat(s.value()).isEqualByComparingTo("33.33");
        is(out(s, "1", null), "0", "0", "33.33");
    }

    @Test
    void theLastKnownCostIsUsedWhenNothingIsLeft() {
        StockCost empty = out(in(StockCost.NONE, "2", "50"), "2", null);
        is(in(empty, "3", null), "3", "150", "50");
        assertThatThrownBy(() -> in(StockCost.NONE, "1", null)).isInstanceOf(BusinessRuleException.class);
    }

    @Test
    void goodsTakenBackLeaveAtTheirReceiptCostWhileTheStockIsWorthThatMuch() {
        StockCost s = in(in(StockCost.NONE, "10", "100"), "10", "1");
        is(out(s, "10", "100"), "10", "10", "1");                    // undoes the first receipt exactly
        StockCost sold = out(s, "10", null);
        is(sold, "10", "505", "50.5");
        is(out(sold, "9", "100"), "1", "50.5", "50.5");              // 900 is more than there is: the average instead
        is(out(sold, "10", "1"), "0", "0", "50.5");                  // the last units take everything
    }

    @Test
    void anUnknownCostStaysUnknownUntilACostArrives() {
        StockCost opening = new StockCost(n("10"), n("0"), null);
        assertThat(out(opening, "4", null).unitCost()).isNull();
        assertThatThrownBy(() -> in(opening, "1", null)).isInstanceOf(BusinessRuleException.class);
        is(opening.revalued(n("7"), 2), "10", "70", "7");
        is(in(opening, "10", "8"), "20", "80", "4");
    }

    @Test
    void valuesFollowTheDecimalsOfTheCurrency() {
        assertThat(StockCost.NONE.valueIn(n("3"), n("0.5"), 0)).isEqualByComparingTo("2");
        assertThat(StockCost.NONE.valueIn(n("3"), n("0.1255"), 3)).isEqualByComparingTo("0.377");
    }
}
