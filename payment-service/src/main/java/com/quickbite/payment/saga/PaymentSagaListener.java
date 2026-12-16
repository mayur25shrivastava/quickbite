package com.quickbite.payment.saga;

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

/** Kafka entry point of the payment service. Retry and dead-letter behaviour as described in the catalog listener. */
@Component
@ConditionalOnProperty(name = "app.saga.mode", havingValue = "choreography", matchIfMissing = true)
public class PaymentSagaListener {

    private final PaymentSagaService saga;
    private final DeadLetterRecorder deadLetters;

    public PaymentSagaListener(PaymentSagaService saga, DeadLetterRecorder deadLetters) {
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
            id = "payment-listener",
            groupId = PaymentSagaService.CONSUMER,
            topics = {Topics.ORDER_CREATED, Topics.STOCK_RESERVED, Topics.ORDER_CANCELLED})
    public void onMessage(String json) {
        saga.handle(json);
    }

    @DltHandler
    public void onDeadLetter(String json, @Header(KafkaHeaders.RECEIVED_TOPIC) String topic) {
        deadLetters.record(PaymentSagaService.CONSUMER, topic, json);
    }
}
