package com.quickbite.common.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.propagation.Propagator;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.kafka.core.KafkaTemplate;

/** The trace-restoring path itself needs a real tracer and is covered by TracePropagationIT in order-service. */
class KafkaOutboxSenderTest {

    @SuppressWarnings("unchecked")
    private final KafkaTemplate<String, String> kafka = mock(KafkaTemplate.class);
    private final OutboxProperties properties = new OutboxProperties(true, 50, Duration.ofSeconds(1));

    @SuppressWarnings("unchecked")
    private ProducerRecord<String, String> sendAndCapture(KafkaOutboxSender sender, OutboxMessage message) throws Exception {
        when(kafka.send(any(ProducerRecord.class))).thenReturn(CompletableFuture.completedFuture(null));
        sender.send(message);
        ArgumentCaptor<ProducerRecord<String, String>> captor = ArgumentCaptor.forClass(ProducerRecord.class);
        verify(kafka).send(captor.capture());
        return captor.getValue();
    }

    private static OutboxMessage message(String traceparent) {
        return new OutboxMessage(1, UUID.randomUUID(), "topic.v1", "order-1", "X", "corr-1", "{}", traceparent);
    }

    @Test
    void sendsKeyAndHeadersWithoutTracing() throws Exception {
        OutboxMessage message = message(null);
        ProducerRecord<String, String> record = sendAndCapture(new KafkaOutboxSender(kafka, properties), message);

        assertThat(record.topic()).isEqualTo("topic.v1");
        assertThat(record.key()).isEqualTo("order-1");
        assertThat(new String(record.headers().lastHeader("eventId").value(), StandardCharsets.UTF_8))
                .isEqualTo(message.eventId().toString());
        assertThat(new String(record.headers().lastHeader("correlationId").value(), StandardCharsets.UTF_8))
                .isEqualTo("corr-1");
    }

    @Test
    void aRowWithoutAValidTraceparentIsSentPlainlyAndNeverTouchesThePropagator() throws Exception {
        Tracer tracer = mock(Tracer.class);
        Propagator propagator = mock(Propagator.class);
        KafkaOutboxSender sender = new KafkaOutboxSender(kafka, properties, tracer, propagator);

        sendAndCapture(sender, message("not-a-traceparent"));

        verifyNoInteractions(propagator);
    }
}
