package com.quickbite.ai.recommend;

import com.quickbite.ai.config.AiProperties;
import com.quickbite.ai.limits.ChatRateLimiter;
import com.quickbite.ai.llm.LlmException;
import com.quickbite.ai.recommend.dto.RecommendationResponse;
import com.quickbite.ai.recommend.dto.RecommendedItem;
import com.quickbite.ai.structured.InvalidOutputException;
import com.quickbite.ai.structured.StructuredLlm;
import com.quickbite.ai.structured.StructuredResult;
import com.quickbite.common.web.ApiException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/**
 * Recommendations in two steps. Step 1 is plain code ({@link CandidateScorer}): from the customer's order history it picks a
 * pool of candidate dishes that exist and are available. Step 2 asks the model only to RE-ORDER that pool and explain why; it
 * refers to dishes by number, so it cannot recommend a dish that is not in the pool. When the model is down or answers with
 * anything {@link RerankParser} rejects, the deterministic order is returned (source RULES). A customer without history gets
 * the popular dishes and no model call at all.
 */
@Service
public class RecommendationService {

    private static final Logger log = LoggerFactory.getLogger(RecommendationService.class);

    private final RecommendationStore store;
    private final StructuredLlm structured;
    private final ChatRateLimiter limiter;
    private final AiProperties properties;

    public RecommendationService(RecommendationStore store, StructuredLlm structured, ChatRateLimiter limiter, AiProperties properties) {
        this.store = store;
        this.structured = structured;
        this.limiter = limiter;
        this.properties = properties;
    }

    public RecommendationResponse recommend(UUID userId, Integer requestedLimit) {
        AiProperties.Recommend settings = properties.getRecommend();
        int limit = requestedLimit == null ? settings.getDefaultLimit() : requestedLimit;
        if (limit < 1 || limit > settings.getMaxLimit()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "limit must be between 1 and " + settings.getMaxLimit());
        }
        if (!limiter.tryAcquire("recommend", userId)) {
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "Too many requests. Please wait a minute and try again.");
        }

        List<HistoryItem> history = store.history(userId, settings.getHistorySize());
        List<Candidate> ranked = CandidateScorer.rank(history, store.availableItems(settings.getCatalogSize()));
        if (ranked.isEmpty()) {
            return new RecommendationResponse("RULES", List.of());
        }
        if (history.isEmpty()) {
            return new RecommendationResponse("POPULAR", toItems(ranked.subList(0, Math.min(limit, ranked.size())), null));
        }
        List<Candidate> pool = ranked.subList(0, Math.min(settings.getPoolSize(), ranked.size()));
        int effectiveLimit = Math.min(limit, pool.size());
        if (pool.size() < 2) {
            return new RecommendationResponse("RULES", toItems(pool, null));   // nothing to reorder
        }

        try {
            StructuredResult<List<RerankParser.Pick>> result = structured.call("recommend", userId,
                    properties.getStructured().getRerankPromptName(),
                    RerankPrompt.values(history, pool, effectiveLimit, settings.getPromptHistorySize()),
                    answer -> RerankParser.parse(answer, pool.size(), effectiveLimit));
            List<Candidate> chosen = new ArrayList<>();
            List<String> reasons = new ArrayList<>();
            for (RerankParser.Pick pick : result.value()) {
                chosen.add(pool.get(pick.id() - 1));
                reasons.add(pick.reason());
            }
            return new RecommendationResponse("LLM", toItems(chosen, reasons));
        } catch (InvalidOutputException | LlmException e) {
            log.warn("Rerank failed for user {} ({}): returning the deterministic order", userId, e.getMessage());
            return new RecommendationResponse("RULES", toItems(pool.subList(0, effectiveLimit), null));
        }
    }

    /** @param reasons the model's reasons in the same order, or null to use the deterministic reasons */
    private static List<RecommendedItem> toItems(List<Candidate> candidates, List<String> reasons) {
        List<RecommendedItem> items = new ArrayList<>();
        for (int i = 0; i < candidates.size(); i++) {
            CatalogItem c = candidates.get(i).item();
            items.add(new RecommendedItem(c.itemId(), c.name(), c.restaurantId(), c.restaurantName(), c.cuisine(), c.category(),
                    c.price(), reasons == null ? candidates.get(i).reason() : reasons.get(i)));
        }
        return items;
    }
}
