package com.quickbite.search.api.dto;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

public record SearchResponse(String query, String mode, int count, List<Hit> hits) {

    /**
     * @param score        fused score (higher is better; only meaningful for comparing hits of the SAME response)
     * @param matchedBy    "text", "semantic" or both
     * @param textRank     position in the full-text results (null when text search did not find it)
     * @param semanticRank position in the vector results (null when it was not similar enough)
     * @param similarity   cosine similarity to the query (null when the vector search did not find it)
     */
    public record Hit(
            UUID itemId,
            UUID restaurantId,
            String restaurantName,
            String cuisine,
            String name,
            String description,
            String category,
            BigDecimal price,
            boolean available,
            double score,
            List<String> matchedBy,
            Integer textRank,
            Integer semanticRank,
            Double similarity) {
    }
}
