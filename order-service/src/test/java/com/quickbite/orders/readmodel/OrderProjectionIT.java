package com.quickbite.orders.readmodel;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.hasSize;

import com.quickbite.common.events.EventEnvelope;
import com.quickbite.common.events.EventJson;
import com.quickbite.common.events.EventTypes;
import com.quickbite.common.events.OrderConfirmed;
import com.quickbite.common.events.OrderCreated;
import com.quickbite.common.events.Topics;
import com.quickbite.orders.support.AbstractOrderIT;
import com.quickbite.orders.support.FakeCatalogServer.Item;
import com.quickbite.orders.support.TestTokens;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.kafka.core.KafkaTemplate;

/**
 * CQRS end to end: the write side saves the order and the outbox event, the poller publishes it to Kafka, the projector
 * builds the read model, and GET answers from it. The read side is eventually consistent, so tests wait for it.
 */
class OrderProjectionIT extends AbstractOrderIT {

    private static final Duration PATIENCE = Duration.ofSeconds(60);

    @Autowired
    private KafkaTemplate<String, String> kafka;

    private final Item pizza = Item.of("Pizza", "249.00");
    private final UUID restaurantId = CATALOG.addRestaurant("Napoli Corner", true, pizza);

    private String placePizzaOrder() {
        return placeOrder(customerToken, newKey(), orderBody(restaurantId, Map.of(pizza.id(), 2)))
                .then().statusCode(201).extract().path("id");
    }

    private void awaitView(String token, String orderId, String expectedStatus) {
        await().atMost(PATIENCE).pollInterval(Duration.ofMillis(300)).untilAsserted(() ->
                as(token).get("/api/orders/" + orderId).then().statusCode(200).body("status", equalTo(expectedStatus)));
    }

    private void publish(String orderId, EventEnvelope<?> event) throws Exception {
        kafka.send(event.eventType().equals(EventTypes.ORDER_CREATED) ? Topics.ORDER_CREATED : Topics.ORDER_CONFIRMED,
                orderId, EventJson.toJson(event)).get(30, TimeUnit.SECONDS);
    }

    @Test
    void newOrderAppearsInTheReadModelWithItsTimeline() {
        String orderId = placePizzaOrder();

        awaitView(customerToken, orderId, "PENDING");

        as(customerToken).get("/api/orders/" + orderId).then().statusCode(200)
                .body("orderId", equalTo(orderId))
                .body("restaurantName", equalTo("Napoli Corner"))
                .body("totalAmount", equalTo(498.0f))
                .body("currency", equalTo("INR"))
                .body("items", hasSize(1))
                .body("items[0].name", equalTo("Pizza"))
                .body("items[0].qty", equalTo(2))
                .body("timeline", hasSize(1))
                .body("timeline[0].status", equalTo("PENDING"));
    }

    @Test
    void cancellationReachesTheReadModel() {
        String orderId = placePizzaOrder();
        awaitView(customerToken, orderId, "PENDING");

        as(customerToken).body(Map.of("reason", "too slow")).post("/api/orders/" + orderId + "/cancel")
                .then().statusCode(200);

        awaitView(customerToken, orderId, "CANCELLED");
        as(customerToken).get("/api/orders/" + orderId).then()
                .body("timeline", hasSize(2))
                .body("timeline[1].status", equalTo("CANCELLED"))
                .body("timeline[1].reason", equalTo("too slow"));
    }

    @Test
    void onlyTheOwnerOrAnAdminCanReadAnOrder() {
        String orderId = placePizzaOrder();
        awaitView(customerToken, orderId, "PENDING");
        String stranger = TestTokens.forUser(UUID.randomUUID(), "CUSTOMER");
        String admin = TestTokens.forUser(UUID.randomUUID(), "ADMIN");

        as(stranger).get("/api/orders/" + orderId).then().statusCode(404);
        as(admin).get("/api/orders/" + orderId).then().statusCode(200);
        anonymous().get("/api/orders/" + orderId).then().statusCode(401);
        as(customerToken).get("/api/orders/" + UUID.randomUUID()).then().statusCode(404);
    }

