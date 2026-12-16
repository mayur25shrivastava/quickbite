package com.quickbite.orders.infrastructure.idempotency;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * Remembers which (customer, Idempotency-Key) pairs were already used and what they answered.
 *
 * <p>{@link #tryInsert} is the heart of it: {@code INSERT ... ON CONFLICT DO NOTHING} on the primary key. When two
 * identical requests arrive at the same moment, the database lets exactly one insert succeed; the other waits for the
 * first transaction to finish and then sees the conflict. No application-level locking is needed.
 */
@Repository
public class IdempotencyStore {

    private final JdbcTemplate jdbc;

    public IdempotencyStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<StoredKey> find(UUID customerId, String key) {
        return jdbc.query(
                "SELECT request_hash, order_id, response_status, response_body"
                        + " FROM idempotency_keys WHERE customer_id = ? AND idempotency_key = ?",
                (rs, rowNum) -> new StoredKey(
                        rs.getString("request_hash"),
                        rs.getObject("order_id", UUID.class),
                        (Integer) rs.getObject("response_status"),
                        rs.getString("response_body")),
                customerId, key).stream().findFirst();
    }

    /** Claims the key. Returns false if it was already claimed (by an earlier or a concurrent request). */
    public boolean tryInsert(UUID customerId, String key, String requestHash, Instant now) {
        int inserted = jdbc.update(
                "INSERT INTO idempotency_keys (customer_id, idempotency_key, request_hash, created_at)"
                        + " VALUES (?, ?, ?, ?) ON CONFLICT (customer_id, idempotency_key) DO NOTHING",
                customerId, key, requestHash, Timestamp.from(now));
        return inserted == 1;
    }

    /** Records the answer so later retries can be served from it. */
    public void complete(UUID customerId, String key, UUID orderId, int responseStatus, String responseBody) {
        jdbc.update(
                "UPDATE idempotency_keys SET order_id = ?, response_status = ?, response_body = ?"
                        + " WHERE customer_id = ? AND idempotency_key = ?",
                orderId, responseStatus, responseBody, customerId, key);
    }

    /** Deletes keys older than the cutoff. Returns how many were removed. */
    public int deleteOlderThan(Instant cutoff) {
        return jdbc.update("DELETE FROM idempotency_keys WHERE created_at < ?", Timestamp.from(cutoff));
    }
}
