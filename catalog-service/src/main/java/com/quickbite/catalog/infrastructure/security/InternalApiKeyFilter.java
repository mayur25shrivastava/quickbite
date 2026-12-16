package com.quickbite.catalog.infrastructure.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Guards {@code /internal/**} (service-to-service endpoints) with a shared secret in the X-Internal-Api-Key header.
 *
 * <p>Two layers protect these endpoints: the gateway has no route to them (so the outside world cannot reach them),
 * and this key (so another process on the internal network cannot call them casually). If no key is configured,
 * <b>every</b> internal call is rejected: the filter fails closed.
 *
 * <p>Not a Spring bean, for the same reason as the JWT filter: SecurityConfig adds it to the security chain.
 */
public class InternalApiKeyFilter extends OncePerRequestFilter {

    public static final String HEADER = "X-Internal-Api-Key";
    public static final String PATH_PREFIX = "/internal/";

    private static final Logger log = LoggerFactory.getLogger(InternalApiKeyFilter.class);

    private static final String UNAUTHORIZED_BODY =
            "{\"type\":\"about:blank\",\"title\":\"Unauthorized\",\"status\":401,"
                    + "\"detail\":\"A valid internal API key is required\"}";

    private final byte[] expectedKey;

    public InternalApiKeyFilter(String apiKey) {
        this.expectedKey = apiKey == null ? new byte[0] : apiKey.getBytes(StandardCharsets.UTF_8);
        if (this.expectedKey.length == 0) {
            log.warn("app.internal.api-key (env INTERNAL_API_KEY) is not set: all /internal/** requests will be rejected");
        }
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (!request.getRequestURI().startsWith(PATH_PREFIX)) {
            chain.doFilter(request, response);
            return;
        }

        String provided = request.getHeader(HEADER);
        if (expectedKey.length > 0 && provided != null
                // Constant-time comparison: the time taken does not reveal how many leading characters were right.
                && MessageDigest.isEqual(expectedKey, provided.getBytes(StandardCharsets.UTF_8))) {
            chain.doFilter(request, response);
            return;
        }

        response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        response.getWriter().write(UNAUTHORIZED_BODY);
    }
}
