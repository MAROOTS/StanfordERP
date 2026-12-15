package com.stanford.erp.procurement;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;

public final class SupplierDtos {
    private SupplierDtos() {}

    public record SupplierView(UUID id, UUID companyId, String code, String name, String email, String phone,
                               String taxPin, String address, int paymentTermsDays, String currency,
                               String status, long version) {}

    /** Code is fixed once created. Blank optional strings are stored as null. Currency null means the company's. */
    public record SupplierCreateRequest(
            @NotBlank @Size(max = 32) @Pattern(regexp = "^[A-Za-z0-9][A-Za-z0-9._/-]*$") String code,
            @NotBlank @Size(max = 200) String name,
            @Size(max = 320) String email,
            @Size(max = 40) String phone,
            @Size(max = 20) String taxPin,
            @Size(max = 500) String address,
            @NotNull @Min(0) @Max(365) Integer paymentTermsDays,
            @Size(max = 20) String currency) {}

    public record SupplierUpdateRequest(
            @NotBlank @Size(max = 200) String name,
            @Size(max = 320) String email,
            @Size(max = 40) String phone,
            @Size(max = 20) String taxPin,
            @Size(max = 500) String address,
            @NotNull @Min(0) @Max(365) Integer paymentTermsDays,
            @Size(max = 20) String currency,
            @NotBlank @Pattern(regexp = "ACTIVE|ARCHIVED") String status,
            @NotNull Long version) {}

    public record SupplierPage(List<SupplierView> items, int page, int size, boolean hasMore) {}
}
