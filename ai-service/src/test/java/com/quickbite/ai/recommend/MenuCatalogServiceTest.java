package com.quickbite.ai.recommend;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import com.quickbite.common.events.EventEnvelope;
import com.quickbite.common.events.EventJson;
import com.quickbite.common.events.EventTypes;
import com.quickbite.common.events.MenuChanged;
import com.quickbite.common.messaging.PoisonMessageException;
import java.math.BigDecimal;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class MenuCatalogServiceTest {

    private final RecommendationStore store = mock(RecommendationStore.class);
    private final MenuCatalogService service = new MenuCatalogService(store);

    private static EventEnvelope<MenuChanged> event(UUID itemId, UUID restaurantId, String name, BigDecimal price) {
        return EventEnvelope.of(EventTypes.MENU_CHANGED, "k", "catalog-service", null, null,
                new MenuChanged(restaurantId, "Napoli", "Italian", itemId, name, "desc", price, "main", true));
    }

    @Test
    void theStateOfTheEventIsStoredWithItsTimestamp() {
        var e = event(UUID.randomUUID(), UUID.randomUUID(), "Margherita", new BigDecimal("8.00"));

        service.onMenuChanged(EventJson.toJson(e));

        verify(store).upsertMenu(e.payload(), e.occurredAt());
    }

    @Test
    void brokenEventsArePoison() {
        for (var bad : new EventEnvelope<?>[] {
                event(null, UUID.randomUUID(), "x", BigDecimal.ONE), event(UUID.randomUUID(), null, "x", BigDecimal.ONE),
                event(UUID.randomUUID(), UUID.randomUUID(), null, BigDecimal.ONE), event(UUID.randomUUID(), UUID.randomUUID(), "x", null)}) {
            assertThatThrownBy(() -> service.onMenuChanged(EventJson.toJson(bad))).isInstanceOf(PoisonMessageException.class);
        }
        assertThatThrownBy(() -> service.onMenuChanged("not json")).isInstanceOf(PoisonMessageException.class);
    }
}
