package com.stanford.erp.inventory;

import com.stanford.erp.platform.web.BusinessRuleException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import org.springframework.http.HttpStatus;

/**
 * The moving average rule, on its own: what a company holds of one product, what that is worth, and the value each
 * movement adds or removes. Movements are costed in the order they are posted. Values are rounded half up to the
 * currency's decimals, and the last unit out takes whatever value is left, so rounding never leaves anything behind.
 *
 * @param unitCost the average cost, or the last one when nothing is on hand; null when no cost was ever known
 */
record StockCost(BigDecimal quantity, BigDecimal value, BigDecimal unitCost) {

    static final StockCost NONE = new StockCost(BigDecimal.ZERO, BigDecimal.ZERO, null);
    private static final int COST_SCALE = 10;

    /** Without a cost of its own, stock comes in at the average and leaves the average unchanged. */
    BigDecimal valueIn(BigDecimal arriving, BigDecimal cost, int decimals) {
        if (cost != null) {
            return arriving.multiply(cost).setScale(decimals, RoundingMode.HALF_UP);
        }
        if (unitCost == null) {
            throw new BusinessRuleException(HttpStatus.BAD_REQUEST, "unit_cost_required");
        }
        return quantity.signum() > 0 ? share(arriving, decimals)
                : arriving.multiply(unitCost).setScale(decimals, RoundingMode.HALF_UP);
    }

    /**
     * The value that leaves, as a positive number; leaving is at most quantity. Goods taken back from a receipt leave
     * at the cost they came in at, unless the stock is no longer worth that much. Everything else leaves at the average.
     */
    BigDecimal valueOut(BigDecimal leaving, BigDecimal receiptCost, int decimals) {
        if (leaving.compareTo(quantity) == 0) {
            return value;
        }
        if (receiptCost != null) {
            BigDecimal atReceiptCost = leaving.multiply(receiptCost).setScale(decimals, RoundingMode.HALF_UP);
            if (atReceiptCost.compareTo(value) <= 0) {
                return atReceiptCost;
            }
        }
        return share(leaving, decimals);
    }

    private BigDecimal share(BigDecimal part, int decimals) {
        return value.multiply(part).divide(quantity, decimals, RoundingMode.HALF_UP);
    }

    StockCost plus(BigDecimal arriving, BigDecimal arrivingValue) {
        BigDecimal q = quantity.add(arriving);
        BigDecimal v = value.add(arrivingValue);
        return new StockCost(q, v, average(q, v));
    }

    /** Taking stock out never makes an unknown cost known. */
    StockCost minus(BigDecimal leaving, BigDecimal leavingValue) {
        BigDecimal q = quantity.subtract(leaving);
        BigDecimal v = value.subtract(leavingValue);
        return new StockCost(q, v, q.signum() == 0 || unitCost == null ? unitCost : average(q, v));
    }

    StockCost revalued(BigDecimal newUnitCost, int decimals) {
        BigDecimal v = quantity.multiply(newUnitCost).setScale(decimals, RoundingMode.HALF_UP);
        return new StockCost(quantity, v, average(quantity, v));
    }

    private static BigDecimal average(BigDecimal quantity, BigDecimal value) {
        return value.divide(quantity, COST_SCALE, RoundingMode.HALF_UP);
    }
}
