package com.stanford.erp.platform.tenancy;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.function.Supplier;

/**
 * Thread-bound request context. It MUST be set before a transaction begins:
 * the transaction manager copies it into the database session at that moment.
 */
public final class ContextHolder {

    private static final ThreadLocal<RequestContext> CTX = new ThreadLocal<>();

    private ContextHolder() {}

    public static RequestContext get() {
        return CTX.get();
    }

    public static void set(RequestContext ctx) {
        CTX.set(ctx);
    }

    public static void clear() {
        CTX.remove();
    }

    /** For background jobs, seeders and tests: run work under an explicit context, then restore. */
    public static <T> T callWith(RequestContext ctx, Supplier<T> work) {
        RequestContext previous = CTX.get();
        CTX.set(ctx);
        try {
            return work.get();
        } finally {
            if (previous == null) {
                CTX.remove();
            } else {
                CTX.set(previous);
            }
        }
    }

    public static void runWith(RequestContext ctx, Runnable work) {
        callWith(ctx, () -> {
            work.run();
            return null;
        });
    }

    /** For endpoints that need a verified tenant. Maps a missing tenant to HTTP 400. */
    public static RequestContext requireTenant() {
        RequestContext ctx = CTX.get();
        if (ctx == null || ctx.tenantId() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "tenant_required");
        }
        return ctx;
    }
}