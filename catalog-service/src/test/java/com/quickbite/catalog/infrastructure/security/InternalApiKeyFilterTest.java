package com.quickbite.catalog.infrastructure.security;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class InternalApiKeyFilterTest {

    private static final String KEY = "s3cret-internal-key";

    private record Outcome(MockHttpServletResponse response, boolean reachedController) {
    }

    private static Outcome call(String configuredKey, String path, String headerValue) throws Exception {
        InternalApiKeyFilter filter = new InternalApiKeyFilter(configuredKey);
        MockHttpServletRequest request = new MockHttpServletRequest("POST", path);
        if (headerValue != null) {
            request.addHeader(InternalApiKeyFilter.HEADER, headerValue);
        }
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();
        filter.doFilter(request, response, chain);
        return new Outcome(response, chain.getRequest() != null);
    }

    @Test
    void correctKeyPasses() throws Exception {
        Outcome outcome = call(KEY, "/internal/inventory/reservations", KEY);

        assertThat(outcome.reachedController()).isTrue();
        assertThat(outcome.response().getStatus()).isEqualTo(200);
    }

    @Test
    void missingKeyIsRejected() throws Exception {
        Outcome outcome = call(KEY, "/internal/inventory/reservations", null);

        assertThat(outcome.reachedController()).isFalse();
        assertThat(outcome.response().getStatus()).isEqualTo(401);
        assertThat(outcome.response().getContentType()).startsWith("application/problem+json");
        assertThat(outcome.response().getContentAsString()).contains("\"status\":401");
    }

    @Test
    void wrongKeyIsRejected() throws Exception {
        Outcome outcome = call(KEY, "/internal/inventory/reservations", "nope");

        assertThat(outcome.reachedController()).isFalse();
        assertThat(outcome.response().getStatus()).isEqualTo(401);
    }

    @Test
    void keyThatIsOnlyAPrefixIsRejected() throws Exception {
        Outcome outcome = call(KEY, "/internal/inventory/reservations", KEY.substring(0, 5));

        assertThat(outcome.reachedController()).isFalse();
    }

    @Test
    void notConfiguredKeyRejectsEverythingEvenAnEmptyHeader() throws Exception {
        assertThat(call("", "/internal/x", "").reachedController()).isFalse();
        assertThat(call(null, "/internal/x", "anything").reachedController()).isFalse();
        assertThat(call("", "/internal/x", null).response().getStatus()).isEqualTo(401);
    }

    @Test
    void publicPathsAreNotChecked() throws Exception {
        Outcome outcome = call(KEY, "/api/catalog/restaurants", null);

        assertThat(outcome.reachedController()).isTrue();
        assertThat(outcome.response().getStatus()).isEqualTo(200);
    }

    @Test
    void lookAlikePathIsNotTreatedAsInternal() throws Exception {
        // "/internals" does not start with "/internal/", so the filter does not apply (and the route does not exist).
        assertThat(call(KEY, "/internals/x", null).reachedController()).isTrue();
    }
}
