package com.stanford.erp.sales;

import com.stanford.erp.inventory.LotDtos.LotQuantity;
import com.stanford.erp.inventory.LotDtos.LotRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** Quantities, prices and amounts travel as exact decimal strings, never as floating-point numbers. */
public final class SalesOrderDtos {
    private SalesOrderDtos() {}

    private static final String KEY = "^[A-Za-z0-9._:-]+$";

    // ---------------- requests ----------------

    /** unitPrice excludes tax. Missing means the price on the customer's price list. */
    public record OrderLineRequest(
            @NotNull UUID productId,
            @Size(max = 300) String description,
            @NotNull BigDecimal quantity,
            BigDecimal unitPrice,
            @NotNull BigDecimal taxPercent) {}

    /** What an order says, whether it is being created or edited. */
    public record OrderContent(UUID customerId, UUID warehouseId, String currency, BigDecimal exchangeRate,
                               LocalDate orderDate, LocalDate requestedDate, String customerReference,
                               String deliveryAddress, String note, List<OrderLineRequest> lines) {}

    /** currency null means the customer's; orderDate null means today; deliveryAddress null means the customer's. */
    public record OrderCreateRequest(
            @NotNull UUID customerId,
            @NotNull UUID warehouseId,
            @Size(max = 3) String currency,
            BigDecimal exchangeRate,
            LocalDate orderDate,
            LocalDate requestedDate,
            @Size(max = 100) String customerReference,
            @Size(max = 500) String deliveryAddress,
            @Size(max = 1000) String note,
            @NotEmpty @Size(max = 200) List<@NotNull @Valid OrderLineRequest> lines,
            @NotBlank @Size(max = 100) @Pattern(regexp = KEY) String idempotencyKey) {

        OrderContent content() {
            return new OrderContent(customerId, warehouseId, currency, exchangeRate, orderDate, requestedDate,
                    customerReference, deliveryAddress, note, lines);
        }
    }

    public record OrderUpdateRequest(
            @NotNull UUID customerId,
            @NotNull UUID warehouseId,
            @Size(max = 3) String currency,
            BigDecimal exchangeRate,
            LocalDate orderDate,
            LocalDate requestedDate,
            @Size(max = 100) String customerReference,
            @Size(max = 500) String deliveryAddress,
            @Size(max = 1000) String note,
            @NotEmpty @Size(max = 200) List<@NotNull @Valid OrderLineRequest> lines,
            @NotNull Long version) {

        OrderContent content() {
            return new OrderContent(customerId, warehouseId, currency, exchangeRate, orderDate, requestedDate,
                    customerReference, deliveryAddress, note, lines);
        }
    }

    public record VersionRequest(@NotNull Long version) {}

    public record QuoteRequest(@NotNull Long version, @NotNull LocalDate validUntil) {}

    public record EndRequest(@NotNull Long version, @NotBlank @Size(max = 300) String reason) {}

    /** lots: which batches or serial numbers leave, for a product tracked that way. */
    public record ShipmentLineRequest(@NotNull UUID orderLineId, @NotNull BigDecimal quantity,
                                      @Size(max = 500) List<@NotNull @Valid LotRequest> lots) {}

    public record ShipmentRequest(
            Instant shippedAt,
            @Size(max = 100) String carrier,
            @Size(max = 100) String trackingNumber,
            @Size(max = 300) String note,
            @NotEmpty @Size(max = 200) List<@NotNull @Valid ShipmentLineRequest> lines,
            @NotBlank @Size(max = 100) @Pattern(regexp = KEY) String idempotencyKey) {}

    // ---------------- views ----------------

    public record WarehouseOption(UUID id, String code, String name) {}

    public record OrderSummary(UUID id, String number, String quoteNumber, String customerCode, String customerName,
                               String status, boolean backordered, String currency, String total, LocalDate orderDate,
                               LocalDate requestedDate, String createdBy) {}

    /**
     * reserved: held for this line and ready to ship. backordered: confirmed but not covered by stock.
     * available: free stock in the order's warehouse, neither promised to anybody nor expired.
     */
    public record OrderLineView(UUID id, int lineNo, UUID productId, String sku, String productName, String tracking, UUID baseUomId,
                                String uomCode, int decimalPlaces, String description, String quantity, String unitPrice,
                                String taxPercent, String netAmount, String taxAmount, String shippedQuantity,
                                String reservedQuantity, String backorderedQuantity, String availableQuantity) {}

    public record ShipmentLineView(UUID id, UUID orderLineId, String sku, String productName, String uomCode, String quantity,
                                   List<LotQuantity> lots) {}

    public record ShipmentView(UUID id, String number, Instant shippedAt, String carrier, String trackingNumber,
                               String note, String createdBy, List<ShipmentLineView> lines) {}

    public record OrderView(UUID id, UUID companyId, String number, String status,
                            UUID customerId, String customerCode, String customerName,
                            UUID warehouseId, String warehouseCode, String warehouseName,
                            String currency, String exchangeRate, String baseCurrency,
                            LocalDate orderDate, LocalDate requestedDate, String customerReference,
                            String deliveryAddress, String note, String quoteNumber, LocalDate validUntil,
                            String netTotal, String taxTotal, String total, String baseTotal,
                            Instant createdAt, String createdBy, String confirmedBy, Instant confirmedAt,
                            String endReason, long version, List<OrderLineView> lines, List<ShipmentView> shipments) {}
}
