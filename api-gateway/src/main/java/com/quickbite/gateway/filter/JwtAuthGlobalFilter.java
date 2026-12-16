package com.quickbite.gateway.filter;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.quickbite.gateway.security.JwtVerifier;
import com.quickbite.gateway.security.PublicEndpoints;
import com.quickbite.gateway.security.VerifiedToken;
import io.jsonwebtoken.JwtException;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.Ordered;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.http.server.reactive.ServerHttpResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

/**
 * Authenticates requests at the edge.
 *
 * <ol>
 *   <li>Always removes {@code X-User-Id} / {@code X-User-Roles} sent by the client, so identity cannot be spoofed.</li>
 *   <li>Public endpoints pass through.</li>
 *   <li>Everything else needs a valid Bearer access token; otherwise the gateway answers 401 itself and the
 *       request never reaches a downstream service.</li>
 *   <li>For valid tokens, adds {@code X-User-Id} and {@code X-User-Roles} for the downstream service.
 *       The Authorization header is forwarded unchanged, so services can still verify the token themselves.</li>
 * </ol>
 *
 * <p>The gateway only answers "who are you". Role checks ("may you do this") belong to each service.
 */
@Component
public class JwtAuthGlobalFilter implements GlobalFilter, Ordered {

    private static final Logger log = LoggerFactory.getLogger(JwtAuthGlobalFilter.class);
    private static final String BEARER_PREFIX = "Bearer ";

    private final JwtVerifier verifier;
    private final ObjectMapper objectMapper;

    public JwtAuthGlobalFilter(JwtVerifier verifier, ObjectMapper objectMapper) {
        this.verifier = verifier;
        this.objectMapper = objectMapper;
    }

    @Override
    public int getOrder() {
        return CorrelationIdGlobalFilter.ORDER + 100;
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        ServerHttpRequest request = exchange.getRequest();

        ServerHttpRequest.Builder builder = request.mutate().headers(headers -> {
            headers.remove(GatewayHeaders.USER_ID);
            headers.remove(GatewayHeaders.USER_ROLES);
        });

        if (PublicEndpoints.isPublic(request.getMethod(), request.getPath().value())) {
            return chain.filter(exchange.mutate().request(builder.build()).build());
        }

        String authorization = request.getHeaders().getFirst(HttpHeaders.AUTHORIZATION);
        if (authorization == null || !authorization.startsWith(BEARER_PREFIX)) {
            return unauthorized(exchange, "Authentication is required to access this resource");
        }

        VerifiedToken token;
        try {
            token = verifier.verify(authorization.substring(BEARER_PREFIX.length()).trim());
        } catch (JwtException | IllegalArgumentException e) {
            // Log the reason, never the token itself.
            log.debug("Rejected access token: {}", e.getClass().getSimpleName());
            return unauthorized(exchange, "Invalid or expired access token");
        }

        builder.headers(headers -> {
            headers.set(GatewayHeaders.USER_ID, token.userId().toString());
            headers.set(GatewayHeaders.USER_ROLES, String.join(",", token.roles()));
        });
        return chain.filter(exchange.mutate().request(builder.build()).build());
    }

    private Mono<Void> unauthorized(ServerWebExchange exchange, String detail) {
        ServerHttpResponse response = exchange.getResponse();
        response.setStatusCode(HttpStatus.UNAUTHORIZED);
        response.getHeaders().set(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
        response.getHeaders().setContentType(MediaType.APPLICATION_PROBLEM_JSON);

        Map<String, Object> problem = new LinkedHashMap<>();
        problem.put("type", "about:blank");
        problem.put("title", HttpStatus.UNAUTHORIZED.getReasonPhrase());
        problem.put("status", HttpStatus.UNAUTHORIZED.value());
        problem.put("detail", detail);
        Object correlationId = exchange.getAttribute(CorrelationIdGlobalFilter.ATTRIBUTE);
        if (correlationId != null) {
            problem.put("correlationId", correlationId);
        }
        problem.put("timestamp", Instant.now().toString());

        byte[] bytes;
        try {
            bytes = objectMapper.writeValueAsBytes(problem);
        } catch (JsonProcessingException e) {
            return Mono.error(e);
        }
        DataBuffer buffer = response.bufferFactory().wrap(bytes);
        return response.writeWith(Mono.just(buffer));
    }
}
