package com.stanford.erp.inventory;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

/** A lot is a batch or a serial number, whichever way its product is tracked. */
public final class LotDtos {
    private LotDtos() {}

    /**
     * Some of a lot. A serial number is one unit, so its quantity may be left out. expiresOn only matters for a batch
     * coming in: a new one keeps it, and a known one must agree with it.
     */
    public record LotRequest(@NotBlank @Size(max = 60) String code, LocalDate expiresOn, BigDecimal quantity) {}

    /** expiresOn may be null: it does not expire after all. */
    public record ExpiryRequest(LocalDate expiresOn, @NotBlank @Size(max = 300) String reason, @NotNull Long version) {}

    // ---------------- views ----------------

    /** Some of a lot, on a document or a movement. */
    public record LotQuantity(String code, LocalDate expiresOn, String quantity) {}

    /** What can be taken from one warehouse. */
    public record LotChoice(String code, LocalDate expiresOn, boolean expired, String onHand) {}

    public record LotView(UUID id, UUID productId, String sku, String productName, String uomCode, String tracking, String code,
                          LocalDate expiresOn, boolean expired, UUID warehouseId, String warehouseCode, String onHand,
                          long version) {}
}
