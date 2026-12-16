package com.quickbite.delivery.store;

import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

/** Plain SQL access to couriers. Callers decide the transaction boundaries. */
@Repository
public class CourierStore {

    private static final RowMapper<Courier> MAPPER = (rs, row) -> new Courier(
            rs.getObject("id", UUID.class), rs.getString("name"), rs.getBoolean("available"));

    private final JdbcTemplate jdbc;

    public CourierStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Creates the courier or updates name and availability. */
    public void upsert(UUID id, String name, boolean available) {
        jdbc.update(
                "INSERT INTO couriers (id, name, available) VALUES (?, ?, ?)"
                        + " ON CONFLICT (id) DO UPDATE SET name = EXCLUDED.name, available = EXCLUDED.available,"
                        + " updated_at = now()",
                id, name, available);
    }

    public Optional<Courier> find(UUID id) {
        return jdbc.query("SELECT id, name, available FROM couriers WHERE id = ?", MAPPER, id).stream().findFirst();
    }

    /**
     * Picks (and row-locks) the available courier who has been idle the longest. SKIP LOCKED: when two orders are
     * assigned at the same moment, each takes a different courier instead of waiting for the other.
     */
    public Optional<Courier> lockNextAvailable() {
        return jdbc.query(
                "SELECT id, name, available FROM couriers WHERE available ORDER BY last_assigned_at LIMIT 1"
                        + " FOR UPDATE SKIP LOCKED", MAPPER).stream().findFirst();
    }

    public void markBusy(UUID id) {
        jdbc.update("UPDATE couriers SET available = FALSE, last_assigned_at = now(), updated_at = now() WHERE id = ?", id);
    }

    public void markAvailable(UUID id) {
        jdbc.update("UPDATE couriers SET available = TRUE, updated_at = now() WHERE id = ?", id);
    }
}
