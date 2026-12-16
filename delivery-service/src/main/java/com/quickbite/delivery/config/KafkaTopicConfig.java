package com.quickbite.delivery.config;

import com.quickbite.common.events.Topics;
import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;

/** Topics the delivery service publishes to (3 partitions, 1 replica for the single local broker). */
@Configuration
public class KafkaTopicConfig {

    private static final int PARTITIONS = 3;
    private static final int REPLICAS = 1;

    @Bean
    public NewTopic courierAssignedTopic() {
        return TopicBuilder.name(Topics.COURIER_ASSIGNED).partitions(PARTITIONS).replicas(REPLICAS).build();
    }

    @Bean
    public NewTopic locationUpdatedTopic() {
        return TopicBuilder.name(Topics.LOCATION_UPDATED).partitions(PARTITIONS).replicas(REPLICAS).build();
    }

    @Bean
    public NewTopic orderPickedUpTopic() {
        return TopicBuilder.name(Topics.ORDER_PICKED_UP).partitions(PARTITIONS).replicas(REPLICAS).build();
    }

    @Bean
    public NewTopic orderDeliveredTopic() {
        return TopicBuilder.name(Topics.ORDER_DELIVERED).partitions(PARTITIONS).replicas(REPLICAS).build();
    }
}
