package com.quickbite.delivery.saga;

import com.quickbite.common.events.EventTypes;
import com.quickbite.common.events.OrderConfirmed;
import com.quickbite.common.events.Topics;
import com.quickbite.common.messaging.DeadLetterRecorder;
import com.quickbite.common.messaging.EventParsing;
import com.quickbite.common.messaging.PoisonMessageException;
import com.quickbite.common.messaging.RetrySettings;
import com.quickbite.delivery.application.DeliveryService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.DltHandler;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.annotation.RetryableTopic;
import org.springframework.kafka.retrytopic.TopicSuffixingStrategy;
import org.springframework.kafka.support.KafkaHeaders;
import org.springframework.messaging.handler.annotation.Header;
import org.springframework.retry.annotation.Backoff;
import org.springframework.stereotype.Component;

/** Kafka entry point of the delivery service: reacts to {@code OrderConfirmed}. Retry/DLQ as in the other services. */
@Component
public class DeliveryEventListener {

    private static final Logger log = LoggerFactory.getLogger(DeliveryEventListener.class);

    private final DeliveryService deliveries;
    private final DeadLetterRecorder deadLetters;

    public DeliveryEventListener(DeliveryService deliveries, DeadLetterRecorder deadLetters) {
        this.deliveries = deliveries;
        this.deadLetters = deadLetters;
    }

    @RetryableTopic(
            attempts = RetrySettings.ATTEMPTS,
            backoff = @Backoff(delay = RetrySettings.FIRST_DELAY_MS, multiplier = RetrySettings.MULTIPLIER),
            numPartitions = RetrySettings.PARTITIONS,
            replicationFactor = RetrySettings.REPLICATION,
            retryTopicSuffix = RetrySettings.RETRY_SUFFIX,
            dltTopicSuffix = RetrySettings.DLQ_SUFFIX,
            topicSuffixingStrategy = TopicSuffixingStrategy.SUFFIX_WITH_DELAY_VALUE,
            exclude = PoisonMessageException.class)
    @KafkaListener(id = "delivery-listener", groupId = DeliveryService.CONSUMER, topics = Topics.ORDER_CONFIRMED)
    public void onMessage(String json) {
        String type = EventParsing.eventType(json);
        if (EventTypes.ORDER_CONFIRMED.equals(type)) {
            deliveries.onOrderConfirmed(EventParsing.parse(json, OrderConfirmed.class));
        } else {
            log.debug("Ignoring event of type {}", type);
        }
    }

    @DltHandler
    public void onDeadLetter(String json, @Header(KafkaHeaders.RECEIVED_TOPIC) String topic) {
        deadLetters.record(DeliveryService.CONSUMER, topic, json);
    }
}