    @Test
    void myOrdersListsOnlyMyOrdersNewestFirstWithPaging() {
        String me = TestTokens.forUser(UUID.randomUUID(), "CUSTOMER");
        String first = placeOrder(me, newKey(), orderBody(restaurantId, Map.of(pizza.id(), 1)))
                .then().statusCode(201).extract().path("id");
        String second = placeOrder(me, newKey(), orderBody(restaurantId, Map.of(pizza.id(), 2)))
                .then().statusCode(201).extract().path("id");
        placePizzaOrder(); // somebody else's order must not show up
        awaitView(me, first, "PENDING");
        awaitView(me, second, "PENDING");

        as(me).get("/api/orders").then().statusCode(200)
                .body("totalElements", equalTo(2))
                .body("content", hasSize(2))
                .body("content[0].orderId", equalTo(second))
                .body("content[1].orderId", equalTo(first));
        as(me).queryParam("size", 1).queryParam("page", 1).get("/api/orders").then().statusCode(200)
                .body("totalPages", equalTo(2))
                .body("content", hasSize(1))
                .body("content[0].orderId", equalTo(first));
    }

    @Test
    void invalidPagingIs400() {
        as(customerToken).queryParam("size", 0).get("/api/orders").then().statusCode(400);
        as(customerToken).queryParam("size", 51).get("/api/orders").then().statusCode(400);
        as(customerToken).queryParam("page", -1).get("/api/orders").then().statusCode(400);
    }

    @Test
    void redeliveredEventsChangeNothing() throws Exception {
        UUID orderId = UUID.randomUUID();
        OrderCreated payload = new OrderCreated(orderId, customerId, restaurantId, "Napoli Corner",
                List.of(new OrderCreated.Item(pizza.id(), "Pizza", 1, new BigDecimal("249.00"))),
                new BigDecimal("249.00"), "INR", "12 Lake Road", "tok_success");
        EventEnvelope<OrderCreated> created = EventEnvelope.of(
                EventTypes.ORDER_CREATED, orderId.toString(), "order-service", null, null, payload);
        EventEnvelope<OrderConfirmed> confirmed = EventEnvelope.of(
                EventTypes.ORDER_CONFIRMED, orderId.toString(), "order-service", null, null,
                new OrderConfirmed(orderId, customerId, restaurantId, Instant.now().plusSeconds(1800)));

        // At-least-once delivery means duplicates happen: send each event twice, and the "created" event a third time
        // under a fresh event id (the same order created again).
        publish(orderId.toString(), created);
        publish(orderId.toString(), created);
        publish(orderId.toString(), confirmed);
        publish(orderId.toString(), confirmed);
        publish(orderId.toString(), EventEnvelope.of(
                EventTypes.ORDER_CREATED, orderId.toString(), "order-service", null, null, payload));

        awaitView(customerToken, orderId.toString(), "CONFIRMED");
        // Same partition key = processed in order, so once CONFIRMED is visible the earlier duplicates are done;
        // the trailing "created again" is the last message of the partition: wait until it was consumed too.
        await().atMost(PATIENCE).untilAsserted(() -> assertThat(count(
                "SELECT count(*) FROM processed_events WHERE consumer = 'order-projection' AND event_id IN (?, ?)",
                created.eventId(), confirmed.eventId())).isEqualTo(2));
        Thread.sleep(1500);

        as(customerToken).get("/api/orders/" + orderId).then().statusCode(200)
                .body("status", equalTo("CONFIRMED"))
                .body("timeline", hasSize(2))
                .body("timeline[0].status", equalTo("PENDING"))
                .body("timeline[1].status", equalTo("CONFIRMED"));
        assertThat(count("SELECT count(*) FROM order_view WHERE order_id = ?", orderId)).isEqualTo(1);
    }
}
