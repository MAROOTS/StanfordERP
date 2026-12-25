package com.stanford.erp.inventory;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Values are in the company's base currency. Every number travels as an exact decimal string. */
public final class ValuationDtos {
    private ValuationDtos() {}

    /** unitCost is the average, to six decimals; null when no cost was ever recorded. */
    public record ValueView(UUID productId, String sku, String productName, String uomCode, String quantity,
                            String unitCost, String value) {}

    /** total covers all the company's stock, not only this page or search. */
    public record ValuationPage(List<ValueView> items, int page, int size, boolean hasMore, String currency, String total) {}

    /** Movement fields are null for opening values and revaluations. */
    public record ValueEntryView(long entryNo, String kind, String movementType, String warehouseCode, String sourceNumber,
                                 String note, String quantity, String value, String quantityAfter, String valueAfter,
                                 Instant occurredAt, Instant createdAt, String createdBy) {}

    /** Sets what each unit on hand is worth. note says why. */
    public record RevaluationRequest(@NotNull BigDecimal unitCost, @NotBlank @Size(max = 300) String note) {}

    /** onHand comes from the warehouses, entry totals from adding up the value ledger. */
    public record ValueDiscrepancy(UUID productId, String sku, String onHand, String valuedQuantity, String entryQuantity,
                                   String value, String entryValue) {}

    public record ValueReconciliation(boolean consistent, List<ValueDiscrepancy> discrepancies) {}
}
