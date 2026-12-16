package com.quickbite.common.messaging;

import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Called by the {@code @DltHandler} of each listener when a message arrives on a dead-letter topic: logs it loudly
 * and counts it ({@code dlq.messages}, tagged by consumer) so an alert can fire. The message itself stays on the
 * dead-letter topic; {@code scripts/dlq-inspect.sh} reads it from there.
 */
public class DeadLetterRecorder {

    private static final Logger log = LoggerFactory.getLogger(DeadLetterRecorder.class);
    private static final int MAX_LOGGED = 1000;

    private final MeterRegistry meters;

    public DeadLetterRecorder(MeterRegistry meters) {
        this.meters = meters;
    }

    public void record(String consumer, String dlqTopic, String payload) {
        meters.counter("dlq.messages", "consumer", consumer).increment();
        String shown = payload == null ? "null" : payload.length() <= MAX_LOGGED ? payload : payload.substring(0, MAX_LOGGED);
        log.error("DEAD LETTER consumer={} topic={} payload={}", consumer, dlqTopic, shown);
    }
}
