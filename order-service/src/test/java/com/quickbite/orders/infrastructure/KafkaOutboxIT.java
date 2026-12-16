package com.quickbite.orders.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.github.dockerjava.api.DockerClient;
import com.quickbite.common.events.EventEnvelope;
import com.quickbite.common.events.EventJson;
import com.quickbite.common.events.EventTypes;
import com.quickbite.common.events.OrderCreated;
import com.quickbite.common.events.Topics;
import com.quickbite.orders.support.AbstractOrderIT;
import com.quickbite.orders.support.FakeCatalogServer.Item;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.ConsumerRecords;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.header.Header;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.Test;

/** The outbox against a REAL Kafka broker, including a broker that is frozen and then comes back. */
class KafkaOutboxIT extends AbstractOrderIT {

    private final Item pizza = Item.of("Pizza", "249.00");
    private final UUID restaurantId = CATALOG.addRestaurant("Napoli Corner", true, pizza);

    private String placePizzaOrder() {
        return placeOrder(customerToken, newKey(), orderBody(restaurantId, Map.of(pizza.id(), 2)))
                .then().statusCode(201).extract().path("id");
    }

    private boolean isPublished(String orderId) {
        return count("SELECT count(*) FROM outbox_events WHERE partition_key = ? AND topic = ? AND published_at IS NOT NULL",
                orderId, Topics.ORDER_CREATED) == 1;
    }

    /** Reads the topic from the beginning with a throw-away consumer group until a record with this key shows up. */
    private ConsumerRecord<String, String> awaitRecord(String topic, String key) {
        Properties props = new Properties();
        props.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers());
        props.put(ConsumerConfig.GROUP_ID_CONFIG, "it-" + UUID.randomUUID());
        props.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        props.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());
        props.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());
        try (KafkaConsumer<String, String> consumer = new KafkaConsumer<>(props)) {
            consumer.subscribe(List.of(topic));
            long deadline = System.currentTimeMillis() + 60_000;
            while (System.currentTimeMillis() < deadline) {
                ConsumerRecords<String, String> records = consumer.poll(Duration.ofMillis(500));
                for (ConsumerRecord<String, String> record : records) {
                    if (key.equals(record.key())) {
                        return record;
                    }
                }
            }
        }
        throw new AssertionError("No record with key " + key + " arrived on " + topic);
    }

    private static String header(ConsumerRecord<String, String> record, String name) {
        Header header = record.headers().lastHeader(name);
        return header == null ? null : new String(header.value(), StandardCharsets.UTF_8);
    }

    @Test
    void placedOrderIsPublishedToKafkaWithKeyHeadersAndEnvelope() {
        String orderId = placePizzaOrder();

        await().atMost(Duration.ofSeconds(60)).until(() -> isPublished(orderId));

        ConsumerRecord<String, String> record = awaitRecord(Topics.ORDER_CREATED, orderId);
        assertThat(record.key()).isEqualTo(orderId);
        assertThat(header(record, "eventType")).isEqualTo(EventTypes.ORDER_CREATED);
        EventEnvelope<OrderCreated> event = EventJson.fromJson(record.value(), OrderCreated.class);
        assertThat(header(record, "eventId")).isEqualTo(event.eventId().toString());
        assertThat(event.eventType()).isEqualTo(EventTypes.ORDER_CREATED);
        assertThat(event.producer()).isEqualTo("order-service");
        assertThat(event.aggregateId()).isEqualTo(orderId);
        assertThat(event.payload().orderId()).isEqualTo(UUID.fromString(orderId));
        assertThat(event.payload().customerId()).isEqualTo(customerId);
        assertThat(event.payload().totalAmount()).isEqualByComparingTo("498.00");
        assertThat(event.payload().items()).singleElement().satisfies(item -> {
            assertThat(item.name()).isEqualTo("Pizza");
            assertThat(item.qty()).isEqualTo(2);
        });
    }

    @Test
    void ordersAreAcceptedWhileKafkaIsDownAndTheEventArrivesAfterItReturns() throws Exception {
        DockerClient docker = KAFKA.getDockerClient();
        String containerId = KAFKA.getContainerId();
        String orderId;

        docker.pauseContainerCmd(containerId).exec(); // the broker freezes: connections hang, nothing is answered
        try {
            orderId = placePizzaOrder(); // still 201: the request never waits for Kafka
            Thread.sleep(3000);          // give the poller time to try (and fail) to publish

            assertThat(count("SELECT count(*) FROM orders WHERE id = ?", UUID.fromString(orderId))).isEqualTo(1);
            assertThat(isPublished(orderId)).as("cannot be published while Kafka is frozen").isFalse();
        } finally {
            docker.unpauseContainerCmd(containerId).exec();
        }

        // Kafka is back: the poller delivers the stored event. (At-least-once: a duplicate is possible and allowed.)
        String finalOrderId = orderId;
        await().atMost(Duration.ofSeconds(90)).until(() -> isPublished(finalOrderId));
        ConsumerRecord<String, String> record = awaitRecord(Topics.ORDER_CREATED, orderId);
        assertThat(EventJson.fromJson(record.value(), OrderCreated.class).payload().orderId())
                .isEqualTo(UUID.fromString(orderId));
    }
}
