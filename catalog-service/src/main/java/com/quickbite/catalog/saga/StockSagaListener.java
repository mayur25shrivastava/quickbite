package com.quickbite.catalog.saga;

import com.quickbite.common.events.Topics;
import com.quickbite.common.messaging.DeadLetterRecorder;
import com.quickbite.common.messaging.PoisonMessageException;
import com.quickbite.common.messaging.RetrySettings;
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
 * Kafka entry point of the catalog's saga step.
 *
 * <p><b>Non-blocking retries.</b> When {@link StockSagaService} throws, the message is NOT retried in place (that would
 * stall every other message on the partition). It is copied to {@code <topic>.retry-5000}, later to
 * {@code <topic>.retry-30000}, and after the last attempt to {@code <topic>.dlq}; meanwhile this consumer carries on
 * with the next messages. A message that cannot even be parsed (poison) goes straight to the dead-letter topic.
 */
@Component
@ConditionalOnProperty(name = "app.saga.mode", havingValue = "choreography", matchIfMissing = true)
public class StockSagaListener {

    private final StockSagaService saga;
    private final DeadLetterRecorder deadLetters;

    public StockSagaListener(StockSagaService saga, DeadLetterRecorder deadLetters) {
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
            id = "catalog-stock-listener",
            groupId = StockSagaService.CONSUMER,
            topics = {Topics.ORDER_CREATED, Topics.ORDER_CANCELLED, Topics.ORDER_DELIVERED})
    public void onMessage(String json) {
        saga.handle(json);
    }

    @DltHandler
    public void onDeadLetter(String json, @Header(KafkaHeaders.RECEIVED_TOPIC) String topic) {
        deadLetters.record(StockSagaService.CONSUMER, topic, json);
    }
}
