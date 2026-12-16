package com.quickbite.orders.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.quickbite.common.events.EventEnvelope;
import com.quickbite.common.events.Topics;
import com.quickbite.common.messaging.OutboxMessage;
import com.quickbite.common.messaging.OutboxPublisher;
import com.quickbite.common.messaging.OutboxSendException;
import com.quickbite.common.messaging.OutboxSender;
import com.quickbite.common.messaging.OutboxWriter;
import com.quickbite.orders.support.TestTokens;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;

/**
 * The outbox poller's guarantees, tested deterministically. The Kafka sender is replaced by one the test controls
 * (fail, crash, count), the poller is switched off so the test decides when a batch runs, and the database is a
 * private PostgreSQL so no other test's rows or pollers interfere.
 *
 * <p>(Against a real broker, including one that is frozen and comes back: see KafkaOutboxIT.)
 */
@SpringBootTest(properties = {
    "app.jwt.secret=" + TestTokens.SECRET,
    "app.outbox.enabled=false",
    "spring.kafka.listener.auto-startup=false",
    "spring.kafka.admin.auto-create=false",
    "spring.kafka.bootstrap-servers=localhost:1"
})
class OutboxIT {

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

    /** A broker stand-in whose behaviour the test controls. */
    static class ControllableSender implements OutboxSender {

        final List<UUID> delivered = Collections.synchronizedList(new ArrayList<>());
        private final AtomicInteger calls = new AtomicInteger();
        volatile boolean down;
        volatile int failFromCall = Integer.MAX_VALUE;   // from this call on, report "broker refused"
        volatile int crashOnCall = Integer.MAX_VALUE;    // on this call, deliver and then blow up (process crash)
        volatile long sendDelayMillis;

        void reset() {
            calls.set(0);
            down = false;
            failFromCall = Integer.MAX_VALUE;
            crashOnCall = Integer.MAX_VALUE;
            sendDelayMillis = 0;
        }

        @Override
        public void send(OutboxMessage message) throws OutboxSendException {
            int call = calls.incrementAndGet();
            if (down || call >= failFromCall) {
                throw new OutboxSendException("simulated: broker unavailable", null);
            }
            if (sendDelayMillis > 0) {
                try {
                    Thread.sleep(sendDelayMillis);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            delivered.add(message.eventId());
            if (call == crashOnCall) {
                // Not an OutboxSendException: models the JVM dying after Kafka acknowledged but before our commit.
                throw new IllegalStateException("simulated crash after sending");
            }
        }
    }

    @TestConfiguration
    static class Config {
        @Bean
        @Primary
        ControllableSender controllableSender() {
            return new ControllableSender();
        }
    }

    @Autowired
    private ControllableSender sender;

    @Autowired
    private OutboxPublisher publisher;

    @Autowired
    private OutboxWriter writer;

    @Autowired
    private TransactionTemplate tx;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private MeterRegistry meters;

    @BeforeEach
    void clean() {
        sender.reset();
        sender.delivered.clear();
        jdbc.update("DELETE FROM outbox_events");
    }

    /** Writes n events through the real OutboxWriter, one transaction each. Returns their ids in write order. */
    private List<UUID> seed(int n) {
        List<UUID> ids = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            EventEnvelope<Map<String, Object>> event = EventEnvelope.of(
                    "TestEvent", UUID.randomUUID().toString(), "order-service", null, null, Map.of("n", i));
            tx.executeWithoutResult(status -> writer.append(Topics.ORDER_CREATED, event));
            ids.add(event.eventId());
        }
        return ids;
    }

    private long pending() {
        return publisher.countPending();
    }

    @Test
    void whenKafkaIsDownEventsStayInTheOutboxAndAreDeliveredLater() {
        List<UUID> ids = seed(5);
        sender.down = true;

        assertThat(publisher.publishBatch()).isZero();
        assertThat(publisher.publishBatch()).isZero();

        assertThat(pending()).as("nothing lost while Kafka is down").isEqualTo(5);
        assertThat(sender.delivered).isEmpty();
        Integer attempts = jdbc.queryForObject("SELECT attempts FROM outbox_events ORDER BY seq LIMIT 1", Integer.class);
        assertThat(attempts).as("failed attempts are counted on the blocking event").isEqualTo(2);
        String lastError = jdbc.queryForObject("SELECT last_error FROM outbox_events ORDER BY seq LIMIT 1", String.class);
        assertThat(lastError).isNotBlank();

        sender.down = false; // Kafka is back

        assertThat(publisher.publishBatch()).isEqualTo(5);
        assertThat(pending()).isZero();
        assertThat(sender.delivered).as("delivered once each, in write order").containsExactlyElementsOf(ids);
    }

