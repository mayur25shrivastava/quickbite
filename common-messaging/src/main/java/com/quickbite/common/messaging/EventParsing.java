package com.quickbite.common.messaging;

import com.quickbite.common.events.EventEnvelope;
import com.quickbite.common.events.EventJson;

/** Parses Kafka message bodies; a body that cannot be parsed is a poison message (no point in retrying it). */
public final class EventParsing {

    private EventParsing() {
    }

    public static <T> EventEnvelope<T> parse(String json, Class<T> payloadClass) {
        try {
            return EventJson.fromJson(json, payloadClass);
        } catch (IllegalArgumentException | NullPointerException e) {
            throw new PoisonMessageException("Cannot parse event: " + e.getMessage(), e);
        }
    }

    public static String eventType(String json) {
        try {
            return EventJson.eventTypeOf(json);
        } catch (IllegalArgumentException | NullPointerException e) {
            throw new PoisonMessageException("Cannot read event type: " + e.getMessage(), e);
        }
    }
}
