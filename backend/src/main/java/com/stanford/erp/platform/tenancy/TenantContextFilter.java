package com.stanford.erp.platform.tenancy;

import com.stanford.erp.platform.tenancy.ContextResolver.Resolution;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.UUID;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Runs after the JWT has been verified. Confirms the session is still live, verifies the requested tenant
 * against the user's membership, and binds the result to the thread. Not a Spring bean on purpose:
 * it is added to the security chain only, so the servlet container does not register it a second time.
 */
public class TenantContextFilter extends OncePerRequestFilter {

    public static final String TENANT_HEADER = "X-Tenant-Id";

    private final ContextResolver resolver;

    public TenantContextFilter(ContextResolver resolver) {
        this.resolver = resolver;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {

        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (!(auth instanceof JwtAuthenticationToken jwtAuth)) {
            chain.doFilter(request, response);
            return;
        }

        UUID userId;
        UUID sessionId;
        try {
            userId = UUID.fromString(jwtAuth.getToken().getSubject());
            sessionId = UUID.fromString(jwtAuth.getToken().getClaimAsString("sid"));
        } catch (RuntimeException e) {
            reject(response, 401, "invalid_token");
            return;
        }

        UUID requestedTenant = null;
        String header = request.getHeader(TENANT_HEADER);
        if (header != null && !header.isBlank()) {
            try {
                requestedTenant = UUID.fromString(header.trim());
            } catch (IllegalArgumentException e) {
                reject(response, 400, "invalid_tenant");
                return;
            }
        }

        try {
            // User-only context first: it is what lets the resolver read the user's own memberships under RLS.
            ContextHolder.set(new RequestContext(userId, null, null));
            Resolution resolution = resolver.resolve(userId, sessionId, requestedTenant);

            if (!resolution.sessionActive()) {
                reject(response, 401, "invalid_token");
                return;
            }
            if (requestedTenant != null && resolution.membershipId() == null) {
                reject(response, 403, "tenant_forbidden");
                return;
            }

            ContextHolder.set(new RequestContext(userId, requestedTenant, resolution.membershipId()));
            chain.doFilter(request, response);
        } finally {
            ContextHolder.clear();
        }
    }

    private static void reject(HttpServletResponse response, int status, String error) throws IOException {
        response.setStatus(status);
        response.setContentType("application/json");
        response.getWriter().write("{\"error\":\"" + error + "\"}");
    }
}