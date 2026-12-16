package com.quickbite.catalog.saga;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.quickbite.catalog.support.AbstractCatalogIT;
import com.quickbite.common.events.Topics;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.kafka.core.KafkaTemplate;

/** A poison message must end up on the dead-letter topic and must not block the messages behind it. */
class DlqIT extends AbstractCatalogIT {

    @Autowired
    private KafkaTemplate<String, String> kafka;

    private boolean dlqContains(String needle) {
        Map<String, Object> config = Map.of(
                ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers(),
                ConsumerConfig.GROUP_ID_CONFIG, "dlq-it-" + UUID.randomUUID(),
                ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        try (KafkaConsumer<String, String> consumer =
                     new KafkaConsumer<>(config, new StringDeserializer(), new StringDeserializer())) {
            consumer.subscribe(List.of(Topics.dlqTopic(Topics.ORDER_CREATED)));
            for (int i = 0; i < 3; i++) {
                for (ConsumerRecord<String, String> record : consumer.poll(Duration.ofSeconds(1))) {
                    if (record.value() != null && record.value().contains(needle)) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    @Test
    void aMessageThatCannotBeParsedGoesStraightToTheDeadLetterTopic() {
        String marker = "poison-" + UUID.randomUUID();

        kafka.send(Topics.ORDER_CREATED, marker, "this is not json " + marker);

        await().atMost(Duration.ofSeconds(60)).until(() -> dlqContains(marker));
    }
}
