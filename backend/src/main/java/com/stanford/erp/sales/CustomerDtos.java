package com.stanford.erp.sales;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/** Customers and the price lists they buy from. */
public final class CustomerDtos {
    private CustomerDtos() {}

    private static final String CODE = "^[A-Za-z0-9][A-Za-z0-9._/-]*$";

    public record CustomerView(UUID id, String code, String name, String email, String phone, String taxPin,
                               String billingAddress, String deliveryAddress, int paymentTermsDays, String currency,
                               UUID priceListId, String priceListCode, String status, long version) {}

    /** Code is fixed once created. currency null means the company's; it must match the price list, if there is one. */
    public record CustomerCreateRequest(
            @NotBlank @Size(max = 32) @Pattern(regexp = CODE) String code,
            @NotBlank @Size(max = 200) String name,
            @Size(max = 320) String email,
            @Size(max = 40) String phone,
            @Size(max = 20) String taxPin,
            @Size(max = 500) String billingAddress,
            @Size(max = 500) String deliveryAddress,
            @NotNull @Min(0) @Max(365) Integer paymentTermsDays,
            @Size(max = 3) String currency,
            UUID priceListId) {}

    public record CustomerUpdateRequest(
            @NotBlank @Size(max = 200) String name,
            @Size(max = 320) String email,
            @Size(max = 40) String phone,
            @Size(max = 20) String taxPin,
            @Size(max = 500) String billingAddress,
            @Size(max = 500) String deliveryAddress,
            @NotNull @Min(0) @Max(365) Integer paymentTermsDays,
            @Size(max = 3) String currency,
            UUID priceListId,
            @NotBlank @Pattern(regexp = "ACTIVE|ARCHIVED") String status,
            @NotNull Long version) {}

    public record PriceListView(UUID id, String code, String name, String currency, String status, long version) {}

    /** Code and currency are fixed once created. */
    public record PriceListCreateRequest(
            @NotBlank @Size(max = 32) @Pattern(regexp = CODE) String code,
            @NotBlank @Size(max = 200) String name,
            @NotBlank @Size(max = 3) String currency) {}

    public record PriceListUpdateRequest(
            @NotBlank @Size(max = 200) String name,
            @NotBlank @Pattern(regexp = "ACTIVE|ARCHIVED") String status,
            @NotNull Long version) {}

    /** unitPrice excludes tax. */
    public record PriceView(UUID productId, String sku, String productName, String uomCode, String unitPrice) {}

    public record PriceRequest(@NotNull BigDecimal unitPrice) {}

    public record Page<T>(List<T> items, int page, int size, boolean hasMore) {

        /** rows holds one more than size when there is another page. */
        static <T> Page<T> of(List<T> rows, int page, int size) {
            boolean hasMore = rows.size() > size;
            return new Page<>(hasMore ? List.copyOf(rows.subList(0, size)) : rows, page, size, hasMore);
        }
    }
}
