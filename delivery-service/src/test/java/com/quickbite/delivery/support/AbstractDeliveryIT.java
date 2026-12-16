package com.quickbite.delivery.support;

import static io.restassured.RestAssured.given;

import io.restassured.http.ContentType;
import io.restassured.specification.RequestSpecification;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.kafka.KafkaContainer;

/**
 * Base class for integration tests: the whole delivery service with a real PostgreSQL and a real Kafka (Testcontainers;
 * needs Docker). Containers start once per test JVM and are shared; tests use fresh random ids and must not assume
 * that no OTHER courier exists, so they only check their own couriers and orders.
 * Runs under {@code mvn verify} (failsafe picks up *IT classes).
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "app.jwt.secret=" + TestTokens.SECRET,
            "app.jwt.issuer=" + TestTokens.ISSUER,
            "app.outbox.poll-interval-ms=200",
            // Tests move couriers by calling LocationSimulator.pingActiveDeliveries() themselves.
            "app.tracking.simulator-enabled=false"
        })
public abstract class AbstractDeliveryIT {

    protected static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");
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

    protected RequestSpecification as(String token) {
        return given().port(port).contentType(ContentType.JSON).header("Authorization", "Bearer " + token);
    }

    protected long count(String sql, Object... args) {
        Long value = jdbc.queryForObject(sql, Long.class, args);
        return value == null ? 0 : value;
    }
}
