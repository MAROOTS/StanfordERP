package com.stanford.erp.platform.tenancy;

import java.util.UUID;

/** Implemented by the identity module so that platform security does not depend on identity internals. */
public interface ContextResolver {

    /**
     * @param sessionId the "sid" claim of the access token
     * @param tenantId  the tenant the client asked for, or null
     */
    Resolution resolve(UUID userId, UUID sessionId, UUID tenantId);

    /** membershipId is non-null only when a tenant was requested and the user has an active membership in it. */
    record Resolution(boolean sessionActive, UUID membershipId) {}
}