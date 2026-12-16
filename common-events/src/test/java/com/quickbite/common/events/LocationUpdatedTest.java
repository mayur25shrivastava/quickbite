package com.quickbite.common.events;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class LocationUpdatedTest {

    @Test
    void survivesARoundTripThroughTheEnvelope() {
        UUID orderId = UUID.randomUUID();
        LocationUpdated payload = new LocationUpdated(orderId, UUID.randomUUID(), "TO_CUSTOMER", 22.7196, 75.8577,
                0.4, Instant.parse("2026-01-01T10:00:00Z"));
        EventEnvelope<LocationUpdated> original = EventEnvelope.of(
                EventTypes.LOCATION_UPDATED, orderId.toString(), "delivery-service", null, null, payload);

        EventEnvelope<LocationUpdated> parsed = EventJson.fromJson(EventJson.toJson(original), LocationUpdated.class);

        assertThat(parsed).isEqualTo(original);
        assertThat(parsed.payload().progress()).isEqualTo(0.4);
        assertThat(EventTypes.LOCATION_UPDATED).isEqualTo("LocationUpdated");
    }
}
