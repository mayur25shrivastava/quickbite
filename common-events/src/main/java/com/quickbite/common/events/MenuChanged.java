package com.quickbite.common.events;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * Payload of {@code catalog.menu.changed.v1}: a menu item was created or changed. It carries the WHOLE current state of
 * the item (and the restaurant facts a reader needs), not a delta, so a consumer can rebuild its index from the latest
 * event of an item without calling the catalog. Used by the AI service (RAG index) and the search service.
 */
public record MenuChanged(
        UUID restaurantId,
        String restaurantName,
        String cuisine,
        UUID itemId,
        String itemName,
        String description,
        BigDecimal price,
        String category,
        boolean available) {
}
