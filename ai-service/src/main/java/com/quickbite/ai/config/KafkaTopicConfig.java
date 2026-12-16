package com.quickbite.ai.config;

import com.quickbite.common.events.Topics;
import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;

/** Topics the AI service publishes to (3 partitions, 1 replica for the single local broker). */
@Configuration
public class KafkaTopicConfig {

    private static final int PARTITIONS = 3;
    private static final int REPLICAS = 1;

    @Bean
    public NewTopic reviewSubmittedTopic() {
        return TopicBuilder.name(Topics.REVIEW_SUBMITTED).partitions(PARTITIONS).replicas(REPLICAS).build();
    }

    @Bean
    public NewTopic reviewAnalyzedTopic() {
        return TopicBuilder.name(Topics.REVIEW_ANALYZED).partitions(PARTITIONS).replicas(REPLICAS).build();
    }

    @Bean
    public NewTopic ticketCreatedTopic() {
        return TopicBuilder.name(Topics.TICKET_CREATED).partitions(PARTITIONS).replicas(REPLICAS).build();
    }

    @Bean
    public NewTopic ticketTriagedTopic() {
        return TopicBuilder.name(Topics.TICKET_TRIAGED).partitions(PARTITIONS).replicas(REPLICAS).build();
    }
}
