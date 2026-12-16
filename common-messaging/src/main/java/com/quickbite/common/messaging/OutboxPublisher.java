package com.quickbite.common.messaging;


import io.micrometer.core.instrument.MeterRegistry;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Step two of the transactional outbox: a poller that delivers recorded events to Kafka.
 *
 * <p>Guarantees and how they come about:
 * <ul>
 *   <li><b>No event is lost</b>: a row is marked published only after the broker acknowledged it, in the same
 *       transaction as the send loop. If the process dies anywhere, the transaction rolls back and the rows are still
 *       unpublished, so the next poll sends them again.</li>
 *   <li><b>At-least-once</b>: the flip side of the above. A crash after the broker acknowledged but before the commit
 *       means the event is sent twice. Consumers must be idempotent (they de-duplicate on the event id).</li>
 *   <li><b>Order</b>: rows are read in write order and the batch stops at the first failure, so a later event is never
 *       published before an earlier one that is still failing.</li>
 *   <li><b>Kafka down</b>: the send fails, the attempt is counted, the batch stops; orders keep being accepted and the
 *       backlog drains after Kafka returns.</li>
 *   <li><b>Several instances</b>: {@code FOR UPDATE SKIP LOCKED} lets each instance claim different rows without
 *       blocking. Trade-off: while one instance holds rows 1..50, another may publish rows 51..100, so strict order
 *       across instances is not guaranteed; run one publisher, or partition the work by aggregate, if that matters.</li>
 * </ul>
 */
public class OutboxPublisher {

    private static final Logger log = LoggerFactory.getLogger(OutboxPublisher.class);

    /** Upper bound of batches per poll, so one poll cannot run forever while writers keep adding rows. */
    private static final int MAX_BATCHES_PER_POLL = 20;

    private static final int MAX_ERROR_LENGTH = 500;

    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final OutboxSender sender;
    private final OutboxProperties properties;
    private final MeterRegistry meters;

    public OutboxPublisher(
            JdbcTemplate jdbc,
            TransactionTemplate tx,
            OutboxSender sender,
            OutboxProperties properties,
            MeterRegistry meters) {
        this.jdbc = jdbc;
        this.tx = tx;
        this.sender = sender;
        this.properties = properties;
        this.meters = meters;
        // Number of events waiting to be sent: grows while Kafka is down. Prometheus: outbox_pending.
        meters.gauge("outbox.pending", this, OutboxPublisher::countPending);
    }

    /** Runs on a timer. Exceptions are logged by Spring and the timer keeps running. */
    @Scheduled(fixedDelayString = "${app.outbox.poll-interval-ms:500}")
    public void poll() {
        if (!properties.enabled()) {
            return;
        }
        for (int i = 0; i < MAX_BATCHES_PER_POLL; i++) {
            int published = publishBatch();
            if (published < properties.batchSize()) {
                return; // backlog drained, or Kafka refused something: try again at the next tick
            }
        }
    }

    /**
     * Sends one batch of the oldest unpublished events. Returns how many were published.
     * Public so tests can drive it deterministically.
     */
    public int publishBatch() {
        // How many events of each topic were sent in this batch. Counted after the commit (below), so a rolled back
        // batch is not counted. Prometheus: outbox_published_total{topic="order.confirmed.v1"}; because every service
        // writes its own events here, this doubles as "saga outcomes" (confirmed / rejected / cancelled orders).
        Map<String, Integer> sentByTopic = new HashMap<>();
        Integer published = tx.execute(status -> {
            List<OutboxMessage> batch = jdbc.query(
                    "SELECT seq, event_id, topic, partition_key, event_type, correlation_id, payload, traceparent"
                            + " FROM outbox_events WHERE published_at IS NULL"
                            + " ORDER BY seq LIMIT ? FOR UPDATE SKIP LOCKED",
                    (rs, rowNum) -> new OutboxMessage(
                            rs.getLong("seq"),
                            rs.getObject("event_id", UUID.class),
                            rs.getString("topic"),
                            rs.getString("partition_key"),
                            rs.getString("event_type"),
                            rs.getString("correlation_id"),
                            rs.getString("payload"),
                            rs.getString("traceparent")),
                    properties.batchSize());

            int sent = 0;
            for (OutboxMessage message : batch) {
                try {
                    sender.send(message);
                } catch (OutboxSendException e) {
                    jdbc.update("UPDATE outbox_events SET attempts = attempts + 1, last_error = ? WHERE seq = ?",
                            truncate(String.valueOf(e.getMessage())), message.seq());
                    meters.counter("outbox.failures").increment();   // Prometheus: outbox_failures_total
                    log.warn("Outbox: could not publish event {} ({}), will retry", message.eventId(), e.getMessage());
                    break; // keep the order: never skip ahead of a failing event
                }
                jdbc.update("UPDATE outbox_events SET published_at = now() WHERE seq = ?", message.seq());
                sentByTopic.merge(message.topic(), 1, Integer::sum);
                sent++;
            }
            return sent;
        });
        int count = Objects.requireNonNullElse(published, 0);
        sentByTopic.forEach((topic, n) -> meters.counter("outbox.published", "topic", topic).increment(n));
        return count;
    }

    public long countPending() {
        Long pending = jdbc.queryForObject("SELECT count(*) FROM outbox_events WHERE published_at IS NULL", Long.class);
        return pending == null ? 0 : pending;
    }

    private static String truncate(String text) {
        return text.length() <= MAX_ERROR_LENGTH ? text : text.substring(0, MAX_ERROR_LENGTH);
    }
}
