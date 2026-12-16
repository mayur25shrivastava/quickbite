package com.quickbite.common.messaging;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

import com.quickbite.common.events.EventEnvelope;
import com.quickbite.common.events.EventTypes;
import com.quickbite.common.events.StockReleased;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

class OutboxWriterTest {

    @Test
    void refusesToWriteOutsideATransaction() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        OutboxWriter writer = new OutboxWriter(jdbc);
        UUID orderId = UUID.randomUUID();
        EventEnvelope<StockReleased> event = EventEnvelope.of(
                EventTypes.STOCK_RELEASED, orderId.toString(), "catalog-service", null, null,
                new StockReleased(orderId, "test"));

        assertThatThrownBy(() -> writer.append("topic", event)).isInstanceOf(IllegalStateException.class);
        verifyNoInteractions(jdbc);
    }
}
