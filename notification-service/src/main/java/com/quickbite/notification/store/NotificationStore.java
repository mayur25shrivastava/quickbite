package com.quickbite.notification.store;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

/** All SQL of the notification service. Plain JDBC: the queries are small and the locking is explicit. */
@Repository
public class NotificationStore {

    private static final String COLUMNS =
            "id, user_id, order_id, type, channel, title, body, status, attempts, created_at, sent_at";

    private static final RowMapper<Notification> NOTIFICATION = (rs, row) -> new Notification(
            rs.getObject("id", UUID.class),
            rs.getObject("user_id", UUID.class),
            rs.getObject("order_id", UUID.class),
            rs.getString("type"),
            Channel.valueOf(rs.getString("channel")),
            rs.getString("title"),
            rs.getString("body"),
            NotificationStatus.valueOf(rs.getString("status")),
            rs.getInt("attempts"),
            rs.getTimestamp("created_at").toInstant(),
            rs.getTimestamp("sent_at") == null ? null : rs.getTimestamp("sent_at").toInstant());

    private final JdbcTemplate jdbc;

    public NotificationStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    // ------------------------------------------------------------------ recipients

    /** Remembers who the order belongs to. A second OrderCreated for the same order changes nothing. */
    public void saveRecipient(Recipient r) {
        jdbc.update("INSERT INTO order_recipients (order_id, customer_id, restaurant_name, total_amount, currency) "
                        + "VALUES (?, ?, ?, ?, ?) ON CONFLICT (order_id) DO NOTHING",
                r.orderId(), r.customerId(), r.restaurantName(), r.totalAmount(), r.currency());
    }

    public Optional<Recipient> findRecipient(UUID orderId) {
        return jdbc.query("SELECT order_id, customer_id, restaurant_name, total_amount, currency "
                        + "FROM order_recipients WHERE order_id = ?",
                (rs, row) -> new Recipient(rs.getObject("order_id", UUID.class), rs.getObject("customer_id", UUID.class),
                        rs.getString("restaurant_name"), rs.getBigDecimal("total_amount"), rs.getString("currency")),
                orderId).stream().findFirst();
    }

    // ------------------------------------------------------------------ notifications

    /**
     * Stores a PENDING notification unless the same {@code dedupeKey} was already stored for this channel.
     *
     * @return true if a row was added, false if it already existed
     */
    public boolean insertPending(Notification n, String dedupeKey) {
        int rows = jdbc.update("INSERT INTO notifications (id, user_id, order_id, type, channel, title, body, status, "
                        + "attempts, created_at, dedupe_key) VALUES (?, ?, ?, ?, ?, ?, ?, 'PENDING', 0, ?, ?) "
                        + "ON CONFLICT (dedupe_key, channel) DO NOTHING",
                n.id(), n.userId(), n.orderId(), n.type(), n.channel().name(), n.title(), n.body(),
                Timestamp.from(n.createdAt()), dedupeKey);
        return rows == 1;
    }

    /** Oldest PENDING notifications, locked until the transaction ends so two instances never send the same one. */
    public List<Notification> lockPending(int limit) {
        return jdbc.query("SELECT " + COLUMNS + " FROM notifications WHERE status = 'PENDING' "
                + "ORDER BY created_at LIMIT ? FOR UPDATE SKIP LOCKED", NOTIFICATION, limit);
    }

    public void markSent(UUID id, Instant at) {
        jdbc.update("UPDATE notifications SET status = 'SENT', attempts = attempts + 1, sent_at = ?, last_error = NULL "
                + "WHERE id = ?", Timestamp.from(at), id);
    }

    /** Records a failed attempt; the notification becomes FAILED once {@code giveUp} is true. */
    public void markAttemptFailed(UUID id, String error, boolean giveUp) {
        String shortError = error == null ? null : error.substring(0, Math.min(error.length(), 500));
        jdbc.update("UPDATE notifications SET status = ?, attempts = attempts + 1, last_error = ? WHERE id = ?",
                giveUp ? NotificationStatus.FAILED.name() : NotificationStatus.PENDING.name(), shortError, id);
    }

    // ------------------------------------------------------------------ history

    /** The user's notifications, newest first. Only SENT and PENDING ones: a failed channel is not the user's concern. */
    public List<Notification> history(UUID userId, int limit, int offset) {
        return jdbc.query("SELECT " + COLUMNS + " FROM notifications WHERE user_id = ? AND status <> 'FAILED' "
                + "ORDER BY created_at DESC, id LIMIT ? OFFSET ?", NOTIFICATION, userId, limit, offset);
    }

    public long countHistory(UUID userId) {
        Long count = jdbc.queryForObject(
                "SELECT count(*) FROM notifications WHERE user_id = ? AND status <> 'FAILED'", Long.class, userId);
        return count == null ? 0 : count;
    }
}
