package com.stanford.erp.identity;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;

public final class AuthDtos {
    private AuthDtos() {}

    public record LoginRequest(
            @NotBlank @Size(max = 320) String email,
            @NotBlank @Size(max = 200) String password) {}

    public record RefreshRequest(@NotBlank @Size(max = 200) String refreshToken) {}

    public record TokenResponse(String accessToken, String refreshToken, String tokenType, long expiresIn) {}

    public record MembershipView(UUID membershipId, UUID tenantId, String tenantSlug, String tenantName) {}

    public record MeResponse(UUID id, String email, String displayName, List<MembershipView> memberships) {}

    /** Request metadata stored with sessions and login events. */
    public record ClientInfo(String ip, String userAgent) {
        public static ClientInfo from(jakarta.servlet.http.HttpServletRequest req) {
            String ua = req.getHeader("User-Agent");
            if (ua != null && ua.length() > 500) {
                ua = ua.substring(0, 500);
            }
            return new ClientInfo(req.getRemoteAddr(), ua);
        }
    }
}