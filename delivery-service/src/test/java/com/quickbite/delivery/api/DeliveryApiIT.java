package com.quickbite.delivery.api;

import static org.assertj.core.api.Assertions.assertThat;
import static io.restassured.RestAssured.given;
import static org.awaitility.Awaitility.await;
import static org.hamcrest.Matchers.equalTo;

import com.quickbite.common.events.EventEnvelope;
import com.quickbite.common.events.EventJson;
import com.quickbite.common.events.EventTypes;
import com.quickbite.common.events.OrderConfirmed;
import com.quickbite.common.events.Topics;
import com.quickbite.delivery.support.AbstractDeliveryIT;
import com.quickbite.delivery.support.TestTokens;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.kafka.core.KafkaTemplate;

/** The delivery service end to end against real PostgreSQL and Kafka: OrderConfirmed in, courier REST calls, events out. */
class DeliveryApiIT extends AbstractDeliveryIT {

    private static final Duration PATIENCE = Duration.ofSeconds(60);

    @Autowired
    private KafkaTemplate<String, String> kafka;

    private final UUID courierId = UUID.randomUUID();
    private final String courierToken = TestTokens.forUser(courierId, "COURIER");

    /** Tests share one database: start each one with nobody available and nothing waiting. */
    @BeforeEach
    void clean() {
        jdbc.update("UPDATE couriers SET available = FALSE");
        jdbc.update("DELETE FROM deliveries WHERE status = 'UNASSIGNED'");
    }

    private String sendConfirmed(UUID orderId) {
        OrderConfirmed payload = new OrderConfirmed(orderId, UUID.randomUUID(), UUID.randomUUID(),
                Instant.now().plusSeconds(1800));
        String json = EventJson.toJson(EventEnvelope.of(
                EventTypes.ORDER_CONFIRMED, orderId.toString(), "order-service", "corr", null, payload));
        kafka.send(Topics.ORDER_CONFIRMED, orderId.toString(), json);
        return json;
    }

    private void goOnline(String token, String name) {
        as(token).body(Map.of("name", name, "available", true)).put("/api/delivery/couriers/me")
                .then().statusCode(200).body("available", equalTo(true));
    }

    private String deliveryStatus(UUID orderId) {
        return jdbc.queryForList("SELECT status FROM deliveries WHERE order_id = ?", String.class, orderId)
                .stream().findFirst().orElse(null);
    }

    private int outboxCount(UUID orderId, String eventType) {
        return (int) count("SELECT count(*) FROM outbox_events WHERE partition_key = ? AND event_type = ?",
                orderId.toString(), eventType);
    }

    // ------------------------------------------------------------------ security

    @Test
    void onlyCouriersMayUseTheApi() {
        as(TestTokens.forUser(UUID.randomUUID(), "CUSTOMER"))
                .body(Map.of("name", "x", "available", true)).put("/api/delivery/couriers/me").then().statusCode(403);
        given().port(port).get("/api/delivery/couriers/me/current").then().statusCode(401);
    }

    @Test
    void courierNameIsRequired() {
        as(courierToken).body(Map.of("name", " ", "available", true)).put("/api/delivery/couriers/me")
                .then().statusCode(400);
    }

    // ------------------------------------------------------------------ assignment

    @Test
    void confirmedOrderIsAssignedToAnAvailableCourierAndAnnounced() {
        goOnline(courierToken, "Asha");
        UUID orderId = UUID.randomUUID();

        sendConfirmed(orderId);

        await().atMost(PATIENCE).until(() -> "ASSIGNED".equals(deliveryStatus(orderId)));
        as(courierToken).get("/api/delivery/couriers/me/current").then().statusCode(200)
                .body("orderId", equalTo(orderId.toString()))
                .body("courierId", equalTo(courierId.toString()))
                .body("status", equalTo("ASSIGNED"));
        assertThat(outboxCount(orderId, EventTypes.COURIER_ASSIGNED)).isEqualTo(1);
    }

    @Test
    void anOrderConfirmedWithoutACourierWaitsUntilOneGoesOnline() {
        UUID orderId = UUID.randomUUID();
        sendConfirmed(orderId);
        await().atMost(PATIENCE).until(() -> "UNASSIGNED".equals(deliveryStatus(orderId)));
        assertThat(outboxCount(orderId, EventTypes.COURIER_ASSIGNED)).isZero();

        // Going online hands the waiting order to the courier at once, so the reply says available=false: not asserted here.
        as(courierToken).body(Map.of("name", "Asha", "available", true)).put("/api/delivery/couriers/me")
                .then().statusCode(200);

        assertThat(deliveryStatus(orderId)).isEqualTo("ASSIGNED");
        assertThat(outboxCount(orderId, EventTypes.COURIER_ASSIGNED)).isEqualTo(1);
    }

