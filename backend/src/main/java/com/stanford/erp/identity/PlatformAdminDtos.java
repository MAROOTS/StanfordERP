package com.stanford.erp.identity;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.UUID;

public final class PlatformAdminDtos {
    private PlatformAdminDtos() {}

    public record TenantView(UUID id, String slug, String name, String status, Instant createdAt) {}

    public record ProvisionRequest(
            @NotBlank @Size(max = 200) String name,
            @NotBlank @Pattern(regexp = "^[a-z0-9][a-z0-9-]{1,62}$") String slug,
            @NotBlank @Email @Size(max = 320) String adminEmail) {}

    /** adminStatus: INVITED (new person, email sent) or ADDED (existing account, access granted now). */
    public record Provisioned(UUID tenantId, String slug, String name, String adminEmail, String adminStatus) {}

    public record TenantStatusRequest(@NotBlank @Pattern(regexp = "ACTIVE|SUSPENDED") String status) {}
}