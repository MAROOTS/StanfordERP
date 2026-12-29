package com.stanford.erp.inventory;

import com.stanford.erp.inventory.LotDtos.LotQuantity;
import com.stanford.erp.inventory.LotDtos.LotRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class StockDtos {
    private StockDtos() {}

    /**
     * quantity is always in the product's unit. Receipts and issues take a positive number; adjustments may be negative.
     * unitCost, in the company's currency and before tax, is only for stock coming in; without it the average is used.
     * lots: which batches or serial numbers, for a product tracked that way. Their quantities are always positive.
     */
    public record MovementRequest(
            @NotNull UUID productId,
            @NotNull UUID warehouseId,
            @NotNull BigDecimal quantity,
            Instant occurredAt,
            @Size(max = 300) String note,
            @Size(max = 100) @Pattern(regexp = "^[A-Za-z0-9._:-]+$") String idempotencyKey,
            BigDecimal unitCost,
            @Size(max = 500) List<@NotNull @Valid LotRequest> lots) {}

    public record TransferRequest(
            @NotNull UUID productId,
            @NotNull UUID fromWarehouseId,
            @NotNull UUID toWarehouseId,
            @NotNull BigDecimal quantity,
            Instant occurredAt,
            @Size(max = 300) String note,
            @Size(max = 100) @Pattern(regexp = "^[A-Za-z0-9._:-]+$") String idempotencyKey,
            @Size(max = 500) List<@NotNull @Valid LotRequest> lots) {}

    /** Quantities travel as exact decimal strings, never as floating-point numbers. */
    public record MovementView(UUID id, UUID productId, String sku, String productName,
                               UUID warehouseId, String warehouseCode, String warehouseName,
                               String type, String quantity, UUID transferId, String note,
                               Instant occurredAt, Instant createdAt, String createdBy,
                               String sourceType, UUID sourceId, String sourceNumber, List<LotQuantity> lots) {

        MovementView with(List<LotQuantity> moved) {
            return new MovementView(id, productId, sku, productName, warehouseId, warehouseCode, warehouseName, type, quantity,
                    transferId, note, occurredAt, createdAt, createdBy, sourceType, sourceId, sourceNumber, moved);
        }
    }

    public record TransferView(UUID transferId, MovementView out, MovementView in) {}

    /** expired: on hand, but not to be sold. available is negative when orders hold more than is still good. */
    public record BalanceView(UUID productId, String sku, String productName, String tracking, String uomCode, int decimalPlaces,
                              UUID warehouseId, String warehouseCode, String warehouseName, String onHand,
                              String reserved, String expired, String available) {}

    public record WarehouseView(UUID id, String code, String name) {}

    /** lotCode is null when the product's total is what disagrees. */
    public record Discrepancy(UUID productId, String sku, UUID warehouseId, String warehouseCode, String lotCode,
                              String balance, String ledger) {}

    public record Reconciliation(boolean consistent, List<Discrepancy> discrepancies) {}

    public record Paged<T>(List<T> items, int page, int size, boolean hasMore) {}
}