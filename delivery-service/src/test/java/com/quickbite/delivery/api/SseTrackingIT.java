package com.quickbite.delivery.api;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.nullValue;

import com.quickbite.common.events.EventEnvelope;
import com.quickbite.common.events.EventJson;
import com.quickbite.common.events.EventTypes;
import com.quickbite.common.events.OrderConfirmed;
import com.quickbite.common.events.Topics;
import com.quickbite.delivery.support.AbstractDeliveryIT;
import com.quickbite.delivery.support.SseClient;
import com.quickbite.delivery.support.TestTokens;
import com.quickbite.delivery.tracking.LocationSimulator;
import com.quickbite.delivery.tracking.TrackingEventListener;
import com.quickbite.delivery.tracking.TrackingHub;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.MessageListenerContainer;

/**
 * Live tracking end to end: real PostgreSQL and Kafka, a real HTTP connection to the SSE endpoint. The simulator's
 * scheduled run is switched off in tests; they call {@link LocationSimulator#pingActiveDeliveries()} themselves, so
 * nothing depends on timing.
 */
class SseTrackingIT extends AbstractDeliveryIT {

    private static final Duration PATIENCE = Duration.ofSeconds(60);

    @Autowired
    private KafkaTemplate<String, String> kafka;

    @Autowired
    private LocationSimulator simulator;

    @Autowired
    private TrackingHub hub;

    @Autowired
    private KafkaListenerEndpointRegistry registry;

    private final UUID courierId = UUID.randomUUID();
    private final String courierToken = TestTokens.forUser(courierId, "COURIER");
    private final UUID customerId = UUID.randomUUID();
    private final String customerToken = TestTokens.forUser(customerId, "CUSTOMER");

    @BeforeEach
    void clean() {
        jdbc.update("UPDATE couriers SET available = FALSE");
        jdbc.update("DELETE FROM deliveries WHERE status = 'UNASSIGNED'");
        waitUntilTheTrackingListenerHasItsPartitions();
    }

    /** The tracking listener starts at the newest offset; events sent before it joined the group would be missed. */
    private void waitUntilTheTrackingListenerHasItsPartitions() {
        await().atMost(PATIENCE).untilAsserted(() -> {
            MessageListenerContainer container = registry.getListenerContainer(TrackingEventListener.LISTENER_ID);
            assertThat(container).isNotNull();
            assertThat(container.getAssignedPartitions()).isNotEmpty();
        });
    }

    private UUID assignedOrderOf(UUID customer) {
        as(courierToken).body(Map.of("name", "Asha", "available", true)).put("/api/delivery/couriers/me")
                .then().statusCode(200);
        UUID orderId = UUID.randomUUID();
        OrderConfirmed payload = new OrderConfirmed(orderId, customer, UUID.randomUUID(), Instant.now().plusSeconds(1800));
        kafka.send(Topics.ORDER_CONFIRMED, orderId.toString(), EventJson.toJson(EventEnvelope.of(
                EventTypes.ORDER_CONFIRMED, orderId.toString(), "order-service", "corr", null, payload)));
        await().atMost(PATIENCE).until(() -> "ASSIGNED".equals(
                jdbc.queryForList("SELECT status FROM deliveries WHERE order_id = ?", String.class, orderId)
                        .stream().findFirst().orElse(null)));
        // The tracking projection is fed from Kafka asynchronously: wait until the customer can actually see it.
        String owner = TestTokens.forUser(customer, "CUSTOMER");
        await().atMost(PATIENCE).until(() -> as(owner).get("/api/tracking/orders/" + orderId).statusCode() == 200);
        return orderId;
    }

    private String streamUrl(UUID orderId) {
        return "http://localhost:" + port + "/api/tracking/orders/" + orderId + "/stream";
    }

    private long pingCount(UUID orderId) {
        return count("SELECT count(*) FROM location_pings WHERE order_id = ?", orderId);
    }

    // ------------------------------------------------------------------ security

    @Test
    void trackingNeedsAToken() {
        UUID orderId = UUID.randomUUID();

        given().port(port).get("/api/tracking/orders/" + orderId).then().statusCode(401);
        given().port(port).get("/api/tracking/orders/" + orderId + "/stream").then().statusCode(401);
    }

    @Test
    void onlyTheCustomerOfTheOrderCanTrackIt() {
        UUID orderId = assignedOrderOf(customerId);
        String stranger = TestTokens.forUser(UUID.randomUUID(), "CUSTOMER");

        as(stranger).get("/api/tracking/orders/" + orderId).then().statusCode(404);
        as(stranger).get("/api/tracking/orders/" + orderId + "/stream").then().statusCode(404);
        as(courierToken).get("/api/tracking/orders/" + orderId).then().statusCode(404); // not the customer either
        as(customerToken).get("/api/tracking/orders/" + UUID.randomUUID()).then().statusCode(404);
        assertThat(hub.subscriberCount(orderId)).isZero();
    }

    // ------------------------------------------------------------------ snapshot

    @Test
    void snapshotHasAStatusButNoPositionBeforeTheFirstPing() {
        UUID orderId = assignedOrderOf(customerId);

        as(customerToken).get("/api/tracking/orders/" + orderId).then().statusCode(200)
                .body("orderId", equalTo(orderId.toString()))
                .body("status", equalTo("ASSIGNED"))
                .body("courierId", equalTo(courierId.toString()))
                .body("lat", nullValue());
    }

