package com.quickbite.ai.review;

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
 * Kafka entry point: a customer submitted a review. {@code ai.review.listener.enabled=false} switches it off (tests that need
 * a specific model in one Spring context must not have another context's listener steal the events).
 */
@Component
public class ReviewSubmittedListener {

    private final ReviewAnalysisService service;
    private final DeadLetterRecorder deadLetters;

    public ReviewSubmittedListener(ReviewAnalysisService service, DeadLetterRecorder deadLetters) {
        this.service = service;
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
    @KafkaListener(id = "review-analyzer-listener", groupId = ReviewAnalysisService.CONSUMER, topics = Topics.REVIEW_SUBMITTED,
            autoStartup = "${ai.review.listener.enabled:true}")
    public void onMessage(String json) {
        service.onReviewSubmitted(json);
    }

    @DltHandler
    public void onDeadLetter(String json, @Header(KafkaHeaders.RECEIVED_TOPIC) String topic) {
        deadLetters.record(ReviewAnalysisService.CONSUMER, topic, json);
    }
}
