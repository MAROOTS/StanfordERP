package com.stanford.erp.procurement;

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
import java.util.List;
import java.util.UUID;

public final class GoodsReturnDtos {
    private GoodsReturnDtos() {}

    /** lots: which batches or serial numbers go back, for a product tracked that way. They must be from that receipt line. */
    public record ReturnLineRequest(@NotNull UUID receiptLineId, @NotNull BigDecimal quantity,
                                    @Size(max = 500) List<@NotNull @Valid LotRequest> lots) {}

    /**
     * CORRECTION: the receipt was wrong. RETURN: the goods were sent back. warehouseId and replacementExpected only
     * apply to a RETURN; a missing warehouse means the one that received the goods.
     */
    public record ReturnRequest(
            @NotBlank @Pattern(regexp = "CORRECTION|RETURN") String kind,
            UUID warehouseId,
            boolean replacementExpected,
            Instant returnedAt,
            @NotBlank @Size(max = 300) String reason,
            @Size(max = 100) String supplierReference,
            @NotEmpty @Size(max = 200) List<@NotNull @Valid ReturnLineRequest> lines,
            @NotBlank @Size(max = 100) @Pattern(regexp = "^[A-Za-z0-9._:-]+$") String idempotencyKey) {}

    public record ReturnLineView(UUID id, UUID receiptLineId, String sku, String productName, String uomCode,
                                 String quantity, List<LotQuantity> lots) {}

    /** reopensOrder: the order waits for these goods again. */
    public record ReturnView(UUID id, String number, String kind, UUID receiptId, String receiptNumber,
                             String warehouseCode, boolean reopensOrder, Instant returnedAt, String reason,
                             String supplierReference, String createdBy, List<ReturnLineView> lines) {}
}
