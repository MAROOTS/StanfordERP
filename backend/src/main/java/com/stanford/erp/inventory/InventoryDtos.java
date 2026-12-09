package com.stanford.erp.inventory;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;

public final class InventoryDtos {
    private InventoryDtos() {}

    public record UomView(UUID id, String code, String name, int decimalPlaces, String status, long version) {}

    public record UomCreateRequest(
            @NotBlank @Size(max = 16) @Pattern(regexp = "^[A-Za-z0-9]+$") String code,
            @NotBlank @Size(max = 100) String name,
            @NotNull @Min(0) @Max(6) Integer decimalPlaces) {}

    /** Code and precision are fixed once created. */
    public record UomUpdateRequest(
            @NotBlank @Size(max = 100) String name,
            @NotBlank @Pattern(regexp = "ACTIVE|ARCHIVED") String status,
            @NotNull Long version) {}

    public record DefaultsResult(int created) {}

    public record CategoryView(UUID id, String name, String status) {}

    public record CategoryRequest(@NotBlank @Size(max = 100) String name) {}

    public record ProductView(UUID id, UUID companyId, String sku, String name, String description,
                              UUID categoryId, String categoryName, UUID baseUomId, String uomCode,
                              String kind, String tracking, String status, long version) {}

    public record ProductCreateRequest(
            @NotBlank @Size(max = 64) @Pattern(regexp = "^[A-Za-z0-9][A-Za-z0-9._/-]*$") String sku,
            @NotBlank @Size(max = 200) String name,
            @Size(max = 1000) String description,
            UUID categoryId,
            @NotNull UUID baseUomId,
            @NotBlank @Pattern(regexp = "GOODS|SERVICE") String kind,
            @NotBlank @Pattern(regexp = "NONE|BATCH|SERIAL") String tracking) {}

    /** SKU, unit, type and tracking are fixed once created: stock history will depend on them. */
    public record ProductUpdateRequest(
            @NotBlank @Size(max = 200) String name,
            @Size(max = 1000) String description,
            UUID categoryId,
            @NotBlank @Pattern(regexp = "ACTIVE|ARCHIVED") String status,
            @NotNull Long version) {}

    public record ProductPage(List<ProductView> items, int page, int size, boolean hasMore) {}
}