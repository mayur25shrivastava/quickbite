package com.quickbite.ai.recommend;

import java.math.BigDecimal;
import java.util.UUID;

/** A dish that can be recommended (one row of menu_catalog) with its popularity: how often customers ordered it. */
public record CatalogItem(UUID itemId, UUID restaurantId, String restaurantName, String cuisine, String name, String category,
                          BigDecimal price, long popularity) {
}
