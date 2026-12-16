package com.quickbite.orders.saga.orchestration;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

/** PostgreSQL storage of {@link SagaInstance}. Plain SQL: {@code FOR UPDATE} is the lock the state machine relies on. */
@Repository
@ConditionalOnProperty(name = "app.saga.mode", havingValue = "orchestration")
public class JdbcSagaRepository implements SagaRepository {

    private static final String COLUMNS = "order_id, state, customer_id, total_amount, currency, payment_method, "
            + "correlation_id, attempts, deadline, created_at, updated_at";

    private static final RowMapper<SagaInstance> MAPPER = (rs, row) -> new SagaInstance(
            rs.getObject("order_id", UUID.class),
            SagaState.valueOf(rs.getString("state")),
            rs.getObject("customer_id", UUID.class),
            rs.getBigDecimal("total_amount"),
            rs.getString("currency"),
            rs.getString("payment_method"),
            rs.getString("correlation_id"),
            rs.getInt("attempts"),
            instant(rs.getTimestamp("deadline")),
            instant(rs.getTimestamp("created_at")),
            instant(rs.getTimestamp("updated_at")));

    private final JdbcTemplate jdbc;

    public JdbcSagaRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public boolean insertIfAbsent(SagaInstance s) {
        int rows = jdbc.update("INSERT INTO saga_instances (" + COLUMNS + ") VALUES (?,?,?,?,?,?,?,?,?,?,?) "
                        + "ON CONFLICT (order_id) DO NOTHING",
                s.orderId(), s.state().name(), s.customerId(), s.totalAmount(), s.currency(), s.paymentMethod(),
                s.correlationId(), s.attempts(), timestamp(s.deadline()), timestamp(s.createdAt()),
                timestamp(s.updatedAt()));
        return rows == 1;
    }

    @Override
    public Optional<SagaInstance> lock(UUID orderId) {
        return jdbc.query("SELECT " + COLUMNS + " FROM saga_instances WHERE order_id = ? FOR UPDATE", MAPPER, orderId)
                .stream().findFirst();
    }

    @Override
    public void update(SagaInstance s) {
        jdbc.update("UPDATE saga_instances SET state = ?, attempts = ?, deadline = ?, updated_at = ? WHERE order_id = ?",
                s.state().name(), s.attempts(), timestamp(s.deadline()), timestamp(s.updatedAt()), s.orderId());
    }

    @Override
    public List<UUID> findTimedOut(Instant now, int limit) {
        return jdbc.query("SELECT order_id FROM saga_instances WHERE deadline IS NOT NULL AND deadline < ? "
                        + "ORDER BY deadline LIMIT ?",
                (rs, row) -> rs.getObject(1, UUID.class), timestamp(now), limit);
    }

    private static Timestamp timestamp(Instant instant) {
        return instant == null ? null : Timestamp.from(instant);
    }

    private static Instant instant(Timestamp timestamp) {
        return timestamp == null ? null : timestamp.toInstant();
    }
}
