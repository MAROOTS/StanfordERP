package com.stanford.erp;

import static org.assertj.core.api.Assertions.assertThat;

import com.stanford.erp.platform.web.RateLimitFilter;
import com.stanford.erp.platform.web.RateLimitProperties;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class RateLimitFilterTest {

    private final AtomicLong now = new AtomicLong(1_000_000);

    private MockHttpServletResponse call(RateLimitFilter filter, String method, String path, String ip)
            throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest(method, path);
        request.setRemoteAddr(ip);
        MockHttpServletResponse response = new MockHttpServletResponse();
        filter.doFilter(request, response, new MockFilterChain());
        return response;
    }

    @Test
    void blocksAfterTheLimitAndRecoversInTheNextWindow() throws Exception {
        RateLimitFilter filter = new RateLimitFilter(new RateLimitProperties(true, 3, 2), now::get);

        for (int i = 0; i < 3; i++) {
            assertThat(call(filter, "POST", "/api/v1/auth/login", "10.0.0.1").getStatus()).isEqualTo(200);
        }
        MockHttpServletResponse blocked = call(filter, "POST", "/api/v1/auth/login", "10.0.0.1");
        assertThat(blocked.getStatus()).isEqualTo(429);
        assertThat(blocked.getHeader("Retry-After")).isNotNull();
        assertThat(blocked.getContentAsString()).contains("rate_limited");

        now.addAndGet(60_001);
        assertThat(call(filter, "POST", "/api/v1/auth/login", "10.0.0.1").getStatus()).isEqualTo(200);
    }

    @Test
    void limitsArePerClientAndPerGroup() throws Exception {
        RateLimitFilter filter = new RateLimitFilter(new RateLimitProperties(true, 1, 1), now::get);

        assertThat(call(filter, "POST", "/api/v1/auth/login", "10.0.0.1").getStatus()).isEqualTo(200);
        assertThat(call(filter, "POST", "/api/v1/auth/login", "10.0.0.1").getStatus()).isEqualTo(429);
        assertThat(call(filter, "POST", "/api/v1/auth/login", "10.0.0.2").getStatus()).isEqualTo(200);       // other client
        assertThat(call(filter, "POST", "/api/v1/auth/password-reset/request", "10.0.0.1").getStatus())
                .isEqualTo(200);                                                                              // other group
    }

    @Test
    void ignoresOtherPathsMethodsAndWhenDisabled() throws Exception {
        RateLimitFilter strict = new RateLimitFilter(new RateLimitProperties(true, 1, 1), now::get);
        for (int i = 0; i < 5; i++) {
            assertThat(call(strict, "GET", "/api/v1/auth/login", "10.0.0.1").getStatus()).isEqualTo(200);
            assertThat(call(strict, "POST", "/api/v1/companies", "10.0.0.1").getStatus()).isEqualTo(200);
        }

        RateLimitFilter off = new RateLimitFilter(new RateLimitProperties(false, 1, 1), now::get);
        for (int i = 0; i < 5; i++) {
            assertThat(call(off, "POST", "/api/v1/auth/login", "10.0.0.1").getStatus()).isEqualTo(200);
        }
    }
}