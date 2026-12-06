package com.stanford.erp;

import static org.assertj.core.api.Assertions.assertThat;

import com.stanford.erp.platform.web.RequestIdFilter;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class RequestIdFilterTest {

    private final RequestIdFilter filter = new RequestIdFilter();

    @Test
    void echoesASafeIncomingId() throws Exception {
        MockHttpServletRequest req = new MockHttpServletRequest();
        req.addHeader("X-Request-Id", "client-req-0001");
        MockHttpServletResponse res = new MockHttpServletResponse();

        filter.doFilter(req, res, new MockFilterChain());

        assertThat(res.getHeader("X-Request-Id")).isEqualTo("client-req-0001");
    }

    @Test
    void replacesMissingOrUnsafeIds() throws Exception {
        MockHttpServletRequest req = new MockHttpServletRequest();
        req.addHeader("X-Request-Id", "has spaces and <script>");
        MockHttpServletResponse res = new MockHttpServletResponse();
        filter.doFilter(req, res, new MockFilterChain());
        assertThat(res.getHeader("X-Request-Id")).matches("^[0-9a-f-]{36}$");

        MockHttpServletResponse res2 = new MockHttpServletResponse();
        filter.doFilter(new MockHttpServletRequest(), res2, new MockFilterChain());
        assertThat(res2.getHeader("X-Request-Id")).matches("^[0-9a-f-]{36}$");
    }

    @Test
    void putsTheIdInTheLogContextOnlyForTheRequest() throws Exception {
        MockHttpServletRequest req = new MockHttpServletRequest();
        req.addHeader("X-Request-Id", "client-req-0002");
        AtomicReference<String> inside = new AtomicReference<>();

        filter.doFilter(req, new MockHttpServletResponse(), (rq, rs) -> inside.set(MDC.get("requestId")));

        assertThat(inside.get()).isEqualTo("client-req-0002");
        assertThat(MDC.get("requestId")).isNull();
    }
}