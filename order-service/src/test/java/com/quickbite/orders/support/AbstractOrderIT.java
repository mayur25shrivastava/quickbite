package com.quickbite.orders.support;

import static io.restassured.RestAssured.given;

import io.restassured.http.ContentType;
import io.restassured.response.Response;
import io.restassured.specification.RequestSpecification;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.kafka.KafkaContainer;

/**
 * Base class for integration tests that need the whole service with a real PostgreSQL and a real Kafka
 * (Testcontainers; needs Docker), and a fake catalog-service. The containers start once per test JVM and are shared by
 * all subclasses, so tests must not depend on an empty database: each test works with its own random ids.
 *
 * <p>Runs under {@code mvn verify} (failsafe picks up *IT classes).
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "app.jwt.secret=" + TestTokens.SECRET,
            "app.jwt.issuer=" + TestTokens.ISSUER,
            "app.catalog.read-timeout=PT1S",
            "app.outbox.poll-interval-ms=200",
            // The breaker is tested in ResilientCatalogClientTest. Here many tests make the fake catalog fail on purpose
            // and the next test must find the catalog usable again, so the breaker must not open (huge window).
            "app.resilience.catalog.window-size=100000",
            "app.resilience.catalog.minimum-calls=100000",
            "app.resilience.catalog.retry-initial-backoff=PT0.01S"
        })
public abstract class AbstractOrderIT {

    protected static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");
    protected static final KafkaContainer KAFKA = new KafkaContainer("apache/kafka:3.8.1");
    protected static final FakeCatalogServer CATALOG = FakeCatalogServer.start();

    static {
        POSTGRES.start();
        KAFKA.start();
    }

    @DynamicPropertySource
    static void containerProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.kafka.bootstrap-servers", KAFKA::getBootstrapServers);
        registry.add("app.catalog.base-url", CATALOG::baseUrl);
    }

    @LocalServerPort
    protected int port;

    @Autowired
    protected JdbcTemplate jdbc;

    protected final UUID customerId = UUID.randomUUID();
    protected final String customerToken = TestTokens.forUser(customerId, "CUSTOMER");

    @AfterEach
    void resetCatalog() {
        CATALOG.setMode(FakeCatalogServer.Mode.NORMAL);
    }

    protected RequestSpecification anonymous() {
        return given().port(port).contentType(ContentType.JSON);
    }

    protected RequestSpecification as(String token) {
        return anonymous().header("Authorization", "Bearer " + token);
    }

    /** Body of a place-order request. */
    protected static Map<String, Object> orderBody(UUID restaurantId, Map<UUID, Integer> items) {
        List<Map<String, Object>> lines = new ArrayList<>();
        items.forEach((itemId, qty) -> lines.add(Map.of("itemId", itemId.toString(), "qty", qty)));
        return Map.of("restaurantId", restaurantId.toString(), "items", lines, "deliveryAddress", "12 Lake Road");
    }

    protected Response placeOrder(String token, String idempotencyKey, Map<String, Object> body) {
        return as(token).header("Idempotency-Key", idempotencyKey).body(body).post("/api/orders");
    }

    protected static String newKey() {
        return "it-" + UUID.randomUUID();
    }

    protected long count(String sql, Object... args) {
        Long value = jdbc.queryForObject(sql, Long.class, args);
        return value == null ? 0 : value;
    }
}
