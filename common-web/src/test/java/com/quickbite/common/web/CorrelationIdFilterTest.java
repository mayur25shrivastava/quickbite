package com.quickbite.common.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class CorrelationIdFilterTest {

    private final CorrelationIdFilter filter = new CorrelationIdFilter();

    private String run(String incomingHeader, MockHttpServletResponse response, AtomicReference<String> mdcSeenByChain)
            throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest();
        if (incomingHeader != null) {
            request.addHeader(CorrelationIdFilter.HEADER, incomingHeader);
        }
        filter.doFilter(request, response, (req, res) -> mdcSeenByChain.set(MDC.get(CorrelationIdFilter.MDC_KEY)));
        return response.getHeader(CorrelationIdFilter.HEADER);
    }

    @Test
    void generatesAnIdWhenTheRequestHasNone() throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicReference<String> seen = new AtomicReference<>();

        String echoed = run(null, response, seen);

        assertThat(echoed).isNotBlank();
        UUID.fromString(echoed); // throws if it is not a UUID
        assertThat(seen.get()).isEqualTo(echoed);
    }

    @Test
    void reusesAValidIncomingId() throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicReference<String> seen = new AtomicReference<>();

        String echoed = run("abc-123", response, seen);

        assertThat(echoed).isEqualTo("abc-123");
        assertThat(seen.get()).isEqualTo("abc-123");
    }

    @Test
    void replacesAnUnsafeIncomingId() throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicReference<String> seen = new AtomicReference<>();

        String echoed = run("bad id\"with{chars}", response, seen);

        assertThat(echoed).isNotEqualTo("bad id\"with{chars}");
        UUID.fromString(echoed);
    }

    @Test
    void clearsTheMdcAfterTheRequest() throws Exception {
        run("abc-123", new MockHttpServletResponse(), new AtomicReference<>());

        assertThat(MDC.get(CorrelationIdFilter.MDC_KEY)).isNull();
    }
}
