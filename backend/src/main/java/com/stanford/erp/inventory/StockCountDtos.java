package com.stanford.erp.inventory;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public final class StockCountDtos {
    private StockCountDtos() {}

    /** Without a category the sheet starts with everything the warehouse holds. */
    public record StartRequest(
            @NotNull UUID warehouseId,
            UUID categoryId,
            @NotBlank @Size(max = 200) String reason,
            @NotBlank @Size(max = 100) @Pattern(regexp = "^[A-Za-z0-9._:-]+$") String idempotencyKey) {}

    /** Goods found that are not on the sheet. A tracked product needs lotCode; expiresOn is for a batch nobody knew. */
    public record AddLineRequest(@NotNull UUID productId, @Size(max = 60) String lotCode, LocalDate expiresOn) {}

    /** counted is what was found, in the product's unit; null takes back an entry made by mistake. */
    public record RecordRequest(BigDecimal counted, @Size(max = 300) String note, @NotNull Long version) {}

    /** leaveUncounted: yes, some lines were not counted, and their stock is to stay as it is. */
    public record SubmitRequest(@NotNull Long version, boolean leaveUncounted) {}

    public record FoundCost(@NotNull UUID lineId, @NotNull BigDecimal unitCost) {}

    /** costs: what found goods cost each, for products whose cost nobody knows yet. */
    public record ApproveRequest(@NotNull Long version, @Size(max = 500) List<@NotNull @Valid FoundCost> costs) {}

    public record ReasonRequest(@NotNull Long version, @NotBlank @Size(max = 300) String reason) {}

    public record SettingsRequest(@NotNull Boolean allowSelfCountApproval, @NotNull Long version) {}

    // ---------------- views ----------------

    public record SettingsView(boolean allowSelfCountApproval, long version) {}

    public record CountSummary(UUID id, String number, String warehouseCode, String warehouseName, String reason, String status,
                               int lines, int counted, Instant createdAt, String createdBy) {}

    /**
     * valueDifference is an estimate until the count is posted, and missing without permission to see costs.
     * approvable and returnable: this caller may do that right now.
     */
    public record CountView(UUID id, UUID companyId, String number, String status, UUID warehouseId, String warehouseCode,
                            String warehouseName, String categoryName, String reason, int lines, int counted, int different,
                            int problems, String currency, String valueDifference, Instant createdAt, String createdBy,
                            Instant submittedAt, String submittedBy, Instant approvedAt, String approvedBy,
                            boolean selfApproved, String sentBackReason, String endReason, boolean approvable,
                            boolean returnable, long version) {}

    /**
     * What the system expected stays hidden until the line has been counted. onHand is what it says now.
     * problem, if any, stops the count from being posted: RECOUNT, SHORT, IN_STOCK, RESERVED or COST.
     */
    public record LineView(UUID id, UUID productId, String sku, String productName, String tracking, String lotCode,
                           LocalDate expiresOn, String uomCode, int decimalPlaces,
                           String counted, String expected, String difference, String onHand, String value, String problem,
                           String note, String countedBy, Instant countedAt, long version) {}
}
