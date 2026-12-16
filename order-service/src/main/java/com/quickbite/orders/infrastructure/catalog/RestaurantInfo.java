package com.quickbite.orders.infrastructure.catalog;

import java.util.UUID;

/** The part of a catalog restaurant that ordering needs. */
public record RestaurantInfo(UUID id, String name, boolean open) {
}
