package com.quickbite.catalog.saga;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.quickbite.catalog.support.AbstractCatalogIT;
import com.quickbite.common.events.EventEnvelope;
import com.quickbite.common.events.EventJson;
import com.quickbite.common.events.EventTypes;
import com.quickbite.common.events.OrderCancelled;
import com.quickbite.common.events.OrderCreated;
import com.quickbite.common.events.Topics;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;

/** The catalog's saga step against real PostgreSQL, Redis and Kafka: events go in through Kafka, effects are checked in the database. */
class StockSagaIT extends AbstractCatalogIT {

    @Autowired
    private KafkaTemplate<String, String> kafka;

    @Autowired
    private JdbcTemplate jdbc;

    private String sendCreated(UUID orderId, UUID itemId, int qty) {
        OrderCreated payload = new OrderCreated(orderId, UUID.randomUUID(), UUID.randomUUID(), "Napoli",
                List.of(new OrderCreated.Item(itemId, "Pizza", qty, new BigDecimal("9.50"))),
                new BigDecimal("9.50").multiply(BigDecimal.valueOf(qty)), "INR", "addr", "tok_success");
        String json = EventJson.toJson(EventEnvelope.of(
                EventTypes.ORDER_CREATED, orderId.toString(), "order-service", "corr", null, payload));
        kafka.send(Topics.ORDER_CREATED, orderId.toString(), json);
        return json;
    }

    private void sendCancelled(UUID orderId) {
        OrderCancelled payload = new OrderCancelled(orderId, UUID.randomUUID(), "PAYMENT_FAILED", Instant.now());
        kafka.send(Topics.ORDER_CANCELLED, orderId.toString(), EventJson.toJson(EventEnvelope.of(
                EventTypes.ORDER_CANCELLED, orderId.toString(), "order-service", "corr", null, payload)));
    }

    private int outboxCount(UUID orderId, String eventType) {
        Integer count = jdbc.queryForObject(
                "SELECT count(*) FROM outbox_events WHERE partition_key = ? AND event_type = ?",
                Integer.class, orderId.toString(), eventType);
        return count == null ? 0 : count;
    }

    @Test
    void orderCreatedReservesStockAndPublishesStockReserved() {
        UUID item = newItem(10);
        UUID orderId = UUID.randomUUID();

        sendCreated(orderId, item, 3);

        await().atMost(Duration.ofSeconds(30)).until(() -> outboxCount(orderId, EventTypes.STOCK_RESERVED) == 1);
        assertThat(inventoryOf(item).getAvailableQty()).isEqualTo(7);
        assertThat(inventoryOf(item).getReservedQty()).isEqualTo(3);
        // the outbox poller delivers it to Kafka and marks the row
        await().atMost(Duration.ofSeconds(30)).until(() -> {
            Integer sent = jdbc.queryForObject(
                    "SELECT count(*) FROM outbox_events WHERE partition_key = ? AND published_at IS NOT NULL",
                    Integer.class, orderId.toString());
            return sent != null && sent == 1;
        });
    }

    @Test
    void notEnoughStockPublishesStockRejectedAndKeepsTheStock() {
        UUID item = newItem(1);
        UUID orderId = UUID.randomUUID();

        sendCreated(orderId, item, 5);

        await().atMost(Duration.ofSeconds(30)).until(() -> outboxCount(orderId, EventTypes.STOCK_REJECTED) == 1);
        assertThat(inventoryOf(item).getAvailableQty()).isEqualTo(1);
        assertThat(outboxCount(orderId, EventTypes.STOCK_RESERVED)).isZero();
    }

    @Test
    void theSameEventDeliveredTwiceChangesNothing() {
        UUID item = newItem(10);
        UUID orderId = UUID.randomUUID();
        String json = sendCreated(orderId, item, 3);
        await().atMost(Duration.ofSeconds(30)).until(() -> outboxCount(orderId, EventTypes.STOCK_RESERVED) == 1);

        kafka.send(Topics.ORDER_CREATED, orderId.toString(), json); // redelivery of the very same event

        await().during(Duration.ofSeconds(3)).atMost(Duration.ofSeconds(10)).untilAsserted(() -> {
            assertThat(outboxCount(orderId, EventTypes.STOCK_RESERVED)).isEqualTo(1);
            assertThat(inventoryOf(item).getAvailableQty()).isEqualTo(7);
        });
    }

    @Test
    void orderCancelledGivesTheStockBack() {
        UUID item = newItem(10);
        UUID orderId = UUID.randomUUID();
        sendCreated(orderId, item, 4);
        await().atMost(Duration.ofSeconds(30)).until(() -> outboxCount(orderId, EventTypes.STOCK_RESERVED) == 1);

        sendCancelled(orderId);

        await().atMost(Duration.ofSeconds(30)).until(() -> outboxCount(orderId, EventTypes.STOCK_RELEASED) == 1);
        assertThat(inventoryOf(item).getAvailableQty()).isEqualTo(10);
        assertThat(inventoryOf(item).getReservedQty()).isZero();
    }
}
