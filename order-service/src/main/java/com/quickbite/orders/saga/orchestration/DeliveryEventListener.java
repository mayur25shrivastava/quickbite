package com.quickbite.orders.saga.orchestration;

import com.quickbite.common.events.Topics;
import com.quickbite.common.messaging.DeadLetterRecorder;
import com.quickbite.common.messaging.PoisonMessageException;
import com.quickbite.common.messaging.RetrySettings;
import com.quickbite.orders.saga.OrderSagaService;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.annotation.DltHandler;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.annotation.RetryableTopic;
import org.springframework.kafka.retrytopic.TopicSuffixingStrategy;
import org.springframework.kafka.support.KafkaHeaders;
import org.springframework.messaging.handler.annotation.Header;
import org.springframework.retry.annotation.Backoff;
import org.springframework.stereotype.Component;

/**
 * In orchestration mode the orchestrator owns the stock and payment steps, but the delivery events (courier assigned,
 * picked up, delivered) are not part of the saga: they still move the order through {@link OrderSagaService}, exactly as
 * in choreography mode (where OrderSagaListener covers these topics too).
 */
@Component
@ConditionalOnProperty(name = "app.saga.mode", havingValue = "orchestration")
public class DeliveryEventListener {

    private final OrderSagaService saga;
    private final DeadLetterRecorder deadLetters;

    public DeliveryEventListener(OrderSagaService saga, DeadLetterRecorder deadLetters) {
        this.saga = saga;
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
            id = "order-delivery-listener",
            groupId = OrderSagaService.CONSUMER,
            topics = {Topics.COURIER_ASSIGNED, Topics.ORDER_PICKED_UP, Topics.ORDER_DELIVERED})
    public void onMessage(String json) {
        saga.handle(json);
    }

    @DltHandler
    public void onDeadLetter(String json, @Header(KafkaHeaders.RECEIVED_TOPIC) String topic) {
        deadLetters.record(OrderSagaService.CONSUMER, topic, json);
    }
}
