package com.quickbite.search.query;

import java.math.BigDecimal;
import java.util.UUID;

/** One dish as stored in the index, plus the score of the search that found it (ts rank or cosine similarity). */
public record DishRow(
        UUID itemId,
        UUID restaurantId,
        String restaurantName,
        String cuisine,
        String name,
        String description,
        String category,
        BigDecimal price,
        boolean available,
        double score) {
}
