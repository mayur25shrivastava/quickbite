package com.quickbite.ai.recommend.dto;

import java.util.List;

/** {@code source}: LLM (reranked by the model), RULES (model unavailable or invalid: deterministic order), POPULAR (new customer: no model call). */
public record RecommendationResponse(String source, List<RecommendedItem> items) {
}