    @Test
    void publishedEventsAreCountedPerTopicAndFailuresAreCounted() {
        double publishedBefore = meters.counter("outbox.published", "topic", Topics.ORDER_CREATED).count();
        double failuresBefore = meters.counter("outbox.failures").count();

        seed(3);
        assertThat(publisher.publishBatch()).isEqualTo(3);

        assertThat(meters.counter("outbox.published", "topic", Topics.ORDER_CREATED).count())
                .isEqualTo(publishedBefore + 3);

        seed(1);
        sender.down = true;
        assertThat(publisher.publishBatch()).isZero();

        assertThat(meters.counter("outbox.failures").count()).isEqualTo(failuresBefore + 1);
        assertThat(meters.counter("outbox.published", "topic", Topics.ORDER_CREATED).count())
                .as("a failed send is not counted as published").isEqualTo(publishedBefore + 3);
        assertThat(pending()).isEqualTo(1);
    }

    @Test
    void aFailureStopsTheBatchSoNothingIsDeliveredOutOfOrder() {
        List<UUID> ids = seed(5);
        sender.failFromCall = 3; // calls 1 and 2 succeed, then the broker refuses

        assertThat(publisher.publishBatch()).isEqualTo(2);
        assertThat(pending()).isEqualTo(3);
        assertThat(sender.delivered).containsExactlyElementsOf(ids.subList(0, 2));

        sender.reset();

        assertThat(publisher.publishBatch()).isEqualTo(3);
        assertThat(pending()).isZero();
        assertThat(sender.delivered).containsExactlyElementsOf(ids);
    }

    @Test
    void aCrashMidBatchLosesNothingAndMayDuplicate() {
        List<UUID> ids = seed(5);
        sender.crashOnCall = 3; // events 1..3 reach the broker, then the process "dies" before committing

        assertThatThrownBy(() -> publisher.publishBatch()).isInstanceOf(IllegalStateException.class);

        assertThat(pending()).as("the whole batch rolled back: still unpublished").isEqualTo(5);
        assertThat(sender.delivered).hasSize(3);

        sender.reset();
        assertThat(publisher.publishBatch()).isEqualTo(5);

        assertThat(pending()).isZero();
        assertThat(sender.delivered).as("at-least-once: the first three arrived twice").hasSize(8);
        assertThat(sender.delivered).as("but nothing was lost").containsAll(ids);
        assertThat(sender.delivered.stream().distinct().count()).isEqualTo(5);
    }

    @Test
    void publishedEventsAreNotSentAgain() {
        seed(3);
        assertThat(publisher.publishBatch()).isEqualTo(3);

        assertThat(publisher.publishBatch()).isZero();

        assertThat(sender.delivered).hasSize(3);
        Integer withTimestamp = jdbc.queryForObject(
                "SELECT count(*) FROM outbox_events WHERE published_at IS NOT NULL", Integer.class);
        assertThat(withTimestamp).isEqualTo(3);
    }

    @Test
    void aBigBacklogIsDrainedBatchByBatch() {
        List<UUID> ids = seed(120);

        assertThat(publisher.publishBatch()).isEqualTo(50);
        assertThat(publisher.publishBatch()).isEqualTo(50);
        assertThat(publisher.publishBatch()).isEqualTo(20);
        assertThat(publisher.publishBatch()).isZero();

        assertThat(sender.delivered).containsExactlyElementsOf(ids);
    }

    @Test
    void twoPublishersAtOnceNeverSendTheSameEventTwice() throws Exception {
        seed(20);
        sender.sendDelayMillis = 30;
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            CountDownLatch go = new CountDownLatch(1);
            List<Future<Integer>> futures = new ArrayList<>();
            for (int i = 0; i < 2; i++) {
                futures.add(pool.submit(() -> {
                    go.await();
                    return publisher.publishBatch();
                }));
            }
            go.countDown();
            int total = 0;
            for (Future<Integer> future : futures) {
                total += future.get(60, TimeUnit.SECONDS);
            }

            assertThat(total).isEqualTo(20);
        } finally {
            pool.shutdownNow();
        }
        assertThat(sender.delivered).hasSize(20);
        assertThat(sender.delivered.stream().distinct().count()).as("no duplicates").isEqualTo(20);
        assertThat(pending()).isZero();
    }

    @Test
    void eventsAreOnlyWrittenInsideABusinessTransaction() {
        EventEnvelope<Map<String, Object>> event = EventEnvelope.of(
                "TestEvent", "agg", "order-service", null, null, Map.of("n", 1));

        assertThatThrownBy(() -> writer.append(Topics.ORDER_CREATED, event))
                .isInstanceOf(IllegalStateException.class);
        assertThat(pending()).isZero();
    }

    @Test
    void ifTheBusinessTransactionRollsBackTheEventIsNotWrittenEither() {
        EventEnvelope<Map<String, Object>> event = EventEnvelope.of(
                "TestEvent", "agg", "order-service", null, null, Map.of("n", 1));

        assertThatThrownBy(() -> tx.executeWithoutResult(status -> {
            writer.append(Topics.ORDER_CREATED, event);
            throw new IllegalStateException("business logic failed after the event was written");
        })).isInstanceOf(IllegalStateException.class);

        assertThat(pending()).as("no event for a change that never happened").isZero();
    }
}
