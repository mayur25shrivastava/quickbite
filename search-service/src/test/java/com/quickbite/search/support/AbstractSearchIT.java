package com.quickbite.search.support;

import static io.restassured.RestAssured.given;
import static org.awaitility.Awaitility.await;

import com.quickbite.common.events.EventEnvelope;
import com.quickbite.common.events.EventJson;
import com.quickbite.common.events.EventTypes;
import com.quickbite.common.events.MenuChanged;
import com.quickbite.common.events.Topics;
import io.restassured.response.Response;
import io.restassured.specification.RequestSpecification;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.actuate.observability.AutoConfigureObservability;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * Base class for integration tests: the whole search-service with a real PostgreSQL WITH pgvector and a real Kafka
 * (Testcontainers; needs Docker). Containers start once per test JVM and are shared, so every test indexes its dishes under
 * its OWN restaurant id and searches with that restaurantId filter: tests cannot see each other's dishes.
 */
// Spring Boot switches metric export off in tests; the Prometheus endpoint only exists with this annotation.
@AutoConfigureObservability
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "app.jwt.secret=search-it-secret-search-it-secret-1234",
            "app.jwt.issuer=quickbite-it"
        })
public abstract class AbstractSearchIT {

    protected static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>(
            DockerImageName.parse("pgvector/pgvector:pg16").asCompatibleSubstituteFor("postgres"));
    protected static final KafkaContainer KAFKA = new KafkaContainer("apache/kafka:3.8.1");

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
    }

    @LocalServerPort
    protected int port;

    @Autowired
    protected JdbcTemplate jdbc;

    @Autowired
    protected KafkaTemplate<String, String> kafka;

    /** This test's own restaurant: every dish it indexes belongs to it, and every search is limited to it. */
    protected final UUID restaurantId = UUID.randomUUID();

    protected MenuChanged dish(UUID itemId, String name, String description, String cuisine, String category,
                               String price, boolean available) {
        return new MenuChanged(restaurantId, "Test Kitchen", cuisine, itemId, name, description, new BigDecimal(price),
                category, available);
    }

    protected UUID publish(MenuChanged dish) {
        return publish(dish, Instant.now());
    }

    /** Publishes a MenuChanged event the way the catalog does and waits until the service has processed it. */
    protected UUID publish(MenuChanged dish, Instant occurredAt) {
        EventEnvelope<MenuChanged> event = new EventEnvelope<>(UUID.randomUUID(), EventTypes.MENU_CHANGED, 1, occurredAt,
                "it-" + dish.itemId(), null, dish.itemId().toString(), "catalog-service", dish);
        kafka.send(Topics.MENU_CHANGED, dish.itemId().toString(), EventJson.toJson(event));
        await().atMost(Duration.ofSeconds(60)).untilAsserted(() -> {
            Long n = jdbc.queryForObject("SELECT COUNT(*) FROM processed_events WHERE event_id = ?", Long.class, event.eventId());
            org.assertj.core.api.Assertions.assertThat(n).isEqualTo(1L);
        });
        return event.eventId();
    }

    protected UUID publish(String name, String description, String cuisine, String category, String price, boolean available) {
        UUID itemId = UUID.randomUUID();
        publish(dish(itemId, name, description, cuisine, category, price, available));
        return itemId;
    }

    protected RequestSpecification request() {
        return given().port(port);
    }

    /** GET /api/search limited to this test's restaurant. */
    protected Response search(String q, String mode) {
        return request().queryParam("q", q).queryParam("mode", mode).queryParam("restaurantId", restaurantId).get("/api/search");
    }

    protected long count(String sql, Object... args) {
        Long value = jdbc.queryForObject(sql, Long.class, args);
        return value == null ? 0 : value;
    }
}