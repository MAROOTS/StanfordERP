package com.stanford.erp.procurement;

import com.stanford.erp.procurement.GoodsReturnDtos.ReturnView;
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
public final class PurchaseOrderDtos {
    private PurchaseOrderDtos() {}

    private static final String KEY = "^[A-Za-z0-9._:-]+$";

    // ---------------- requests ----------------

    /** unitPrice is in the order currency and excludes tax. */
    public record OrderLineRequest(
            @NotNull UUID productId,
            @Size(max = 300) String description,
            @NotNull BigDecimal quantity,
            @NotNull BigDecimal unitPrice,
            @NotNull BigDecimal taxPercent) {}

    /** What an order says, whether it is being created or edited. */
    public record OrderContent(UUID supplierId, UUID warehouseId, String currency, BigDecimal exchangeRate,
                               LocalDate orderDate, LocalDate expectedDate, String note, List<OrderLineRequest> lines) {}

    /**
     * currency null means the supplier's, or else the company's. exchangeRate is base currency per 1 unit of the order
     * currency: required for a foreign currency, ignored otherwise. orderDate null means today.
     */
    public record OrderCreateRequest(
            @NotNull UUID supplierId,
            @NotNull UUID warehouseId,
            @Size(max = 3) String currency,
            BigDecimal exchangeRate,
            LocalDate orderDate,
            LocalDate expectedDate,
            @Size(max = 1000) String note,
            @NotEmpty @Size(max = 200) List<@NotNull @Valid OrderLineRequest> lines,
            @NotBlank @Size(max = 100) @Pattern(regexp = KEY) String idempotencyKey) {

        OrderContent content() {
            return new OrderContent(supplierId, warehouseId, currency, exchangeRate, orderDate, expectedDate, note, lines);
        }
    }

    public record OrderUpdateRequest(
            @NotNull UUID supplierId,
            @NotNull UUID warehouseId,
            @Size(max = 3) String currency,
            BigDecimal exchangeRate,
            LocalDate orderDate,
            LocalDate expectedDate,
            @Size(max = 1000) String note,
            @NotEmpty @Size(max = 200) List<@NotNull @Valid OrderLineRequest> lines,
            @NotNull Long version) {

        OrderContent content() {
            return new OrderContent(supplierId, warehouseId, currency, exchangeRate, orderDate, expectedDate, note, lines);
        }
    }

    /** version proves the approver is approving what they saw. */
    public record ApproveRequest(@NotNull Long version) {}

    public record EndRequest(@NotNull Long version, @NotBlank @Size(max = 300) String reason) {}

    /** lots: which batches or serial numbers arrived, for a product tracked that way. */
    public record ReceiptLineRequest(@NotNull UUID orderLineId, @NotNull BigDecimal quantity,
                                     @Size(max = 500) List<@NotNull @Valid LotRequest> lots) {}

    public record ReceiptRequest(
            @NotNull UUID warehouseId,
            Instant receivedAt,
            @Size(max = 100) String deliveryNote,
            @Size(max = 300) String note,
            @NotEmpty @Size(max = 200) List<@NotNull @Valid ReceiptLineRequest> lines,
            @NotBlank @Size(max = 100) @Pattern(regexp = KEY) String idempotencyKey) {}

    public record SettingsRequest(@NotNull Boolean allowSelfApproval, @NotNull BigDecimal overReceiptPercent,
                                  @NotNull Long version) {}

    // ---------------- views ----------------

    public record SettingsView(boolean allowSelfApproval, String overReceiptPercent, long version) {}

    public record WarehouseOption(UUID id, String code, String name) {}

    public record OrderSummary(UUID id, String number, String supplierCode, String supplierName, String status,
                               String currency, String total, LocalDate orderDate, LocalDate expectedDate,
                               String createdBy) {}

    /** outstanding: still expected. receivable: the most that may still be accepted, including the tolerance. */
    public record OrderLineView(UUID id, int lineNo, UUID productId, String sku, String productName, String tracking, UUID baseUomId,
                                String uomCode, int decimalPlaces, String description, String quantity, String unitPrice,
                                String taxPercent, String netAmount, String taxAmount, String receivedQuantity,
                                String outstandingQuantity, String receivableQuantity) {}

    public record ReceiptLotView(String code, LocalDate expiresOn, String quantity, String returnableQuantity) {}

    /** returnable: what can still be corrected or returned. */
    public record ReceiptLineView(UUID id, UUID orderLineId, String sku, String productName, String tracking, String uomCode,
                                  int decimalPlaces, String quantity, String unitCost, String returnedQuantity,
                                  String returnableQuantity, List<ReceiptLotView> lots) {}

    public record ReceiptView(UUID id, String number, UUID orderId, UUID warehouseId, String warehouseCode,
                              String warehouseName, Instant receivedAt, String deliveryNote, String note,
                              Instant createdAt, String createdBy, List<ReceiptLineView> lines) {}

    /** approvable: this caller may approve this order right now. */
    public record OrderView(UUID id, UUID companyId, String number, String status,
                            UUID supplierId, String supplierCode, String supplierName,
                            UUID warehouseId, String warehouseCode, String warehouseName,
                            String currency, String exchangeRate, String baseCurrency,
                            LocalDate orderDate, LocalDate expectedDate, String note,
                            String netTotal, String taxTotal, String total, String baseTotal,
                            Instant createdAt, String createdBy, String approvedBy, Instant approvedAt,
                            boolean selfApproved, String endReason, boolean approvable, long version,
                            List<OrderLineView> lines, List<ReceiptView> receipts, List<ReturnView> returns) {}

    public record OrderPage(List<OrderSummary> items, int page, int size, boolean hasMore) {}
}
