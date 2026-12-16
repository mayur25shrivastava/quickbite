package com.quickbite.ai.review.dto;

import com.quickbite.ai.review.ReviewStore;
import com.quickbite.ai.review.SummaryText;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

public record ReviewSummaryResponse(UUID restaurantId, int reviewCount, BigDecimal avgRating, int positive, int neutral,
                                    int negative, Map<String, SummaryText.AspectCounts> aspects, String summary,
                                    Instant updatedAt) {

    public static ReviewSummaryResponse from(ReviewStore.SummaryRow row) {
        return new ReviewSummaryResponse(row.restaurantId(), row.reviewCount(), row.avgRating(), row.positive(), row.neutral(),
                row.negative(), row.aspects(), row.summary(), row.updatedAt());
    }

    /** A restaurant nobody has reviewed yet. */
    public static ReviewSummaryResponse empty(UUID restaurantId) {
        return new ReviewSummaryResponse(restaurantId, 0, BigDecimal.ZERO.setScale(2), 0, 0, 0, Map.of(), "No reviews yet.", null);
    }
}
