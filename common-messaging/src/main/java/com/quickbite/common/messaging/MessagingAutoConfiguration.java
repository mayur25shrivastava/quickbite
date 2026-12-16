package com.quickbite.common.messaging;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.propagation.Propagator;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration;
import org.springframework.boot.autoconfigure.jdbc.JdbcTemplateAutoConfiguration;
import org.springframework.boot.autoconfigure.kafka.KafkaAutoConfiguration;
import org.springframework.boot.autoconfigure.transaction.TransactionAutoConfiguration;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Registers the outbox and the consumer helpers in every service that has this module on its classpath.
 * A service needs two tables (see the Flyway migrations of catalog-service and payment-service):
 * {@code outbox_events} and {@code processed_events}.
 */
@AutoConfiguration(after = {
        DataSourceAutoConfiguration.class,
        JdbcTemplateAutoConfiguration.class,
        TransactionAutoConfiguration.class,
        KafkaAutoConfiguration.class})
@ConditionalOnClass({JdbcTemplate.class, KafkaTemplate.class})
@EnableScheduling
@EnableConfigurationProperties(OutboxProperties.class)
public class MessagingAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public OutboxWriter outboxWriter(JdbcTemplate jdbc, ObjectProvider<Tracer> tracer) {
        return new OutboxWriter(jdbc, tracer.getIfAvailable());
    }

    @Bean
    @ConditionalOnMissingBean
    public ProcessedEvents processedEvents(JdbcTemplate jdbc) {
        return new ProcessedEvents(jdbc);
    }

    @Bean
    @ConditionalOnMissingBean(OutboxSender.class)
    public OutboxSender outboxSender(
            KafkaTemplate<String, String> kafka,
            OutboxProperties properties,
            ObjectProvider<Tracer> tracer,
            ObjectProvider<Propagator> propagator) {
        return new KafkaOutboxSender(kafka, properties, tracer.getIfAvailable(), propagator.getIfAvailable());
    }

    @Bean
    @ConditionalOnMissingBean
    public OutboxPublisher outboxPublisher(
            JdbcTemplate jdbc,
            TransactionTemplate tx,
            OutboxSender sender,
            OutboxProperties properties,
            MeterRegistry meters) {
        return new OutboxPublisher(jdbc, tx, sender, properties, meters);
    }

    @Bean
    @ConditionalOnMissingBean
    public DeadLetterRecorder deadLetterRecorder(MeterRegistry meters) {
        return new DeadLetterRecorder(meters);
    }
}
