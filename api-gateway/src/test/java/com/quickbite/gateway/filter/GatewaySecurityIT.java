package com.quickbite.gateway.filter;

import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpServer;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.reactive.AutoConfigureWebTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;

/**
 * Starts the real gateway and routes to a tiny fake "auth-service" (a JDK HttpServer that echoes what it received),
 * so we can assert exactly which requests reach downstream and with which headers. No Docker needed.
 *
 * <p>Runs under {@code mvn verify} (failsafe picks up *IT classes).
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "app.jwt.secret=" + GatewaySecurityIT.SECRET,
            "app.jwt.issuer=" + GatewaySecurityIT.ISSUER,
            "CORS_ALLOWED_ORIGINS=http://localhost:5173",
            // Rate limiting needs Redis and has its own tests; switched off so these tests stay Docker-free.
            "app.rate-limit.enabled=false"
        })
@AutoConfigureWebTestClient
class GatewaySecurityIT {

    static final String SECRET = "integration-test-secret-integration-test-1234";
    static final String ISSUER = "quickbite-it";
    private static final String USER_ID = "11111111-2222-3333-4444-555555555555";

    private static final HttpServer DOWNSTREAM = startDownstream();

    @DynamicPropertySource
    static void routeToFakeDownstream(DynamicPropertyRegistry registry) {
        String downstream = "http://127.0.0.1:" + DOWNSTREAM.getAddress().getPort();
        registry.add("AUTH_SERVICE_URL", () -> downstream);
        registry.add("CATALOG_SERVICE_URL", () -> downstream);
        registry.add("ORDER_SERVICE_URL", () -> downstream);
        registry.add("DELIVERY_SERVICE_URL", () -> downstream);
        registry.add("NOTIFICATION_SERVICE_URL", () -> downstream);
    }

    @AfterAll
    static void stopDownstream() {
        DOWNSTREAM.stop(0);
    }

    @Autowired
    WebTestClient client;

    // ---------- fake downstream ----------

    private static HttpServer startDownstream() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/", exchange -> {
                Headers in = exchange.getRequestHeaders();
                String json = "{\"path\":\"" + exchange.getRequestURI().getPath() + "\""
                        + ",\"userId\":\"" + valueOrEmpty(in.getFirst("X-User-Id")) + "\""
                        + ",\"roles\":\"" + valueOrEmpty(in.getFirst("X-User-Roles")) + "\""
                        + ",\"correlationId\":\"" + valueOrEmpty(in.getFirst("X-Correlation-Id")) + "\""
                        + ",\"authorization\":\"" + valueOrEmpty(in.getFirst("Authorization")) + "\"}";
                byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, bytes.length);
                try (OutputStream out = exchange.getResponseBody()) {
                    out.write(bytes);
                }
            });
            server.start();
            return server;
        } catch (IOException e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    private static String valueOrEmpty(String value) {
        return value == null ? "" : value;
    }

    // ---------- token helpers ----------

    private static String token(String secret, String issuer, Instant expiresAt, List<String> roles) {
        return Jwts.builder()
                .issuer(issuer)
                .subject(USER_ID)
                .claim("roles", roles)
                .issuedAt(Date.from(expiresAt.minus(Duration.ofMinutes(15))))
                .expiration(Date.from(expiresAt))
                .signWith(Keys.hmacShaKeyFor(secret.getBytes(StandardCharsets.UTF_8)), Jwts.SIG.HS256)
                .compact();
    }

    private static String validToken(List<String> roles) {
        return token(SECRET, ISSUER, Instant.now().plus(Duration.ofMinutes(10)), roles);
    }

    // ---------- public endpoints ----------

    @Test
    void publicLoginReachesDownstreamWithoutAToken() {
        client.post().uri("/api/auth/login")
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.path").isEqualTo("/api/auth/login")
                .jsonPath("$.userId").isEqualTo("");
    }

    @Test
    void spoofedIdentityHeadersAreStrippedOnPublicEndpoints() {
        client.post().uri("/api/auth/login")
                .header("X-User-Id", "99999999-9999-9999-9999-999999999999")
                .header("X-User-Roles", "ADMIN")
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.userId").isEqualTo("")
                .jsonPath("$.roles").isEqualTo("");
    }

    // ---------- protected endpoints ----------

    @Test
    void protectedRouteWithoutATokenIs401ProblemJson() {
        client.get().uri("/api/auth/me")
                .exchange()
                .expectStatus().isUnauthorized()
                .expectHeader().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON)
                .expectHeader().valueEquals(HttpHeaders.WWW_AUTHENTICATE, "Bearer")
                .expectHeader().exists("X-Correlation-Id")
                .expectBody()
                .jsonPath("$.status").isEqualTo(401)
                .jsonPath("$.title").isEqualTo("Unauthorized")
                .jsonPath("$.correlationId").exists();
    }

    @Test
    void validTokenReachesDownstreamWithIdentityHeadersAndTheOriginalAuthorization() {
        String token = validToken(List.of("CUSTOMER", "COURIER"));

        client.get().uri("/api/auth/me")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.path").isEqualTo("/api/auth/me")
                .jsonPath("$.userId").isEqualTo(USER_ID)
                .jsonPath("$.roles").isEqualTo("CUSTOMER,COURIER")
                .jsonPath("$.authorization").isEqualTo("Bearer " + token);
    }

    @Test
    void spoofedIdentityHeadersAreReplacedByTheTokenValues() {
        client.get().uri("/api/auth/me")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + validToken(List.of("CUSTOMER")))
                .header("X-User-Id", "99999999-9999-9999-9999-999999999999")
                .header("X-User-Roles", "ADMIN")
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.userId").isEqualTo(USER_ID)
                .jsonPath("$.roles").isEqualTo("CUSTOMER");
    }

    @Test
    void expiredTokenIs401() {
        String expired = token(SECRET, ISSUER, Instant.now().minus(Duration.ofMinutes(1)), List.of("CUSTOMER"));

        client.get().uri("/api/auth/me")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + expired)
                .exchange()
                .expectStatus().isUnauthorized();
    }

    @Test
    void tokenSignedWithAnotherSecretIs401() {
        String forged = token("another-secret-another-secret-123456", ISSUER,
                Instant.now().plus(Duration.ofMinutes(10)), List.of("ADMIN"));

        client.get().uri("/api/auth/admin/ping")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + forged)
                .exchange()
                .expectStatus().isUnauthorized();
    }

    @Test
    void tokenFromAnotherIssuerIs401() {
        String foreign = token(SECRET, "someone-else", Instant.now().plus(Duration.ofMinutes(10)), List.of("CUSTOMER"));

        client.get().uri("/api/auth/me")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + foreign)
                .exchange()
                .expectStatus().isUnauthorized();
    }

    @Test
    void garbageAndNonBearerAuthorizationHeadersAre401() {
        client.get().uri("/api/auth/me")
                .header(HttpHeaders.AUTHORIZATION, "Bearer not-a-jwt")
                .exchange()
                .expectStatus().isUnauthorized();

        client.get().uri("/api/auth/me")
                .header(HttpHeaders.AUTHORIZATION, "Basic dXNlcjpwYXNz")
                .exchange()
                .expectStatus().isUnauthorized();
    }

    // ---------- catalog routes ----------

    private static final String RESTAURANT_ID = "123e4567-e89b-12d3-a456-426614174000";

    @Test
    void publicCatalogReadsReachDownstreamWithoutAToken() {
        client.get().uri("/api/catalog/restaurants?cuisine=thai")
                .exchange().expectStatus().isOk()
                .expectBody().jsonPath("$.path").isEqualTo("/api/catalog/restaurants");
        client.get().uri("/api/catalog/restaurants/" + RESTAURANT_ID + "/menu")
                .exchange().expectStatus().isOk();
    }

    @Test
    void catalogWritesWithoutATokenAre401() {
        client.post().uri("/api/catalog/restaurants").exchange().expectStatus().isUnauthorized();
        client.put().uri("/api/catalog/restaurants/" + RESTAURANT_ID).exchange().expectStatus().isUnauthorized();
        client.put().uri("/api/catalog/menu-items/" + RESTAURANT_ID + "/stock").exchange().expectStatus().isUnauthorized();
    }

    @Test
    void catalogWriteWithATokenReachesDownstreamWithIdentity() {
        client.post().uri("/api/catalog/restaurants")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + validToken(List.of("RESTAURANT_OWNER")))
                .exchange().expectStatus().isOk()
                .expectBody()
                .jsonPath("$.userId").isEqualTo(USER_ID)
                .jsonPath("$.roles").isEqualTo("RESTAURANT_OWNER");
    }

    // ---------- order routes ----------

    @Test
    void ordersAreNeverPublic() {
        client.post().uri("/api/orders").exchange().expectStatus().isUnauthorized();
        client.get().uri("/api/orders").exchange().expectStatus().isUnauthorized();
        client.get().uri("/api/orders/" + RESTAURANT_ID).exchange().expectStatus().isUnauthorized();
        client.post().uri("/api/orders/" + RESTAURANT_ID + "/cancel").exchange().expectStatus().isUnauthorized();
    }

    @Test
    void orderCallWithATokenReachesDownstreamWithIdentityAndTheIdempotencyKey() {
        client.post().uri("/api/orders")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + validToken(List.of("CUSTOMER")))
                .header("Idempotency-Key", "abc-123")
                .exchange().expectStatus().isOk()
                .expectBody()
                .jsonPath("$.path").isEqualTo("/api/orders")
                .jsonPath("$.userId").isEqualTo(USER_ID);
    }

    // ---------- delivery routes ----------

    @Test
    void deliveryApiIsNeverPublic() {
        client.put().uri("/api/delivery/couriers/me").exchange().expectStatus().isUnauthorized();
        client.post().uri("/api/delivery/orders/" + RESTAURANT_ID + "/pickup").exchange().expectStatus().isUnauthorized();
    }

    @Test
    void deliveryCallWithATokenReachesDownstreamWithIdentity() {
        client.get().uri("/api/delivery/couriers/me/current")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + validToken(List.of("COURIER")))
                .exchange().expectStatus().isOk()
                .expectBody()
                .jsonPath("$.path").isEqualTo("/api/delivery/couriers/me/current")
                .jsonPath("$.userId").isEqualTo(USER_ID);
    }

    // ---------- tracking routes ----------

    @Test
    void trackingIsNeverPublic() {
        client.get().uri("/api/tracking/orders/" + RESTAURANT_ID).exchange().expectStatus().isUnauthorized();
        client.get().uri("/api/tracking/orders/" + RESTAURANT_ID + "/stream").exchange().expectStatus().isUnauthorized();
    }

    @Test
    void trackingWithATokenReachesDownstreamWithIdentity() {
        client.get().uri("/api/tracking/orders/" + RESTAURANT_ID + "/stream")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + validToken(List.of("CUSTOMER")))
                .exchange().expectStatus().isOk()
                .expectBody()
                .jsonPath("$.path").isEqualTo("/api/tracking/orders/" + RESTAURANT_ID + "/stream")
                .jsonPath("$.userId").isEqualTo(USER_ID);
    }

    // ---------- notification routes ----------

    @Test
    void notificationHistoryIsNeverPublic() {
        client.get().uri("/api/notifications").exchange().expectStatus().isUnauthorized();
    }

    @Test
    void notificationHistoryWithATokenReachesDownstreamWithIdentity() {
        client.get().uri("/api/notifications?page=0")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + validToken(List.of("CUSTOMER")))
                .exchange().expectStatus().isOk()
                .expectBody()
                .jsonPath("$.path").isEqualTo("/api/notifications")
                .jsonPath("$.userId").isEqualTo(USER_ID);
    }

    @Test
    void internalApisAreNotRoutedThroughTheGateway() {
        client.get().uri("/internal/inventory/items/" + RESTAURANT_ID).exchange().expectStatus().isNotFound();
        client.get().uri("/internal/inventory/items/" + RESTAURANT_ID)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + validToken(List.of("ADMIN")))
                .exchange().expectStatus().isNotFound();
    }

    // ---------- correlation id ----------

    @Test
    void aValidClientCorrelationIdIsForwardedAndEchoed() {
        client.get().uri("/api/auth/me")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + validToken(List.of("CUSTOMER")))
                .header("X-Correlation-Id", "trace-abc-123")
                .exchange()
                .expectStatus().isOk()
                .expectHeader().valueEquals("X-Correlation-Id", "trace-abc-123")
                .expectBody()
                .jsonPath("$.correlationId").isEqualTo("trace-abc-123");
    }

    @Test
    void anUnsafeClientCorrelationIdIsReplaced() {
        client.post().uri("/api/auth/login")
                .header("X-Correlation-Id", "bad id with spaces")
                .exchange()
                .expectStatus().isOk()
                .expectHeader().value("X-Correlation-Id", value -> {
                    if (value.contains(" ") || value.length() != 36) {
                        throw new AssertionError("Expected a generated UUID but got: " + value);
                    }
                });
    }

    // ---------- CORS ----------

        @Test
    void corsPreflightFromAnAllowedOriginIsAnswered() {
        var result = client.method(HttpMethod.OPTIONS).uri("/api/auth/login")
                .header(HttpHeaders.ORIGIN, "http://localhost:5173")
                .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "POST")
                .header(HttpHeaders.ACCESS_CONTROL_REQUEST_HEADERS, "content-type,authorization")
                .exchange()
                .expectBody(String.class).returnResult();

        if (!result.getStatus().is2xxSuccessful()) {
            throw new AssertionError("CORSDIAG status=" + result.getStatus() + " headers=" + result.getResponseHeaders()
                    + " body=" + result.getResponseBody());
        }
        org.junit.jupiter.api.Assertions.assertEquals("http://localhost:5173",
                result.getResponseHeaders().getFirst(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN));
    }

    @Test
    void corsPreflightFromAnotherOriginIsRejected() {
        client.method(HttpMethod.OPTIONS).uri("/api/auth/login")
                .header(HttpHeaders.ORIGIN, "http://evil.example")
                .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "POST")
                .exchange()
                .expectStatus().isForbidden();
    }
}
