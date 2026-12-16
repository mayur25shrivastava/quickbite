package com.quickbite.common.events;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JavaType;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

/**
 * The one place that turns envelopes into JSON and back, so every service writes and reads the same format.
 *
 * <p>Timestamps are ISO-8601 strings, money is a JSON number, and unknown fields are ignored when reading: a consumer
 * must not break because a producer added a field (forward compatibility).
 */
public final class EventJson {

    private static final ObjectMapper MAPPER = new ObjectMapper()
            .registerModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
            .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .disable(DeserializationFeature.ADJUST_DATES_TO_CONTEXT_TIME_ZONE);

    private EventJson() {
    }

    public static String toJson(EventEnvelope<?> envelope) {
        try {
            return MAPPER.writeValueAsString(envelope);
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("Cannot serialise event " + envelope.eventId(), e);
        }
    }

    /** Serialises just a payload (used for storing it next to the envelope metadata). */
    public static String payloadToJson(Object payload) {
        try {
            return MAPPER.writeValueAsString(payload);
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("Cannot serialise payload " + payload.getClass().getSimpleName(), e);
        }
    }

    public static <T> EventEnvelope<T> fromJson(String json, Class<T> payloadType) {
        try {
            JavaType type = MAPPER.getTypeFactory().constructParametricType(EventEnvelope.class, payloadType);
            return MAPPER.readValue(json, type);
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("Cannot parse event: " + e.getOriginalMessage(), e);
        }
    }

    /** Reads only the {@code eventType} field, so a consumer can pick the payload class before fully parsing. */
    public static String eventTypeOf(String json) {
        try {
            JsonNode type = MAPPER.readTree(json).get("eventType");
            if (type == null || !type.isTextual()) {
                throw new IllegalArgumentException("Event has no eventType");
            }
            return type.asText();
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("Cannot parse event: " + e.getOriginalMessage(), e);
        }
    }
}
