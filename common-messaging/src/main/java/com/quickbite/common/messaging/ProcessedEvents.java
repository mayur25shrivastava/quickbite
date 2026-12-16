package com.quickbite.common.messaging;

import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Consumer-side de-duplication. Kafka (and the outbox) deliver at least once, so the same event can arrive twice.
 * The consumer records every event id it applied; the primary key makes "record it" and "was it already recorded?"
 * a single atomic statement.
 */
public class ProcessedEvents {

    private final JdbcTemplate jdbc;

    public ProcessedEvents(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Marks the event as processed by {@code consumer}. Returns true if this is the first time (go ahead and apply
     * it), false if it was seen before (skip it). Call inside the same transaction as the change the event causes:
     * if that change fails, the mark rolls back too, and the redelivery is processed normally.
     */
    public boolean markProcessed(String consumer, UUID eventId) {
        int inserted = jdbc.update(
                "INSERT INTO processed_events (consumer, event_id) VALUES (?, ?) ON CONFLICT DO NOTHING",
                consumer, eventId);
        return inserted == 1;
    }

    /**
     * Read-only check used BEFORE slow work (a payment call, a stock reservation) so a redelivered event is skipped
     * cheaply. It is only a shortcut: {@link #markProcessed} stays the authority, because two deliveries can race.
     */
    public boolean isProcessed(String consumer, UUID eventId) {
        Integer found = jdbc.queryForObject(
                "SELECT count(*) FROM processed_events WHERE consumer = ? AND event_id = ?",
                Integer.class, consumer, eventId);
        return found != null && found > 0;
    }
}
