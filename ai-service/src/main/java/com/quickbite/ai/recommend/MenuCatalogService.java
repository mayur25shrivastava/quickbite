package com.quickbite.ai.recommend;

import com.quickbite.common.events.EventEnvelope;
import com.quickbite.common.events.MenuChanged;
import com.quickbite.common.messaging.EventParsing;
import com.quickbite.common.messaging.PoisonMessageException;
import org.springframework.stereotype.Service;

/**
 * Keeps the dish catalog of the recommendations in step with {@code catalog.menu.changed.v1}. No processed_events row is needed:
 * the upsert only applies an event that is not older than the stored state, so a redelivery or a reordered event is harmless.
 */
@Service
public class MenuCatalogService {

    public static final String CONSUMER = "ai-menu-catalog";

    private final RecommendationStore store;

    public MenuCatalogService(RecommendationStore store) {
        this.store = store;
    }

    public void onMenuChanged(String json) {
        EventEnvelope<MenuChanged> event = EventParsing.parse(json, MenuChanged.class);
        MenuChanged menu = event.payload();
        if (menu == null || menu.itemId() == null || menu.restaurantId() == null || menu.itemName() == null
                || menu.restaurantName() == null || menu.price() == null) {
            throw new PoisonMessageException("MenuChanged with missing fields", null);
        }
        store.upsertMenu(menu, event.occurredAt());
    }
}
