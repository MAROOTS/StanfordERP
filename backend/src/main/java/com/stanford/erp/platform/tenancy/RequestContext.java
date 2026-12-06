package com.stanford.erp.platform.tenancy;

import java.util.UUID;

/** Verified identity of the current request. tenantId is null until a membership has been verified. */
public record RequestContext(UUID userId, UUID tenantId, UUID membershipId) {}