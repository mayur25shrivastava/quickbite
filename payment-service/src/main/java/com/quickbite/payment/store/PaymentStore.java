package com.quickbite.payment.store;

import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

/** Plain SQL access to the payment tables. Callers decide the transaction boundaries. */
@Repository
public class PaymentStore {

    private static final RowMapper<PaymentRequest> REQUEST_MAPPER = (rs, row) -> new PaymentRequest(
            rs.getObject("order_id", UUID.class),
            rs.getObject("customer_id", UUID.class),
            rs.getBigDecimal("amount"),
            rs.getString("currency"),
            rs.getString("method"));

    private static final RowMapper<Payment> PAYMENT_MAPPER = (rs, row) -> new Payment(
            rs.getObject("id", UUID.class),
            rs.getObject("order_id", UUID.class),
            rs.getBigDecimal("amount"),
            rs.getString("currency"),
            rs.getString("method"),
            PaymentStatus.valueOf(rs.getString("status")),
            rs.getString("failure_reason"));

    private final JdbcTemplate jdbc;

    public PaymentStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public void saveRequest(PaymentRequest request) {
        jdbc.update(
                "INSERT INTO payment_requests (order_id, customer_id, amount, currency, method)"
                        + " VALUES (?, ?, ?, ?, ?) ON CONFLICT (order_id) DO NOTHING",
                request.orderId(), request.customerId(), request.amount(), request.currency(), request.method());
    }

    public Optional<PaymentRequest> findRequest(UUID orderId) {
        return jdbc.query("SELECT * FROM payment_requests WHERE order_id = ?", REQUEST_MAPPER, orderId)
                .stream().findFirst();
    }

    public Optional<Payment> findPayment(UUID orderId) {
        return jdbc.query("SELECT * FROM payments WHERE order_id = ?", PAYMENT_MAPPER, orderId)
                .stream().findFirst();
    }

    public void insertPayment(Payment payment) {
        jdbc.update(
                "INSERT INTO payments (id, order_id, amount, currency, method, status, failure_reason)"
                        + " VALUES (?, ?, ?, ?, ?, ?, ?) ON CONFLICT (order_id) DO NOTHING",
                payment.id(), payment.orderId(), payment.amount(), payment.currency(), payment.method(),
                payment.status().name(), payment.failureReason());
    }

    /** Returns 1 when a COMPLETED payment was switched to REFUNDED, 0 when there was nothing to refund. */
    public int markRefunded(UUID orderId) {
        return jdbc.update(
                "UPDATE payments SET status = 'REFUNDED', updated_at = now() WHERE order_id = ? AND status = 'COMPLETED'",
                orderId);
    }

    public void markCancelled(UUID orderId) {
        jdbc.update("INSERT INTO cancelled_orders (order_id) VALUES (?) ON CONFLICT (order_id) DO NOTHING", orderId);
    }

    public boolean isCancelled(UUID orderId) {
        Integer found = jdbc.queryForObject(
                "SELECT count(*) FROM cancelled_orders WHERE order_id = ?", Integer.class, orderId);
        return found != null && found > 0;
    }
}
