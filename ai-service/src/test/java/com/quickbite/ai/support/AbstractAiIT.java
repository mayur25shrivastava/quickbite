package com.quickbite.ai.support;

import static io.restassured.RestAssured.given;
import static org.awaitility.Awaitility.await;

import com.quickbite.common.events.EventEnvelope;
import com.quickbite.common.events.EventJson;
import com.quickbite.common.events.EventTypes;
import com.quickbite.common.events.MenuChanged;
import com.quickbite.common.events.Topics;
import io.restassured.http.ContentType;
import io.restassured.response.Response;
import io.restassured.specification.RequestSpecification;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.test.autoconfigure.actuate.observability.AutoConfigureObservability;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * Base class for integration tests: the whole ai-service with a real PostgreSQL WITH pgvector, a real Kafka and a real Redis
 * (Testcontainers; needs Docker), the MOCK model and embedding provider (no network, no key), and a fake order-service.
 * Containers start once per test JVM and are shared, so tests use their own random ids and unique words.
 */
@AutoConfigureObservability
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "app.jwt.secret=" + TestTokens.SECRET,
            "app.jwt.issuer=" + TestTokens.ISSUER,
            "ai.provider=mock",
            "ai.chat.retry-backoff=PT0.01S"
        })
public abstract class AbstractAiIT {

    protected static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>(
            DockerImageName.parse("pgvector/pgvector:pg16").asCompatibleSubstituteFor("postgres"));
    protected static final KafkaContainer KAFKA = new KafkaContainer("apache/kafka:3.8.1");
    protected static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7-alpine").withExposedPorts(6379);
    protected static final FakeOrderServer ORDERS = FakeOrderServer.start();

    static {
        POSTGRES.start();
        KAFKA.start();
        REDIS.start();
    }

    @DynamicPropertySource
    static void containerProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.kafka.bootstrap-servers", KAFKA::getBootstrapServers);
        registry.add("spring.data.redis.host", REDIS::getHost);
        registry.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379));
        registry.add("ai.order-service.base-url", ORDERS::baseUrl);
    }

    @LocalServerPort
    protected int port;

    @Autowired
    protected JdbcTemplate jdbc;

    @Autowired
    protected KafkaTemplate<String, String> kafka;

    protected final UUID userId = UUID.randomUUID();
    protected final String userToken = TestTokens.forUser(userId, "CUSTOMER");

    protected RequestSpecification as(String token) {
        return given().port(port).contentType(ContentType.JSON).header("Authorization", "Bearer " + token);
    }

    protected Response ask(String token, String message) {
        return as(token).body(Map.of("message", message)).post("/api/ai/chat");
    }

    /** Publishes a MenuChanged event the way the catalog does, and waits until the knowledge base holds the item. */
    protected UUID publishMenuItem(UUID itemId, String restaurant, String name, String description, boolean available) {
        MenuChanged payload = new MenuChanged(UUID.randomUUID(), restaurant, "Italian", itemId, name, description,
                new BigDecimal("249.00"), "main", available);
        EventEnvelope<MenuChanged> event = EventEnvelope.of(
                EventTypes.MENU_CHANGED, itemId.toString(), "catalog-service", "it-" + itemId, null, payload);
        kafka.send(Topics.MENU_CHANGED, itemId.toString(), EventJson.toJson(event));
        await().atMost(Duration.ofSeconds(60)).untilAsserted(() -> {
            Long n = jdbc.queryForObject("SELECT COUNT(*) FROM processed_events WHERE event_id = ?", Long.class, event.eventId());
            org.assertj.core.api.Assertions.assertThat(n).isEqualTo(1L);
        });
        return event.eventId();
    }

    protected long count(String sql, Object... args) {
        Long value = jdbc.queryForObject(sql, Long.class, args);
        return value == null ? 0 : value;
    }
}
