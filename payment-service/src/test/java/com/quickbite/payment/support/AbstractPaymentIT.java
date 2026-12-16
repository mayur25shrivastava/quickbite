package com.quickbite.payment.support;

import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.kafka.KafkaContainer;

/**
 * Base class for integration tests: the whole payment service with a real PostgreSQL and a real Kafka (Testcontainers;
 * needs Docker). Containers start once per test JVM and are shared; tests use fresh random order ids.
 * Runs under {@code mvn verify} (failsafe picks up *IT classes).
 */
// The breaker has its own unit test. Here tok_timeout fails on purpose in several tests and later tests must still be
// able to pay, so the breaker gets a huge window and never opens.
@SpringBootTest(properties = {
        "app.payment.mock.slow-latency=PT0.2S",
        "app.resilience.gateway.window-size=100000",
        "app.resilience.gateway.minimum-calls=100000"
})
public abstract class AbstractPaymentIT {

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
}
