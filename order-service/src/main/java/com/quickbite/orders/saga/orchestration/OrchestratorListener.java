package com.quickbite.orders.saga.orchestration;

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
 * Kafka entry point of the orchestrator ({@code app.saga.mode=orchestration}): the start of a saga (our own
 * OrderCreated) and every reply of the other services. Retry and dead-letter behaviour as in the other listeners.
 */
@Component
@ConditionalOnProperty(name = "app.saga.mode", havingValue = "orchestration")
public class OrchestratorListener {

    private final SagaOrchestrator orchestrator;
    private final DeadLetterRecorder deadLetters;

    public OrchestratorListener(SagaOrchestrator orchestrator, DeadLetterRecorder deadLetters) {
        this.orchestrator = orchestrator;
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
            id = "order-orchestrator-listener",
            groupId = SagaOrchestrator.CONSUMER,
            topics = {Topics.ORDER_CREATED, Topics.STOCK_RESERVED, Topics.STOCK_REJECTED, Topics.STOCK_RELEASED,
                    Topics.PAYMENT_COMPLETED, Topics.PAYMENT_FAILED, Topics.PAYMENT_REFUNDED})
    public void onMessage(String json) {
        orchestrator.handle(json);
    }

    @DltHandler
    public void onDeadLetter(String json, @Header(KafkaHeaders.RECEIVED_TOPIC) String topic) {
        deadLetters.record(SagaOrchestrator.CONSUMER, topic, json);
    }
}
