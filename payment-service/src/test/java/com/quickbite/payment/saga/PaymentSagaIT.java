package com.quickbite.payment.saga;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.quickbite.common.events.EventEnvelope;
import com.quickbite.common.events.EventJson;
import com.quickbite.common.events.EventTypes;
import com.quickbite.common.events.OrderCancelled;
import com.quickbite.common.events.OrderCreated;
import com.quickbite.common.events.StockReserved;
import com.quickbite.common.events.Topics;
import com.quickbite.payment.support.AbstractPaymentIT;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;

/** The payment saga step against real PostgreSQL and Kafka. Events go in through Kafka, effects are read from the database. */
class PaymentSagaIT extends AbstractPaymentIT {

    @Autowired
    private KafkaTemplate<String, String> kafka;

    @Autowired
    private JdbcTemplate jdbc;

    private String sendCreated(UUID orderId, String method) {
        OrderCreated payload = new OrderCreated(orderId, UUID.randomUUID(), UUID.randomUUID(), "Napoli",
                List.of(new OrderCreated.Item(UUID.randomUUID(), "Pizza", 2, new BigDecimal("249.00"))),
                new BigDecimal("498.00"), "INR", "addr", method);
        String json = EventJson.toJson(EventEnvelope.of(
                EventTypes.ORDER_CREATED, orderId.toString(), "order-service", "corr", null, payload));
        kafka.send(Topics.ORDER_CREATED, orderId.toString(), json);
        return json;
    }

    private void sendReserved(UUID orderId) {
        kafka.send(Topics.STOCK_RESERVED, orderId.toString(), EventJson.toJson(EventEnvelope.of(
                EventTypes.STOCK_RESERVED, orderId.toString(), "catalog-service", "corr", null,
                new StockReserved(orderId, List.of()))));
    }

    private void sendCancelled(UUID orderId) {
        kafka.send(Topics.ORDER_CANCELLED, orderId.toString(), EventJson.toJson(EventEnvelope.of(
                EventTypes.ORDER_CANCELLED, orderId.toString(), "order-service", "corr", null,
                new OrderCancelled(orderId, UUID.randomUUID(), "changed my mind", Instant.now()))));
    }

    private int outboxCount(UUID orderId, String eventType) {
        Integer count = jdbc.queryForObject(
                "SELECT count(*) FROM outbox_events WHERE partition_key = ? AND event_type = ?",
                Integer.class, orderId.toString(), eventType);
        return count == null ? 0 : count;
    }

    private String paymentStatus(UUID orderId) {
        List<String> rows = jdbc.queryForList(
                "SELECT status FROM payments WHERE order_id = ?", String.class, orderId);
        return rows.isEmpty() ? null : rows.get(0);
    }

    @Test
    void successfulPaymentIsStoredAndAnnounced() {
        UUID orderId = UUID.randomUUID();
        sendCreated(orderId, "tok_success");
        sendReserved(orderId);

        await().atMost(Duration.ofSeconds(60)).until(() -> outboxCount(orderId, EventTypes.PAYMENT_COMPLETED) == 1);
        assertThat(paymentStatus(orderId)).isEqualTo("COMPLETED");
        await().atMost(Duration.ofSeconds(30)).until(() -> {
            Integer sent = jdbc.queryForObject(
                    "SELECT count(*) FROM outbox_events WHERE partition_key = ? AND published_at IS NOT NULL",
                    Integer.class, orderId.toString());
            return sent != null && sent == 1;
        });
    }

    @Test
    void declinedPaymentIsAnnouncedAsFailed() {
        UUID orderId = UUID.randomUUID();
        sendCreated(orderId, "tok_declined");
        sendReserved(orderId);

        await().atMost(Duration.ofSeconds(60)).until(() -> outboxCount(orderId, EventTypes.PAYMENT_FAILED) == 1);
        assertThat(paymentStatus(orderId)).isEqualTo("FAILED");
        assertThat(outboxCount(orderId, EventTypes.PAYMENT_COMPLETED)).isZero();
    }

    @Test
    void stockReservedArrivingFirstIsRetriedUntilTheOrderIsKnown() {
        UUID orderId = UUID.randomUUID();
        sendReserved(orderId); // before the OrderCreated of the same order: first attempt must fail
        try {
            Thread.sleep(1500);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        sendCreated(orderId, "tok_success");

        // the first retry topic redelivers after about 5 s
        await().atMost(Duration.ofSeconds(90)).until(() -> outboxCount(orderId, EventTypes.PAYMENT_COMPLETED) == 1);
    }

    @Test
    void aTemporaryGatewayErrorIsRetriedAndThenSucceeds() {
        UUID orderId = UUID.randomUUID();
        sendCreated(orderId, "tok_flaky");
        sendReserved(orderId);

        await().atMost(Duration.ofSeconds(90)).until(() -> outboxCount(orderId, EventTypes.PAYMENT_COMPLETED) == 1);
        assertThat(paymentStatus(orderId)).isEqualTo("COMPLETED");
    }

    @Test
    void theSameStockReservedTwiceChargesOnce() {
        UUID orderId = UUID.randomUUID();
        sendCreated(orderId, "tok_success");
        sendReserved(orderId);
        await().atMost(Duration.ofSeconds(60)).until(() -> outboxCount(orderId, EventTypes.PAYMENT_COMPLETED) == 1);

        sendReserved(orderId); // a second StockReserved (different event id) for an order that is already paid

        await().during(Duration.ofSeconds(3)).atMost(Duration.ofSeconds(10))
                .untilAsserted(() -> assertThat(outboxCount(orderId, EventTypes.PAYMENT_COMPLETED)).isEqualTo(1));
    }

    @Test
    void cancellingAPaidOrderRefundsIt() {
        UUID orderId = UUID.randomUUID();
        sendCreated(orderId, "tok_success");
        sendReserved(orderId);
        await().atMost(Duration.ofSeconds(60)).until(() -> outboxCount(orderId, EventTypes.PAYMENT_COMPLETED) == 1);

        sendCancelled(orderId);

        await().atMost(Duration.ofSeconds(60)).until(() -> outboxCount(orderId, EventTypes.PAYMENT_REFUNDED) == 1);
        assertThat(paymentStatus(orderId)).isEqualTo("REFUNDED");
    }

    @Test
    void anOrderCancelledBeforePaymentIsNotChargedWhenStockArrivesLate() {
        UUID orderId = UUID.randomUUID();
        sendCreated(orderId, "tok_success");
        sendCancelled(orderId);
        await().atMost(Duration.ofSeconds(60)).until(() -> jdbc.queryForObject(
                "SELECT count(*) FROM cancelled_orders WHERE order_id = ?", Integer.class, orderId) == 1);

        sendReserved(orderId);

        await().during(Duration.ofSeconds(3)).atMost(Duration.ofSeconds(10)).untilAsserted(() -> {
            assertThat(paymentStatus(orderId)).isNull();
            assertThat(outboxCount(orderId, EventTypes.PAYMENT_COMPLETED)).isZero();
        });
    }
}
