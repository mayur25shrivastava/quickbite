package com.quickbite.common.messaging;


import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.propagation.Propagator;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.springframework.kafka.core.KafkaTemplate;

/**
 * Sends an outbox message to Kafka and WAITS for the broker's acknowledgement (acks=all). Waiting is what makes it safe
 * to mark the row as published afterwards. The key is the aggregate id, so all events of one order land in one
 * partition and keep their order. Event metadata is also copied into headers so consumers can route without parsing.
 *
 * <p>Tracing: the outbox poller runs in its own thread, so no trace is active when it publishes. The W3C trace context
 * stored in the row is restored as the parent of an "outbox publish" span, and the send happens inside that span. The
 * Kafka producer observation (spring.kafka.template.observation-enabled) then adds its own child span and writes the
 * {@code traceparent} header, so the consumer's span joins the SAME trace that started the request.
 */
public class KafkaOutboxSender implements OutboxSender {

    private final KafkaTemplate<String, String> kafka;
    private final OutboxProperties properties;
    private final Tracer tracer;         // both null when tracing is not configured
    private final Propagator propagator;

    public KafkaOutboxSender(KafkaTemplate<String, String> kafka, OutboxProperties properties) {
        this(kafka, properties, null, null);
    }

    public KafkaOutboxSender(
            KafkaTemplate<String, String> kafka, OutboxProperties properties, Tracer tracer, Propagator propagator) {
        this.kafka = kafka;
        this.properties = properties;
        this.tracer = tracer;
        this.propagator = propagator;
    }

    @Override
    public void send(OutboxMessage message) throws OutboxSendException {
        if (tracer == null || propagator == null || !Traceparent.isValid(message.traceparent())) {
            sendAndWait(message);
            return;
        }
        Propagator.Getter<Map<String, String>> getter = (carrier, key) -> carrier.get(key);
        Span span = propagator.extract(Map.of("traceparent", message.traceparent()), getter)
                .name("outbox publish")
                .tag("messaging.destination.name", message.topic())
                .tag("event.type", message.eventType())
                .start();
        try (Tracer.SpanInScope ignored = tracer.withSpan(span)) {
            sendAndWait(message);
        } catch (OutboxSendException | RuntimeException e) {
            span.error(e);
            throw e;
        } finally {
            span.end();
        }
    }

    private void sendAndWait(OutboxMessage message) throws OutboxSendException {
        ProducerRecord<String, String> record =
                new ProducerRecord<>(message.topic(), message.partitionKey(), message.payload());
        record.headers().add("eventId", message.eventId().toString().getBytes(StandardCharsets.UTF_8));
        record.headers().add("eventType", message.eventType().getBytes(StandardCharsets.UTF_8));
        if (message.correlationId() != null) {
            record.headers().add("correlationId", message.correlationId().getBytes(StandardCharsets.UTF_8));
        }
        try {
            kafka.send(record).get(properties.sendTimeout().toMillis(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new OutboxSendException("Interrupted while sending event " + message.eventId(), e);
        } catch (ExecutionException | TimeoutException | RuntimeException e) {
            // RuntimeException: the producer can also fail synchronously (e.g. cannot fetch metadata while Kafka is down).
            throw new OutboxSendException("Kafka did not accept event " + message.eventId(), e);
        }
    }
}
