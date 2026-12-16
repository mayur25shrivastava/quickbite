package com.quickbite.orders.observability;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.quickbite.orders.support.TestTokens;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.autoconfigure.actuate.observability.AutoConfigureObservability;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;

/**
 * What Prometheus scrapes. Spring Boot switches metric export off in tests, so {@code @AutoConfigureObservability}
 * turns it back on. The service is started with its own PostgreSQL and with Kafka switched off (no listeners, no
 * poller), so it cannot disturb the other integration tests that share a Kafka broker.
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "app.jwt.secret=" + TestTokens.SECRET,
            "app.outbox.enabled=false",
            "spring.kafka.listener.auto-startup=false",
            "spring.kafka.admin.auto-create=false",
            "spring.kafka.bootstrap-servers=localhost:1"
        })
@AutoConfigureObservability
class PrometheusEndpointIT {

    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    static {
        POSTGRES.start();
    }

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @LocalServerPort
    private int port;

    private String scrape() {
        return given().port(port).get("/actuator/prometheus").then().statusCode(200).extract().asString();
    }

    @Test
    void prometheusCanScrapeWithoutAToken() {
        given().port(port).get("/actuator/prometheus").then().statusCode(200);
    }

    @Test
    void everySeriesCarriesTheApplicationLabel() {
        assertThat(scrape()).contains("application=\"order-service\"");
    }

    @Test
    void exposesJvmHttpOutboxAndResilienceSeries() {
        // Scrapes of /actuator are deliberately not observed (they would flood the metrics and traces), so make real
        // requests. A request is recorded just AFTER its response is sent, so wait until the series shows up.
        await().atMost(Duration.ofSeconds(15)).pollInterval(Duration.ofMillis(300)).untilAsserted(() -> {
            given().port(port).get("/api/orders");
            assertThat(scrape()).contains("http_server_requests_seconds_bucket");   // histogram buckets: p95/p99 in Grafana
        });

        assertThat(scrape())
                .contains("jvm_memory_used_bytes")
                .contains("outbox_pending")                         // the backlog gauge
                .contains("resilience4j_circuitbreaker_state");     // the catalog breaker
    }
}