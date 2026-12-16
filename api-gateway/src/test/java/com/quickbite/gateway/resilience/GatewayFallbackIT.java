package com.quickbite.gateway.resilience;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.reactive.AutoConfigureWebTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.reactive.server.WebTestClient;

/**
 * The catalog route points at a port where nothing listens. The gateway must answer 503 with its own problem body
 * (the fallback) instead of a raw connection error. No Docker needed (rate limiting is switched off).
 *
 * <p>Runs under {@code mvn verify}.
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "app.jwt.secret=fallback-test-secret-fallback-test-secret-12",
            "app.jwt.issuer=quickbite-it",
            "app.rate-limit.enabled=false",
            "CATALOG_SERVICE_URL=http://127.0.0.1:1"
        })
@AutoConfigureWebTestClient
class GatewayFallbackIT {

    @Autowired
    WebTestClient client;

    @Test
    void unreachableServiceGetsTheFallbackAnswer() {
        client.get().uri("/api/catalog/restaurants")   // public endpoint: no token needed
                .exchange()
                .expectStatus().isEqualTo(503)
                .expectHeader().valueEquals("Retry-After", "5")
                .expectBody()
                .jsonPath("$.status").isEqualTo(503)
                .jsonPath("$.detail").isEqualTo("The service is temporarily unavailable, please retry shortly");
    }

    @Test
    void fallbackCarriesTheCorrelationId() {
        client.get().uri("/api/catalog/restaurants")
                .header("X-Correlation-Id", "corr-123")
                .exchange()
                .expectStatus().isEqualTo(503)
                .expectBody()
                .jsonPath("$.correlationId").isEqualTo("corr-123");
    }
}
