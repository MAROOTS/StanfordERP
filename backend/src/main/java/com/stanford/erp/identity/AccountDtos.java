package com.stanford.erp.identity;

import com.stanford.erp.identity.AccessDtos.RoleRef;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

public final class AccountDtos {
    private AccountDtos() {}

    public record InviteRequest(@NotBlank @Email @Size(max = 320) String email, Set<UUID> roleIds) {}

    public record InvitationView(UUID id, String email, List<RoleRef> roles, String invitedBy,
                                 Instant createdAt, Instant expiresAt, boolean expired) {}

    public record TokenRequest(@NotBlank @Size(max = 200) String token) {}

    public record AcceptInvitationRequest(@NotBlank @Size(max = 200) String token,
                                          @NotBlank @Size(max = 100) String displayName,
                                          @NotBlank @Size(max = 200) String password) {}

    public record InvitationPreview(String email, String tenantName, String inviterName, Instant expiresAt) {}

    public record PasswordResetRequest(@NotBlank @Email @Size(max = 320) String email) {}

    public record PasswordResetConfirm(@NotBlank @Size(max = 200) String token,
                                       @NotBlank @Size(max = 200) String password) {}
}