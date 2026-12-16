package com.quickbite.orders.saga;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.notNullValue;

import com.quickbite.common.events.EventEnvelope;
import com.quickbite.common.events.EventJson;
import com.quickbite.common.events.EventTypes;
import com.quickbite.common.events.PaymentCompleted;
import com.quickbite.common.events.PaymentFailed;
import com.quickbite.common.events.StockRejected;
import com.quickbite.common.events.Topics;
import com.quickbite.orders.support.AbstractOrderIT;
import com.quickbite.orders.support.FakeCatalogServer.Item;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.kafka.core.KafkaTemplate;

/**
 * The order's saga step against real PostgreSQL and Kafka: a real order is placed through the API, the OTHER services'
 * answers are published to Kafka by the test, and the result is read through the API (the read model).
 * The complete flow across all services is checked by scripts/smoke-phase4.sh against the running stack.
 */
class OrderSagaIT extends AbstractOrderIT {

    private static final Duration PATIENCE = Duration.ofSeconds(60);

    @Autowired
    private KafkaTemplate<String, String> kafka;

    private final Item pizza = Item.of("Pizza", "249.00");
    private final UUID restaurantId = CATALOG.addRestaurant("Napoli Corner", true, pizza);

    private String placePizzaOrder() {
        String orderId = placeOrder(customerToken, newKey(), orderBody(restaurantId, Map.of(pizza.id(), 1)))
                .then().statusCode(201).extract().path("id");
        awaitView(orderId, "PENDING");
        return orderId;
    }

    private void awaitView(String orderId, String status) {
        await().atMost(PATIENCE).pollInterval(Duration.ofMillis(300)).untilAsserted(() ->
                as(customerToken).get("/api/orders/" + orderId).then().statusCode(200).body("status", equalTo(status)));
    }

    private int outboxCount(String orderId, String eventType) {
        return (int) count("SELECT count(*) FROM outbox_events WHERE partition_key = ? AND event_type = ?",
                orderId, eventType);
    }

    private <T> String send(String topic, String type, String orderId, T payload) {
        String json = EventJson.toJson(EventEnvelope.of(type, orderId, "test", "corr", null, payload));
        kafka.send(topic, orderId, json);
        return json;
    }

    private String sendPaymentCompleted(String orderId) {
        return send(Topics.PAYMENT_COMPLETED, EventTypes.PAYMENT_COMPLETED, orderId,
                new PaymentCompleted(UUID.fromString(orderId), UUID.randomUUID(), new BigDecimal("249.00"), "tok_success"));
    }

    @Test
    void paymentCompletedConfirmsTheOrder() {
        String orderId = placePizzaOrder();

        sendPaymentCompleted(orderId);

        awaitView(orderId, "CONFIRMED");
        as(customerToken).get("/api/orders/" + orderId).then().body("eta", notNullValue());
        assertThat(outboxCount(orderId, EventTypes.ORDER_CONFIRMED)).isEqualTo(1);
    }

    @Test
    void stockRejectedRejectsTheOrder() {
        String orderId = placePizzaOrder();

        send(Topics.STOCK_REJECTED, EventTypes.STOCK_REJECTED, orderId,
                new StockRejected(UUID.fromString(orderId), "Insufficient stock", List.of()));

        awaitView(orderId, "REJECTED");
    }

    @Test
    void paymentFailedCancelsTheOrderAndAnnouncesTheCancellationSoStockIsReleased() {
        String orderId = placePizzaOrder();

        send(Topics.PAYMENT_FAILED, EventTypes.PAYMENT_FAILED, orderId,
                new PaymentFailed(UUID.fromString(orderId), "CARD_DECLINED"));

        awaitView(orderId, "CANCELLED");
        assertThat(outboxCount(orderId, EventTypes.ORDER_CANCELLED)).isEqualTo(1);
    }

    @Test
    void thePaymentEventDeliveredTwiceConfirmsOnce() {
        String orderId = placePizzaOrder();
        String json = sendPaymentCompleted(orderId);
        awaitView(orderId, "CONFIRMED");

        kafka.send(Topics.PAYMENT_COMPLETED, orderId, json); // the same event again

        await().during(Duration.ofSeconds(3)).atMost(Duration.ofSeconds(10))
                .untilAsserted(() -> assertThat(outboxCount(orderId, EventTypes.ORDER_CONFIRMED)).isEqualTo(1));
    }

    @Test
    void aPaymentThatCompletesAfterTheCustomerCancelledTriggersTheCancellationAgain() {
        String orderId = placePizzaOrder();
        as(customerToken).body(Map.of("reason", "too slow")).post("/api/orders/" + orderId + "/cancel")
                .then().statusCode(200);
        awaitView(orderId, "CANCELLED");

        sendPaymentCompleted(orderId); // the payment was already in flight

        await().atMost(PATIENCE).until(() -> outboxCount(orderId, EventTypes.ORDER_CANCELLED) == 2);
        as(customerToken).get("/api/orders/" + orderId).then().body("status", equalTo("CANCELLED"));
    }
}
