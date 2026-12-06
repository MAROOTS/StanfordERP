package com.stanford.erp.identity;

import com.stanford.erp.platform.tenancy.ContextResolver;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class MembershipContextResolver implements ContextResolver {

    private final IdentityRepository repo;

    public MembershipContextResolver(IdentityRepository repo) {
        this.repo = repo;
    }

    /** Runs under a user-only context (set by the filter), which RLS allows to read the user's own memberships. */
    @Override
    @Transactional(readOnly = true)
    public Resolution resolve(UUID userId, UUID sessionId, UUID tenantId) {
        if (!repo.isSessionActive(sessionId, userId)) {
            return new Resolution(false, null);
        }
        UUID membershipId = tenantId == null
                ? null
                : repo.findActiveMembershipId(userId, tenantId).orElse(null);
        return new Resolution(true, membershipId);
    }
}