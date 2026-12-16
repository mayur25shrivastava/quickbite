package com.quickbite.ai.recommend.dto;

import java.math.BigDecimal;
import java.util.UUID;

public record RecommendedItem(UUID itemId, String name, UUID restaurantId, String restaurantName, String cuisine, String category,
                              BigDecimal price, String reason) {
}
