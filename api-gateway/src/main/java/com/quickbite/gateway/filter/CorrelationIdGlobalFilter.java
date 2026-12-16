package com.quickbite.gateway.filter;

import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.Ordered;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

/**
 * Gives every request a correlation id: it is forwarded to the downstream service and returned to the client.
 * A client-supplied id is only accepted if it looks like a safe token; otherwise a new one is generated.
 */
@Component
public class CorrelationIdGlobalFilter implements GlobalFilter, Ordered {

    /** Exchange attribute holding the correlation id, for other filters (e.g. error responses). */
    public static final String ATTRIBUTE = "quickbite.correlationId";

    /** Runs before JwtAuthGlobalFilter so that even rejected requests carry a correlation id. */
    public static final int ORDER = -300;

    private static final Pattern SAFE_ID = Pattern.compile("^[A-Za-z0-9._-]{1,64}$");

    @Override
    public int getOrder() {
        return ORDER;
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        String incoming = exchange.getRequest().getHeaders().getFirst(GatewayHeaders.CORRELATION_ID);
        String correlationId = (incoming != null && SAFE_ID.matcher(incoming).matches())
                ? incoming
                : UUID.randomUUID().toString();

        exchange.getAttributes().put(ATTRIBUTE, correlationId);

        // Set just before the response is sent, so it overrides any copy the downstream service returned
        // (which would otherwise produce a duplicate header).
        exchange.getResponse().beforeCommit(() -> {
            exchange.getResponse().getHeaders().set(GatewayHeaders.CORRELATION_ID, correlationId);
            return Mono.empty();
        });

        ServerHttpRequest request = exchange.getRequest().mutate()
                .header(GatewayHeaders.CORRELATION_ID, correlationId)
                .build();
        return chain.filter(exchange.mutate().request(request).build());
    }
}
