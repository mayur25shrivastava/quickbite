package com.quickbite.catalog.api.dto;

import com.quickbite.catalog.domain.MenuItem;
import java.math.BigDecimal;
import java.util.UUID;

/** Deliberately has no stock quantity: stock changes with every order, so it must not live in a cached menu. */
public record MenuItemResponse(
        UUID id,
        UUID restaurantId,
        String name,
        String description,
        BigDecimal price,
        String category,
        boolean available) {

    public static MenuItemResponse from(MenuItem item) {
        return new MenuItemResponse(
                item.getId(), item.getRestaurantId(), item.getName(), item.getDescription(),
                item.getPrice(), item.getCategory(), item.isAvailable());
    }
}