    @Test
    void theSameConfirmedEventDeliveredTwiceCreatesOneDelivery() {
        goOnline(courierToken, "Asha");
        UUID orderId = UUID.randomUUID();
        String json = sendConfirmed(orderId);
        await().atMost(PATIENCE).until(() -> "ASSIGNED".equals(deliveryStatus(orderId)));

        kafka.send(Topics.ORDER_CONFIRMED, orderId.toString(), json);

        await().during(Duration.ofSeconds(3)).atMost(Duration.ofSeconds(10)).untilAsserted(() -> {
            assertThat(count("SELECT count(*) FROM deliveries WHERE order_id = ?", orderId)).isEqualTo(1);
            assertThat(outboxCount(orderId, EventTypes.COURIER_ASSIGNED)).isEqualTo(1);
        });
    }

    // ------------------------------------------------------------------ pickup and delivery

    @Test
    void courierPicksUpAndDeliversAndThenBecomesAvailableAgain() {
        goOnline(courierToken, "Asha");
        UUID orderId = UUID.randomUUID();
        sendConfirmed(orderId);
        await().atMost(PATIENCE).until(() -> "ASSIGNED".equals(deliveryStatus(orderId)));

        as(courierToken).post("/api/delivery/orders/" + orderId + "/deliver").then().statusCode(409); // not picked up yet
        as(courierToken).post("/api/delivery/orders/" + orderId + "/pickup").then().statusCode(200)
                .body("status", equalTo("PICKED_UP"));
        as(courierToken).post("/api/delivery/orders/" + orderId + "/pickup").then().statusCode(200); // repeat is fine
        as(courierToken).post("/api/delivery/orders/" + orderId + "/deliver").then().statusCode(200)
                .body("status", equalTo("DELIVERED"));

        assertThat(outboxCount(orderId, EventTypes.ORDER_PICKED_UP)).isEqualTo(1);
        assertThat(outboxCount(orderId, EventTypes.ORDER_DELIVERED)).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM couriers WHERE id = ? AND available", courierId)).isEqualTo(1);
        as(courierToken).get("/api/delivery/couriers/me/current").then().statusCode(204);
        await().atMost(PATIENCE).until(() -> count(
                "SELECT count(*) FROM outbox_events WHERE partition_key = ? AND published_at IS NOT NULL",
                orderId.toString()) == 3);
    }

    @Test
    void anotherCourierCannotTouchSomeoneElsesDelivery() {
        goOnline(courierToken, "Asha");
        UUID orderId = UUID.randomUUID();
        sendConfirmed(orderId);
        await().atMost(PATIENCE).until(() -> "ASSIGNED".equals(deliveryStatus(orderId)));

        String otherToken = TestTokens.forUser(UUID.randomUUID(), "COURIER");
        as(otherToken).post("/api/delivery/orders/" + orderId + "/pickup").then().statusCode(404);
        as(otherToken).post("/api/delivery/orders/" + UUID.randomUUID() + "/pickup").then().statusCode(404);
    }

    @Test
    void aBusyCourierCannotGoAvailableAgain() {
        goOnline(courierToken, "Asha");
        UUID orderId = UUID.randomUUID();
        sendConfirmed(orderId);
        await().atMost(PATIENCE).until(() -> "ASSIGNED".equals(deliveryStatus(orderId)));

        as(courierToken).body(Map.of("name", "Asha", "available", true)).put("/api/delivery/couriers/me")
                .then().statusCode(409);
    }

    @Test
    void finishingADeliveryHandsTheNextWaitingOrderToTheSameCourier() {
        goOnline(courierToken, "Asha");
        UUID first = UUID.randomUUID();
        sendConfirmed(first);
        await().atMost(PATIENCE).until(() -> "ASSIGNED".equals(deliveryStatus(first)));
        UUID second = UUID.randomUUID();
        sendConfirmed(second); // nobody else is available: waits
        await().atMost(PATIENCE).until(() -> "UNASSIGNED".equals(deliveryStatus(second)));

        as(courierToken).post("/api/delivery/orders/" + first + "/pickup").then().statusCode(200);
        as(courierToken).post("/api/delivery/orders/" + first + "/deliver").then().statusCode(200);

        assertThat(deliveryStatus(second)).isEqualTo("ASSIGNED");
        assertThat(outboxCount(second, EventTypes.COURIER_ASSIGNED)).isEqualTo(1);
    }
}