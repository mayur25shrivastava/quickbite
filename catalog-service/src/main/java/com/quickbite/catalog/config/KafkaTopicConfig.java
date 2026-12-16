package com.quickbite.catalog.config;

import com.quickbite.common.events.Topics;
import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;

/** Topics the catalog publishes to (3 partitions, 1 replica for the single local broker). */
@Configuration
public class KafkaTopicConfig {

    private static final int PARTITIONS = 3;
    private static final int REPLICAS = 1;

    @Bean
    public NewTopic stockReservedTopic() {
        return TopicBuilder.name(Topics.STOCK_RESERVED).partitions(PARTITIONS).replicas(REPLICAS).build();
    }

    @Bean
    public NewTopic stockRejectedTopic() {
        return TopicBuilder.name(Topics.STOCK_REJECTED).partitions(PARTITIONS).replicas(REPLICAS).build();
    }

    @Bean
    public NewTopic stockReleasedTopic() {
        return TopicBuilder.name(Topics.STOCK_RELEASED).partitions(PARTITIONS).replicas(REPLICAS).build();
    }

    @Bean
    public NewTopic menuChangedTopic() {
        return TopicBuilder.name(Topics.MENU_CHANGED).partitions(PARTITIONS).replicas(REPLICAS).build();
    }
}
