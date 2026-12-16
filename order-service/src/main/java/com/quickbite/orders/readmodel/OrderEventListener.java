package com.quickbite.orders.readmodel;

import com.quickbite.common.events.Topics;
import com.quickbite.common.messaging.DeadLetterRecorder;
import com.quickbite.common.messaging.PoisonMessageException;
import com.quickbite.common.messaging.RetrySettings;
import org.springframework.kafka.annotation.DltHandler;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.annotation.RetryableTopic;
import org.springframework.kafka.retrytopic.TopicSuffixingStrategy;
import org.springframework.kafka.support.KafkaHeaders;
import org.springframework.messaging.handler.annotation.Header;
import org.springframework.retry.annotation.Backoff;
import org.springframework.stereotype.Component;

/**
 * Kafka entry point of the projection. It only hands the raw JSON to the projector.
 *
 * <p>Failures use non-blocking retry topics ({@code <topic>.retry-5000}, {@code .retry-30000}) and end in
 * {@code <topic>.dlq}. A status event whose order is not in the read model yet (the "created" event is still on its
 * way) is a normal reason to retry; a malformed message is poison and goes straight to the dead-letter topic.
 */
@Component
public class OrderEventListener {

    static final String GROUP = "order-projection";

    private final OrderProjector projector;
    private final DeadLetterRecorder deadLetters;

    public OrderEventListener(OrderProjector projector, DeadLetterRecorder deadLetters) {
        this.projector = projector;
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
    @KafkaListener(
            id = "order-projection-listener",
            groupId = GROUP,
            topics = {Topics.ORDER_CREATED, Topics.ORDER_CONFIRMED, Topics.ORDER_CANCELLED, Topics.ORDER_REJECTED,
                    Topics.COURIER_ASSIGNED, Topics.ORDER_PICKED_UP, Topics.ORDER_DELIVERED})
    public void onMessage(String json) {
        try {
            projector.project(json);
        } catch (IllegalArgumentException e) {
            throw new PoisonMessageException("Malformed order event: " + e.getMessage(), e);
        }
    }

    @DltHandler
    public void onDeadLetter(String json, @Header(KafkaHeaders.RECEIVED_TOPIC) String topic) {
        deadLetters.record(GROUP, topic, json);
    }
}
