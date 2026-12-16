package com.quickbite.orders.readmodel;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

/** SQL access to the read model table. Written by the projector, read by the query service; never by the command side. */
@Repository
public class OrderViewStore {

    private static final String COLUMNS =
            "order_id, customer_id, restaurant_id, restaurant_name, status, total_amount, currency, delivery_address,"
                    + " items, timeline, eta, created_at, updated_at";

    private static final RowMapper<OrderViewRow> MAPPER = (rs, rowNum) -> {
        Timestamp eta = rs.getTimestamp("eta");
        return new OrderViewRow(
                rs.getObject("order_id", UUID.class),
                rs.getObject("customer_id", UUID.class),
                rs.getObject("restaurant_id", UUID.class),
                rs.getString("restaurant_name"),
                rs.getString("status"),
                rs.getBigDecimal("total_amount"),
                rs.getString("currency"),
                rs.getString("delivery_address"),
                rs.getString("items"),
                rs.getString("timeline"),
                eta == null ? null : eta.toInstant(),
                rs.getTimestamp("created_at").toInstant(),
                rs.getTimestamp("updated_at").toInstant());
    };

    private final JdbcTemplate jdbc;

    public OrderViewStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Inserts the view of a new order; does nothing if it already exists. Returns true if a row was inserted. */
    public boolean insertIfAbsent(OrderViewRow row) {
        int inserted = jdbc.update(
                "INSERT INTO order_view (" + COLUMNS + ") VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)"
                        + " ON CONFLICT (order_id) DO NOTHING",
                row.orderId(), row.customerId(), row.restaurantId(), row.restaurantName(), row.status(),
                row.totalAmount(), row.currency(), row.deliveryAddress(), row.itemsJson(), row.timelineJson(),
                row.eta() == null ? null : Timestamp.from(row.eta()),
                Timestamp.from(row.createdAt()), Timestamp.from(row.updatedAt()));
        return inserted == 1;
    }

    /** Locks the row and returns its timeline JSON, so concurrent updates to one order queue up. Empty if no such order. */
    public Optional<String> lockTimeline(UUID orderId) {
        return jdbc.query("SELECT timeline FROM order_view WHERE order_id = ? FOR UPDATE",
                (rs, rowNum) -> rs.getString(1), orderId).stream().findFirst();
    }

    public void updateStatus(UUID orderId, String status, String timelineJson, Instant eta, Instant updatedAt) {
        if (eta == null) {
            jdbc.update("UPDATE order_view SET status = ?, timeline = ?, updated_at = ? WHERE order_id = ?",
                    status, timelineJson, Timestamp.from(updatedAt), orderId);
        } else {
            jdbc.update("UPDATE order_view SET status = ?, timeline = ?, eta = ?, updated_at = ? WHERE order_id = ?",
                    status, timelineJson, Timestamp.from(eta), Timestamp.from(updatedAt), orderId);
        }
    }

    public Optional<OrderViewRow> findById(UUID orderId) {
        return jdbc.query("SELECT " + COLUMNS + " FROM order_view WHERE order_id = ?", MAPPER, orderId)
                .stream().findFirst();
    }

    public List<OrderViewRow> findByCustomer(UUID customerId, int limit, int offset) {
        return jdbc.query(
                "SELECT " + COLUMNS + " FROM order_view WHERE customer_id = ?"
                        + " ORDER BY created_at DESC, order_id LIMIT ? OFFSET ?",
                MAPPER, customerId, limit, offset);
    }

    public long countByCustomer(UUID customerId) {
        Long count = jdbc.queryForObject("SELECT count(*) FROM order_view WHERE customer_id = ?", Long.class, customerId);
        return count == null ? 0 : count;
    }
}
