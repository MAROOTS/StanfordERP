package com.stanford.erp.platform.web;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.LongSupplier;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Per-client limits on the endpoints that anyone can call without a session. In-memory and per instance:
 * enough for a single node. A shared (Redis) limiter replaces it when the API scales out.
 * Behind a proxy, set FORWARD_HEADERS_STRATEGY=framework so the client address is the real one.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
public class RateLimitFilter extends OncePerRequestFilter {

    private static final long WINDOW_MS = 60_000;
    private static final int SWEEP_EVERY = 500;

    private static final Map<String, String> GROUPS = Map.of(
            "/api/v1/auth/login", "auth",
            "/api/v1/auth/refresh", "auth",
            "/api/v1/auth/password-reset/request", "recovery",
            "/api/v1/auth/password-reset/confirm", "recovery",
            "/api/v1/auth/invitations/preview", "recovery",
            "/api/v1/auth/invitations/accept", "recovery");

    private static final class Window {
        volatile long startedAt;
        int count;
    }

    private final RateLimitProperties props;
    private final LongSupplier clock;
    private final ConcurrentHashMap<String, Window> windows = new ConcurrentHashMap<>();
    private final AtomicInteger sinceSweep = new AtomicInteger();

    @Autowired
    public RateLimitFilter(RateLimitProperties props) {
        this(props, System::currentTimeMillis);
    }

    public RateLimitFilter(RateLimitProperties props, LongSupplier clock) {
        this.props = props;
        this.clock = clock;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !props.enabled()
                || !"POST".equals(request.getMethod())
                || !GROUPS.containsKey(request.getRequestURI());
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String group = GROUPS.get(request.getRequestURI());
        int limit = "auth".equals(group) ? props.authPerMinute() : props.recoveryPerMinute();
        long now = clock.getAsLong();

        Window window = windows.computeIfAbsent(group + ":" + request.getRemoteAddr(), k -> new Window());
        boolean allowed;
        long retryAfterSeconds;
        synchronized (window) {
            if (now - window.startedAt >= WINDOW_MS) {
                window.startedAt = now;
                window.count = 0;
            }
            window.count++;
            allowed = window.count <= limit;
            retryAfterSeconds = Math.max(1, (window.startedAt + WINDOW_MS - now + 999) / 1000);
        }
        sweep(now);

        if (!allowed) {
            response.setStatus(429);
            response.setHeader("Retry-After", String.valueOf(retryAfterSeconds));
            response.setContentType("application/json");
            response.getWriter().write("{\"error\":\"rate_limited\"}");
            return;
        }
        chain.doFilter(request, response);
    }

    private void sweep(long now) {
        if (sinceSweep.incrementAndGet() % SWEEP_EVERY == 0) {
            windows.entrySet().removeIf(e -> now - e.getValue().startedAt > 2 * WINDOW_MS);
        }
    }
}