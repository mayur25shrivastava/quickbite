package com.quickbite.common.events;

import java.util.List;
import java.util.UUID;

/**
 * Payload of {@code ai.review.analyzed.v1}: what the AI service understood from one review. {@code source} is "LLM" or
 * "RULES" (the rule-based fallback used when the model failed or answered with invalid JSON). Partition key: restaurantId,
 * so the analyses of one restaurant arrive in order.
 */
public record ReviewAnalyzed(UUID reviewId, UUID restaurantId, int rating, String sentiment, List<Aspect> aspects,
                             String summary, String source) {

    /** One thing the review talks about ("delivery") and how it feels about it (POSITIVE, NEUTRAL, NEGATIVE). */
    public record Aspect(String name, String sentiment) {
    }
}
