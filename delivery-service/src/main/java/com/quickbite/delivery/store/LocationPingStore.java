package com.quickbite.delivery.store;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

/** Plain SQL access to location pings. Callers decide the transaction boundaries. */
@Repository
public class LocationPingStore {

    private static final RowMapper<LocationPing> MAPPER = (rs, row) -> new LocationPing(
            rs.getObject("order_id", UUID.class),
            rs.getObject("courier_id", UUID.class),
            rs.getString("stage"),
            rs.getDouble("lat"),
            rs.getDouble("lng"),
            rs.getDouble("progress"),
            rs.getTimestamp("recorded_at").toInstant());

    private final JdbcTemplate jdbc;

    public LocationPingStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public void insert(LocationPing ping) {
        jdbc.update(
                "INSERT INTO location_pings (order_id, courier_id, stage, lat, lng, progress, recorded_at)"
                        + " VALUES (?, ?, ?, ?, ?, ?, ?)",
                ping.orderId(), ping.courierId(), ping.stage(), ping.lat(), ping.lng(), ping.progress(),
                Timestamp.from(ping.recordedAt()));
    }

    /** How many pings the order already has for this stage. */
    public int countForStage(UUID orderId, String stage) {
        Integer count = jdbc.queryForObject(
                "SELECT count(*) FROM location_pings WHERE order_id = ? AND stage = ?", Integer.class, orderId, stage);
        return count == null ? 0 : count;
    }

    public Optional<LocationPing> latest(UUID orderId) {
        return jdbc.query(
                "SELECT order_id, courier_id, stage, lat, lng, progress, recorded_at FROM location_pings"
                        + " WHERE order_id = ? ORDER BY id DESC LIMIT 1", MAPPER, orderId).stream().findFirst();
    }

    /** Deletes pings recorded before the given time; returns how many. */
    public int deleteOlderThan(Instant cutoff) {
        return jdbc.update("DELETE FROM location_pings WHERE recorded_at < ?", Timestamp.from(cutoff));
    }
}
