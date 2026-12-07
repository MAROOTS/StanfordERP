package com.stanford.erp.identity;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Set;
import java.util.UUID;

public final class AccessDtos {
    private AccessDtos() {}

    public record PermissionView(String code, String module, String description) {}

    public record RoleView(UUID id, String name, String description, boolean system,
                           List<String> permissions, int memberCount) {}

    public record RoleRequest(
            @NotBlank @Size(max = 100) String name,
            @Size(max = 500) String description,
            @NotNull Set<@NotBlank @Size(max = 100) String> permissions) {}

    public record RoleRef(UUID id, String name) {}

    public record MemberView(UUID membershipId, UUID userId, String email, String displayName,
                             String status, List<RoleRef> roles) {}

    public record AddMemberRequest(@NotBlank @Size(max = 320) String email, Set<UUID> roleIds) {}

    public record MemberRolesRequest(@NotNull Set<UUID> roleIds) {}

    public record MemberStatusRequest(@NotBlank @Pattern(regexp = "ACTIVE|SUSPENDED") String status) {}
}