package com.stanford.erp.organization;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.UUID;

public final class OrganizationDtos {
    private OrganizationDtos() {}

    public record CompanyRequest(
            @NotBlank @Size(max = 32) @Pattern(regexp = "^[A-Za-z0-9_-]+$") String code,
            @NotBlank @Size(max = 200) String name,
            @Size(max = 300) String legalName,
            @NotBlank @Pattern(regexp = "^[A-Z]{3}$") String baseCurrency,
            @NotBlank @Pattern(regexp = "^[A-Z]{2}$") String countryCode,
            @Size(max = 64) String timezone) {}

    public record CompanyUpdateRequest(
            @NotBlank @Size(max = 200) String name,
            @Size(max = 300) String legalName,
            @NotBlank @Size(max = 64) String timezone) {}

    public record CompanyView(UUID id, String code, String name, String legalName,
                              String baseCurrency, String countryCode, String timezone, String status) {}

    /** branchId is valid for departments and warehouses; address only for warehouses. */
    public record UnitRequest(
            @NotBlank @Size(max = 32) @Pattern(regexp = "^[A-Za-z0-9_-]+$") String code,
            @NotBlank @Size(max = 200) String name,
            UUID branchId,
            @Size(max = 500) String address) {}

    public record UnitView(UUID id, UUID companyId, String code, String name, String status,
                           UUID branchId, String address) {}

    /** What other modules may know about a company. */
    public record CompanyRef(UUID id, String baseCurrency, String timezone) {

        /** The date it is now where the company is. */
        public LocalDate today() {
            return LocalDate.now(ZoneId.of(timezone));
        }
    }

    /** What other modules may know about a warehouse. */
    public record WarehouseRef(UUID id, UUID companyId, String code, String name, String status) {}
}