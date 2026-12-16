package com.quickbite.orders.observability;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.quickbite.common.events.EventEnvelope;
import com.quickbite.common.events.EventTypes;
import com.quickbite.common.events.StockReleased;
import com.quickbite.common.messaging.OutboxWriter;
import com.quickbite.orders.support.TestTokens;
import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import io.opentelemetry.sdk.testing.exporter.InMemorySpanExporter;
import io.opentelemetry.sdk.trace.data.SpanData;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.actuate.observability.AutoConfigureObservability;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.kafka.KafkaContainer;

/**
 * One trace must survive the whole outbox journey: a span is open when the event is written, a DIFFERENT thread (the
 * outbox poller) publishes it later, and a Kafka listener receives it. All of it must carry the trace id of the span
 * that was open at the start. Real PostgreSQL and Kafka (Testcontainers), real OpenTelemetry SDK, spans captured in memory.
 *
 * <p>Why this test has its own containers and does not extend AbstractOrderIT: tracing is switched off in the other
 * integration tests (Spring Boot disables it in tests unless {@code @AutoConfigureObservability}), so if this context
 * shared their database, THEIR outbox poller could publish the row without restoring the trace and the test would fail
 * at random. All the service's own Kafka listeners are left stopped; only the probe listener is started, by hand.
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "app.jwt.secret=" + TestTokens.SECRET,
            "app.outbox.poll-interval-ms=200",
            "spring.kafka.listener.auto-startup=false"
        })
@AutoConfigureObservability
@Import(TracePropagationIT.TestBeans.class)
class TracePropagationIT {

    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");
    static final KafkaContainer KAFKA = new KafkaContainer("apache/kafka:3.8.1");
    static final String TOPIC = "trace.test.v1";
    static final String PROBE_ID = "trace-probe-it";

    static {
        POSTGRES.start();
        KAFKA.start();
    }

    @DynamicPropertySource
    static void containers(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.kafka.bootstrap-servers", KAFKA::getBootstrapServers);
    }

    /** Remembers the trace id that was active while the listener ran. */
    static class Probe {
        final BlockingQueue<String> traceIds = new LinkedBlockingQueue<>();
        private final Tracer tracer;

        Probe(Tracer tracer) {
            this.tracer = tracer;
        }

        @KafkaListener(id = PROBE_ID, topics = TOPIC, properties = "auto.offset.reset=earliest")
        public void onMessage(String payload) {
            Span current = tracer.currentSpan();
            traceIds.add(current == null ? "no-span" : current.context().traceId());
        }
    }

    @TestConfiguration
    static class TestBeans {
        /** Spring Boot adds every SpanExporter bean to the OpenTelemetry SDK, next to the OTLP exporter. */
        @Bean
        InMemorySpanExporter spanExporter() {
            return InMemorySpanExporter.create();
        }

        @Bean
        Probe probe(Tracer tracer) {
            return new Probe(tracer);
        }
    }

    @Autowired Tracer tracer;
    @Autowired OutboxWriter outbox;
    @Autowired TransactionTemplate tx;
    @Autowired JdbcTemplate jdbc;
    @Autowired InMemorySpanExporter exporter;
    @Autowired Probe probe;
    @Autowired KafkaListenerEndpointRegistry listeners;

    @Test
    void theTraceThatWroteTheEventIsTheTraceThatTheConsumerRuns() throws Exception {
        listeners.getListenerContainer(PROBE_ID).start(); // the only listener of this context that runs

        UUID orderId = UUID.randomUUID();
        EventEnvelope<StockReleased> event = EventEnvelope.of(
                EventTypes.STOCK_RELEASED, orderId.toString(), "order-service", "trace-it", null,
                new StockReleased(orderId, "trace test"));

        Span root = tracer.nextSpan().name("trace-test-root").start();
        String traceId = root.context().traceId();
        try (Tracer.SpanInScope ignored = tracer.withSpan(root)) {
            tx.executeWithoutResult(status -> outbox.append(TOPIC, event));
        } finally {
            root.end();
        }

        // 1. The row remembers the trace.
        String stored = jdbc.queryForObject(
                "SELECT traceparent FROM outbox_events WHERE event_id = ?", String.class, event.eventId());
        assertThat(stored).isNotNull().contains(traceId);

        // 2. The poller (no span active in its thread) publishes it; the listener must run inside the same trace.
        String seenByListener = probe.traceIds.poll(60, TimeUnit.SECONDS);
        assertThat(seenByListener).as("trace id seen inside the Kafka listener").isEqualTo(traceId);

        // 3. The exported spans all belong to that one trace: root, "outbox publish", Kafka send, Kafka receive.
        await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> {
            var spans = exporter.getFinishedSpanItems().stream()
                    .filter(s -> s.getTraceId().equals(traceId))
                    .toList();
            assertThat(spans.stream().map(SpanData::getName)).contains("trace-test-root", "outbox publish");
            assertThat(spans).hasSizeGreaterThanOrEqualTo(4);
        });
    }
}
