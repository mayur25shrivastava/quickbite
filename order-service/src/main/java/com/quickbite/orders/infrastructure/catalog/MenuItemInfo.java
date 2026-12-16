package com.quickbite.orders.infrastructure.catalog;

import java.math.BigDecimal;
import java.util.UUID;

/** The part of a catalog menu item that ordering needs. */
public record MenuItemInfo(UUID id, String name, BigDecimal price, boolean available) {
}
