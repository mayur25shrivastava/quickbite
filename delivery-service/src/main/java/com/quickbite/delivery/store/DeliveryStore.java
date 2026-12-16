package com.quickbite.delivery.store;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

/** Plain SQL access to deliveries. Callers decide the transaction boundaries. */
@Repository
public class DeliveryStore {

    private static final String COLUMNS = "order_id, restaurant_id, customer_id, courier_id, status";

    private static final RowMapper<Delivery> MAPPER = (rs, row) -> new Delivery(
            rs.getObject("order_id", UUID.class),
            rs.getObject("restaurant_id", UUID.class),
            rs.getObject("customer_id", UUID.class),
            rs.getObject("courier_id", UUID.class),
            DeliveryStatus.valueOf(rs.getString("status")));

    private final JdbcTemplate jdbc;

    public DeliveryStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Returns false when the order already has a delivery (a duplicate OrderConfirmed). */
    public boolean insertUnassigned(UUID orderId, UUID restaurantId, UUID customerId) {
        return jdbc.update(
                "INSERT INTO deliveries (order_id, restaurant_id, customer_id, status)"
                        + " VALUES (?, ?, ?, 'UNASSIGNED') ON CONFLICT (order_id) DO NOTHING",
                orderId, restaurantId, customerId) == 1;
    }

    /** Row-locks the delivery so two requests for the same order cannot change it at the same time. */
    public Optional<Delivery> lockByOrder(UUID orderId) {
        return jdbc.query("SELECT " + COLUMNS + " FROM deliveries WHERE order_id = ? FOR UPDATE", MAPPER, orderId)
                .stream().findFirst();
    }

    public Optional<Delivery> findByOrder(UUID orderId) {
        return jdbc.query("SELECT " + COLUMNS + " FROM deliveries WHERE order_id = ?", MAPPER, orderId)
                .stream().findFirst();
    }

    /** The oldest delivery still waiting for a courier, row-locked (SKIP LOCKED as for couriers). */
    public Optional<Delivery> lockOldestUnassigned() {
        return jdbc.query(
                "SELECT " + COLUMNS + " FROM deliveries WHERE status = 'UNASSIGNED' ORDER BY created_at LIMIT 1"
                        + " FOR UPDATE SKIP LOCKED", MAPPER).stream().findFirst();
    }

    /** The courier's current job (assigned or picked up), if any. */
    public Optional<Delivery> findActiveForCourier(UUID courierId) {
        return jdbc.query(
                "SELECT " + COLUMNS + " FROM deliveries WHERE courier_id = ? AND status IN ('ASSIGNED', 'PICKED_UP')"
                        + " ORDER BY created_at LIMIT 1", MAPPER, courierId).stream().findFirst();
    }

    /**
     * Deliveries a courier is working on, row-locked with SKIP LOCKED: when several instances run the location
     * simulator at the same time, each delivery is moved by exactly one of them per tick.
     */
    public List<Delivery> lockActive(int limit) {
        return jdbc.query(
                "SELECT " + COLUMNS + " FROM deliveries WHERE status IN ('ASSIGNED', 'PICKED_UP')"
                        + " ORDER BY created_at LIMIT ? FOR UPDATE SKIP LOCKED", MAPPER, limit);
    }

    public void assign(UUID orderId, UUID courierId) {
        jdbc.update("UPDATE deliveries SET courier_id = ?, status = 'ASSIGNED', updated_at = now() WHERE order_id = ?",
                courierId, orderId);
    }

    public void updateStatus(UUID orderId, DeliveryStatus status) {
        jdbc.update("UPDATE deliveries SET status = ?, updated_at = now() WHERE order_id = ?", status.name(), orderId);
    }
}
