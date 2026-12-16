package com.quickbite.common.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.quickbite.common.events.EventEnvelope;
import com.quickbite.common.events.EventJson;
import com.quickbite.common.events.EventTypes;
import com.quickbite.common.events.StockReleased;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class EventParsingTest {

    @Test
    void validJsonIsParsed() {
        UUID orderId = UUID.randomUUID();
        String json = EventJson.toJson(EventEnvelope.of(
                EventTypes.STOCK_RELEASED, orderId.toString(), "catalog-service", null, null,
                new StockReleased(orderId, "test")));

        assertThat(EventParsing.parse(json, StockReleased.class).payload().orderId()).isEqualTo(orderId);
        assertThat(EventParsing.eventType(json)).isEqualTo(EventTypes.STOCK_RELEASED);
    }

    @Test
    void garbageIsAPoisonMessage() {
        assertThatThrownBy(() -> EventParsing.parse("not json at all", StockReleased.class))
                .isInstanceOf(PoisonMessageException.class);
        assertThatThrownBy(() -> EventParsing.eventType("{"))
                .isInstanceOf(PoisonMessageException.class);
    }
}
