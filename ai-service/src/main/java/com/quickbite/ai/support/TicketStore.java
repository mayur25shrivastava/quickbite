package com.quickbite.ai.support;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

/** SQL of the support tickets. */
@Repository
public class TicketStore {

    private static final RowMapper<Ticket> MAPPER = TicketStore::map;

    private final JdbcTemplate jdbc;

    public TicketStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public void insert(UUID id, UUID userId, UUID orderId, String text) {
        jdbc.update("INSERT INTO support_tickets (id, user_id, order_id, text) VALUES (?, ?, ?, ?)", id, userId, orderId, text);
    }

    public Optional<Ticket> find(UUID id) {
        return jdbc.query("SELECT * FROM support_tickets WHERE id = ?", MAPPER, id).stream().findFirst();
    }

    public List<Ticket> findByUser(UUID userId, int limit) {
        return jdbc.query("SELECT * FROM support_tickets WHERE user_id = ? ORDER BY created_at DESC LIMIT ?", MAPPER, userId, limit);
    }

    public List<Ticket> findByStatus(String status, int limit) {
        return jdbc.query("SELECT * FROM support_tickets WHERE status = ? ORDER BY created_at LIMIT ?", MAPPER, status, limit);
    }

    /** Tickets the user opened during the last hour (the per-user limit). */
    public int countLastHour(UUID userId) {
        Integer n = jdbc.queryForObject(
                "SELECT COUNT(*) FROM support_tickets WHERE user_id = ? AND created_at > now() - interval '1 hour'", Integer.class, userId);
        return n == null ? 0 : n;
    }

    /** True while the ticket still waits for triage (a redelivered event for a triaged ticket does nothing). */
    public boolean isOpen(UUID id) {
        Integer n = jdbc.queryForObject("SELECT COUNT(*) FROM support_tickets WHERE id = ? AND status = 'OPEN'", Integer.class, id);
        return n != null && n > 0;
    }

    /** Stores the triage result; true only when this call moved the ticket out of OPEN (so the event is published once). */
    public boolean applyTriage(UUID id, TriagePolicy.Decision d, Integer promptVersion) {
        return jdbc.update("""
                UPDATE support_tickets
                   SET status = ?, category = ?, priority = ?, handoff_reason = ?, auto_reply = ?, confidence = ?,
                       source = ?, prompt_version = ?, triaged_at = now()
                 WHERE id = ? AND status = 'OPEN'""",
                d.handoff() ? "HANDED_OFF" : "AUTO_REPLIED", d.category(), d.priority(), d.handoffReason(), d.autoReply(),
                BigDecimal.valueOf(Math.round(d.confidence() * 100) / 100.0), d.source(), promptVersion, id) == 1;
    }

    /** True when the ticket was closed by this call; false when it does not exist, is still OPEN or is already CLOSED. */
    public boolean close(UUID id, String resolution) {
        return jdbc.update("""
                UPDATE support_tickets SET status = 'CLOSED', resolution = ?, closed_at = now()
                 WHERE id = ? AND status IN ('HANDED_OFF', 'AUTO_REPLIED')""", resolution, id) == 1;
    }

    private static Ticket map(ResultSet rs, int row) throws SQLException {
        return new Ticket(rs.getObject("id", UUID.class), rs.getObject("user_id", UUID.class), rs.getObject("order_id", UUID.class),
                rs.getString("text"), rs.getString("status"), rs.getString("category"), rs.getString("priority"),
                rs.getString("handoff_reason"), rs.getString("auto_reply"), rs.getBigDecimal("confidence"), rs.getString("source"),
                (Integer) rs.getObject("prompt_version"), rs.getString("resolution"), instant(rs, "created_at"),
                instant(rs, "triaged_at"), instant(rs, "closed_at"));
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        Timestamp t = rs.getTimestamp(column);
        return t == null ? null : t.toInstant();
    }
}
