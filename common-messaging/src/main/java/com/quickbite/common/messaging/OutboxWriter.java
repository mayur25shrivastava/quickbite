package com.quickbite.common.messaging;

import com.quickbite.common.events.EventEnvelope;
import com.quickbite.common.events.EventJson;
import io.micrometer.tracing.Tracer;
import java.sql.Timestamp;
import java.time.Instant;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Step one of the transactional outbox: record "this event must be published" in the SAME database transaction as the
 * business change.
 *
 * <p>Why: writing to the database and then sending to Kafka are two separate systems with no shared transaction (the
 * dual-write problem). If the process dies between them, either the order exists without its event, or the event is
 * out without an order. Writing the event into the database table, atomically with the order, removes the gap;
 * {@link OutboxPublisher} delivers it afterwards.
 */
public class OutboxWriter {

    private final JdbcTemplate jdbc;
    private final Tracer tracer; // null when tracing is not configured

    public OutboxWriter(JdbcTemplate jdbc) {
        this(jdbc, null);
    }

    public OutboxWriter(JdbcTemplate jdbc, Tracer tracer) {
        this.jdbc = jdbc;
        this.tracer = tracer;
    }

    /** Must be called inside the transaction that changes the business data. */
    public void append(String topic, EventEnvelope<?> event) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException(
                    "Outbox events must be written inside the business transaction, otherwise the pattern gives no guarantee");
        }
        // The row is published by another thread, later. Store where in which trace we are, so the trace continues there.
        String traceparent = Traceparent.current(tracer);
        jdbc.update(
                "INSERT INTO outbox_events (event_id, topic, partition_key, event_type, correlation_id, payload, created_at,"
                        + " traceparent) VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
                event.eventId(), topic, event.aggregateId(), event.eventType(), event.correlationId(),
                EventJson.toJson(event), Timestamp.from(Instant.now()), traceparent);
    }
}
