package com.quickbite.orders.config;

import com.quickbite.common.events.Topics;
import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;

/**
 * Creates the topics this service publishes to when the application starts (Kafka ignores this if they exist).
 * Three partitions let consumer groups scale out; events of one order stay ordered because they share a partition key.
 * One replica because the local setup has a single broker; production would use three.
 * If Kafka is down at startup the service still starts (topics are then created by auto-creation or the next start).
 */
@Configuration
public class KafkaTopicConfig {

    private static final int PARTITIONS = 3;
    private static final int REPLICAS = 1;

    @Bean
    public NewTopic orderCreatedTopic() {
        return TopicBuilder.name(Topics.ORDER_CREATED).partitions(PARTITIONS).replicas(REPLICAS).build();
    }

    @Bean
    public NewTopic orderConfirmedTopic() {
        return TopicBuilder.name(Topics.ORDER_CONFIRMED).partitions(PARTITIONS).replicas(REPLICAS).build();
    }

    @Bean
    public NewTopic orderCancelledTopic() {
        return TopicBuilder.name(Topics.ORDER_CANCELLED).partitions(PARTITIONS).replicas(REPLICAS).build();
    }

    @Bean
    public NewTopic orderRejectedTopic() {
        return TopicBuilder.name(Topics.ORDER_REJECTED).partitions(PARTITIONS).replicas(REPLICAS).build();
    }

    /** Commands of the saga orchestrator (only used when app.saga.mode=orchestration). */
    @Bean
    public NewTopic sagaCommandTopic() {
        return TopicBuilder.name(Topics.SAGA_COMMAND).partitions(PARTITIONS).replicas(REPLICAS).build();
    }
}