    @Test
    void snapshotShowsTheLatestPing() {
        UUID orderId = assignedOrderOf(customerId);
        simulator.pingActiveDeliveries();
        simulator.pingActiveDeliveries();

        double progress = as(customerToken).get("/api/tracking/orders/" + orderId).then().statusCode(200)
                .body("stage", equalTo("TO_RESTAURANT"))
                .extract().jsonPath().getDouble("progress");

        assertThat(progress).isEqualTo(0.2);
    }

    // ------------------------------------------------------------------ the stream

    @Test
    void theStreamStartsWithASnapshotThenDeliversLocationAndStatusEventsAndEndsWhenDelivered() throws Exception {
        UUID orderId = assignedOrderOf(customerId);

        try (SseClient client = new SseClient(streamUrl(orderId), customerToken)) {
            assertThat(client.statusCode()).isEqualTo(200);
            await().atMost(PATIENCE).until(() -> !client.eventNames().isEmpty());
            assertThat(client.eventNames().get(0)).isEqualTo("snapshot");
            assertThat(client.dataLines().get(0)).contains(orderId.toString()).contains("\"status\":\"ASSIGNED\"");

            simulator.pingActiveDeliveries();
            simulator.pingActiveDeliveries();
            await().atMost(PATIENCE).until(() -> client.eventNames().stream().filter("location"::equals).count() >= 2);
            assertThat(client.dataLines()).anyMatch(data ->
                    data.contains(orderId.toString()) && data.contains("\"stage\":\"TO_RESTAURANT\""));

            as(courierToken).post("/api/delivery/orders/" + orderId + "/pickup").then().statusCode(200);
            await().atMost(PATIENCE).until(() -> client.dataLines().stream().anyMatch(d -> d.contains("PICKED_UP")));

            as(courierToken).post("/api/delivery/orders/" + orderId + "/deliver").then().statusCode(200);
            await().atMost(PATIENCE).until(() -> client.dataLines().stream().anyMatch(d -> d.contains("DELIVERED")));
            await().atMost(PATIENCE).until(client::isFinished);
            assertThat(client.eventNames()).contains("status");
            assertThat(hub.subscriberCount(orderId)).isZero();
        }
    }

    @Test
    void aStreamOfAnAlreadyDeliveredOrderSendsTheSnapshotAndCloses() throws Exception {
        UUID orderId = assignedOrderOf(customerId);
        as(courierToken).post("/api/delivery/orders/" + orderId + "/pickup").then().statusCode(200);
        as(courierToken).post("/api/delivery/orders/" + orderId + "/deliver").then().statusCode(200);

        try (SseClient client = new SseClient(streamUrl(orderId), customerToken)) {
            assertThat(client.statusCode()).isEqualTo(200);
            await().atMost(PATIENCE).until(client::isFinished);
            assertThat(client.eventNames()).containsExactly("snapshot");
            assertThat(client.dataLines().get(0)).contains("\"status\":\"DELIVERED\"");
        }
    }

    @Test
    void twoWatchersOfTheSameOrderBothReceiveTheUpdates() throws Exception {
        UUID orderId = assignedOrderOf(customerId);

        try (SseClient first = new SseClient(streamUrl(orderId), customerToken);
                SseClient second = new SseClient(streamUrl(orderId), customerToken)) {
            await().atMost(PATIENCE).until(() -> hub.subscriberCount(orderId) == 2);

            simulator.pingActiveDeliveries();

            await().atMost(PATIENCE).until(() -> first.eventNames().contains("location")
                    && second.eventNames().contains("location"));
        }
    }

    // ------------------------------------------------------------------ simulator and retention

    @Test
    void pingingStopsWhenALegIsFinishedAndTheSecondLegCountsSeparately() {
        UUID orderId = assignedOrderOf(customerId);

        for (int i = 0; i < 12; i++) {
            simulator.pingActiveDeliveries();
        }
        assertThat(pingCount(orderId)).isEqualTo(10); // stepsPerLeg
        assertThat(count("SELECT count(*) FROM outbox_events WHERE partition_key = ? AND event_type = ?",
                orderId.toString(), EventTypes.LOCATION_UPDATED)).isEqualTo(10);

        as(courierToken).post("/api/delivery/orders/" + orderId + "/pickup").then().statusCode(200);
        for (int i = 0; i < 3; i++) {
            simulator.pingActiveDeliveries();
        }

        assertThat(count("SELECT count(*) FROM location_pings WHERE order_id = ? AND stage = 'TO_CUSTOMER'", orderId))
                .isEqualTo(3);
    }

    @Test
    void pingsOlderThanTheRetentionAreDeleted() {
        UUID oldOrder = UUID.randomUUID();
        jdbc.update("INSERT INTO location_pings (order_id, courier_id, stage, lat, lng, progress, recorded_at)"
                        + " VALUES (?, ?, 'TO_RESTAURANT', 22.7, 75.8, 0.1, ?)",
                oldOrder, UUID.randomUUID(), Timestamp.from(Instant.now().minus(Duration.ofDays(2))));
        UUID freshOrder = UUID.randomUUID();
        jdbc.update("INSERT INTO location_pings (order_id, courier_id, stage, lat, lng, progress, recorded_at)"
                        + " VALUES (?, ?, 'TO_RESTAURANT', 22.7, 75.8, 0.1, ?)",
                freshOrder, UUID.randomUUID(), Timestamp.from(Instant.now()));

        simulator.deleteOldPings();

        assertThat(pingCount(oldOrder)).isZero();
        assertThat(pingCount(freshOrder)).isEqualTo(1);
    }
}