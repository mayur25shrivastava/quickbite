package com.quickbite.ai.recommend;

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

/** Kafka entry point: menu changed. {@code ai.recommend.listener.enabled=false} switches it off (tests). */
@Component
public class MenuCatalogListener {

    private final MenuCatalogService service;
    private final DeadLetterRecorder deadLetters;

    public MenuCatalogListener(MenuCatalogService service, DeadLetterRecorder deadLetters) {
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
    @KafkaListener(id = "menu-catalog-listener", groupId = MenuCatalogService.CONSUMER, topics = Topics.MENU_CHANGED,
            autoStartup = "${ai.recommend.listener.enabled:true}")
    public void onMessage(String json) {
        service.onMenuChanged(json);
    }

    @DltHandler
    public void onDeadLetter(String json, @Header(KafkaHeaders.RECEIVED_TOPIC) String topic) {
        deadLetters.record(MenuCatalogService.CONSUMER, topic, json);
    }
}
