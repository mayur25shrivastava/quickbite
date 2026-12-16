package com.quickbite.gateway.config;

import java.util.Arrays;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.http.server.reactive.ServerHttpResponse;
import org.springframework.web.server.WebFilter;

/**
 * Answers browser CORS at the edge, before routing and before any token check.
 * <ul>
 *   <li>Preflight (OPTIONS + Origin + Access-Control-Request-Method) from an allowed origin: 200 with the Access-Control-* headers.</li>
 *   <li>Preflight from any other origin: 403.</li>
 *   <li>Normal request from an allowed origin: passes on, with Access-Control-Allow-Origin added to the response.</li>
 * </ul>
 * Origins come from {@code CORS_ALLOWED_ORIGINS} (comma-separated).
 */
@Configuration(proxyBeanMethods = false)
public class CorsConfig {

    private static final String METHODS = "GET, POST, PUT, PATCH, DELETE, OPTIONS";

    @Bean
    @Order(Ordered.HIGHEST_PRECEDENCE)
    public WebFilter corsFilter(@Value("${CORS_ALLOWED_ORIGINS:http://localhost:5173}") String origins) {
        List<String> allowed = Arrays.stream(origins.split(",")).map(String::trim).filter(s -> !s.isEmpty()).toList();

        return (exchange, chain) -> {
            ServerHttpRequest request = exchange.getRequest();
            ServerHttpResponse response = exchange.getResponse();
            String origin = request.getHeaders().getOrigin();
            if (origin == null) {
                return chain.filter(exchange);                       // not a browser cross-origin call
            }
            boolean originAllowed = allowed.contains(origin);
            boolean preflight = HttpMethod.OPTIONS.equals(request.getMethod())
                    && request.getHeaders().getFirst(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD) != null;
            response.getHeaders().add(HttpHeaders.VARY, HttpHeaders.ORIGIN);

            if (preflight) {
                if (!originAllowed) {
                    response.setStatusCode(HttpStatus.FORBIDDEN);
                    return response.setComplete();
                }
                HttpHeaders out = response.getHeaders();
                out.set(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, origin);
                out.set(HttpHeaders.ACCESS_CONTROL_ALLOW_METHODS, METHODS);
                String requested = request.getHeaders().getFirst(HttpHeaders.ACCESS_CONTROL_REQUEST_HEADERS);
                out.set(HttpHeaders.ACCESS_CONTROL_ALLOW_HEADERS, requested != null ? requested : "*");
                out.set(HttpHeaders.ACCESS_CONTROL_MAX_AGE, "3600");
                response.setStatusCode(HttpStatus.OK);
                return response.setComplete();
            }
            if (originAllowed) {
                response.getHeaders().set(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, origin);
                response.getHeaders().set(HttpHeaders.ACCESS_CONTROL_EXPOSE_HEADERS, "X-Correlation-Id");
            }
            return chain.filter(exchange);
        };
    }
}