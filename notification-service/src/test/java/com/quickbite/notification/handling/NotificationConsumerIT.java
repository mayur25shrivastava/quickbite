package com.quickbite.notification.handling;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.quickbite.common.events.EventEnvelope;
import com.quickbite.common.events.EventJson;
import com.quickbite.common.events.EventTypes;
import com.quickbite.common.events.OrderCancelled;
import com.quickbite.common.events.OrderConfirmed;
import com.quickbite.common.events.OrderCreated;
import com.quickbite.common.events.PaymentCompleted;
import com.quickbite.common.events.PaymentFailed;
import com.quickbite.common.events.Topics;
import com.quickbite.notification.support.AbstractNotificationIT;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.kafka.core.KafkaTemplate;

/**
 * Events go in through real Kafka; the stored and dispatched notifications are read from real PostgreSQL.
 * Runs under {@code mvn verify}.
 */
class NotificationConsumerIT extends AbstractNotificationIT {

    @Autowired
    private KafkaTemplate<String, String> kafka;

    private static <T> String json(String type, UUID orderId, T payload) {
        return EventJson.toJson(EventEnvelope.of(type, orderId.toString(), "test", "corr", null, payload));
    }

    private void send(String topic, UUID orderId, String json) {
        kafka.send(topic, orderId.toString(), json);
    }

    private String created(UUID orderId, UUID customerId) {
        return json(EventTypes.ORDER_CREATED, orderId, new OrderCreated(orderId, customerId, UUID.randomUUID(), "Napoli",
                List.of(new OrderCreated.Item(UUID.randomUUID(), "Pizza", 2, new BigDecimal("249.00"))),
                new BigDecimal("498.00"), "INR", "addr", "tok_success"));
    }

    private long notifications(UUID orderId) {
        return count("SELECT count(*) FROM notifications WHERE order_id = ?", orderId);
    }

    private long notifications(UUID orderId, String type) {
        return count("SELECT count(*) FROM notifications WHERE order_id = ? AND type = ?", orderId, type);
    }

    @Test
    void orderLifecycleProducesTheRightNotificationsExactlyOnceEvenWhenEventsAreRedelivered() {
        UUID orderId = UUID.randomUUID();
        UUID customerId = UUID.randomUUID();
        String confirmed = json(EventTypes.ORDER_CONFIRMED, orderId,
                new OrderConfirmed(orderId, customerId, UUID.randomUUID(), Instant.now().plusSeconds(1200)));

        send(Topics.ORDER_CREATED, orderId, created(orderId, customerId));
        send(Topics.ORDER_CONFIRMED, orderId, confirmed);
        send(Topics.ORDER_CONFIRMED, orderId, confirmed);                 // the same event delivered twice
        send(Topics.PAYMENT_COMPLETED, orderId, json(EventTypes.PAYMENT_COMPLETED, orderId,
                new PaymentCompleted(orderId, UUID.randomUUID(), new BigDecimal("498.00"), "tok_success")));

        // placed (push) + confirmed (email + push) + payment received (email) = 4, all handed to their channel
        await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> {
            assertThat(notifications(orderId)).isEqualTo(4);
            assertThat(count("SELECT count(*) FROM notifications WHERE order_id = ? AND status = 'SENT'", orderId))
                    .isEqualTo(4);
        });
        // ... and it stays at 4: the duplicate does not add anything later
        await().during(Duration.ofSeconds(3)).atMost(Duration.ofSeconds(6))
                .untilAsserted(() -> assertThat(notifications(orderId)).isEqualTo(4));
        assertThat(notifications(orderId, "ORDER_CONFIRMED")).isEqualTo(2);
        assertThat(count("SELECT count(DISTINCT user_id) FROM notifications WHERE order_id = ?", orderId)).isEqualTo(1);
    }

    @Test
    void aDifferentEventSayingTheSameThingDoesNotNotifyTheCustomerTwice() {
        UUID orderId = UUID.randomUUID();
        UUID customerId = UUID.randomUUID();
        send(Topics.ORDER_CREATED, orderId, created(orderId, customerId));

        // two separate OrderCancelled events (different event ids), as choreography can produce
        send(Topics.ORDER_CANCELLED, orderId, json(EventTypes.ORDER_CANCELLED, orderId,
                new OrderCancelled(orderId, customerId, "Payment failed", Instant.now())));
        send(Topics.ORDER_CANCELLED, orderId, json(EventTypes.ORDER_CANCELLED, orderId,
                new OrderCancelled(orderId, customerId, "Payment failed", Instant.now())));

        await().atMost(Duration.ofSeconds(30))
                .untilAsserted(() -> assertThat(notifications(orderId, "ORDER_CANCELLED")).isEqualTo(2)); // email + push
        await().during(Duration.ofSeconds(3)).atMost(Duration.ofSeconds(6))
                .untilAsserted(() -> assertThat(notifications(orderId, "ORDER_CANCELLED")).isEqualTo(2));
    }

    @Test
    void anEventThatArrivesBeforeOrderCreatedIsDeliveredAgainViaTheRetryTopic() {
        UUID orderId = UUID.randomUUID();
        UUID customerId = UUID.randomUUID();

        send(Topics.PAYMENT_FAILED, orderId, json(EventTypes.PAYMENT_FAILED, orderId,
                new PaymentFailed(orderId, "CARD_DECLINED")));          // the recipient is not known yet
        send(Topics.ORDER_CREATED, orderId, created(orderId, customerId));

        // first delivery fails ("no recipient yet"), the 5 second retry topic delivers it again
        await().atMost(Duration.ofSeconds(60))
                .untilAsserted(() -> assertThat(notifications(orderId, "PAYMENT_FAILED")).isEqualTo(2));
    }
}
