package com.quickbite.ai.recommend;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * The deterministic half of the recommendations: which dishes are worth showing at all, and in which order when no model is
 * available. A dish the customer already ordered is not a "new" suggestion. The score is
 * {@code 3 * cuisine share + 1 * category share + 0.5 * popularity}, where the shares are how much of the customer's order
 * history was in that cuisine / category (0..1) and popularity is the dish's order count relative to the most popular dish.
 * Ties are broken by name and id, so the same data always gives the same list.
 */
public final class CandidateScorer {

    static final double CUISINE_WEIGHT = 3.0;
    static final double CATEGORY_WEIGHT = 1.0;
    static final double POPULARITY_WEIGHT = 0.5;
    static final int MAX_REASON = 100;

    private CandidateScorer() {
    }

    public static List<Candidate> rank(List<HistoryItem> history, List<CatalogItem> items) {
        Set<UUID> ordered = new HashSet<>();
        Map<String, Double> cuisines = new HashMap<>();
        Map<String, Double> categories = new HashMap<>();
        double total = 0;
        for (HistoryItem h : history) {
            ordered.add(h.itemId());
            total += h.orderCount();
            add(cuisines, h.cuisine(), h.orderCount());
            add(categories, h.category(), h.orderCount());
        }
        long maxPopularity = Math.max(1, items.stream().mapToLong(CatalogItem::popularity).max().orElse(1));

        List<Candidate> out = new ArrayList<>();
        for (CatalogItem item : items) {
            if (ordered.contains(item.itemId())) {
                continue;
            }
            double cuisineShare = total == 0 ? 0 : cuisines.getOrDefault(key(item.cuisine()), 0.0) / total;
            double categoryShare = total == 0 ? 0 : categories.getOrDefault(key(item.category()), 0.0) / total;
            double popularity = (double) item.popularity() / maxPopularity;
            double score = CUISINE_WEIGHT * cuisineShare + CATEGORY_WEIGHT * categoryShare + POPULARITY_WEIGHT * popularity;
            out.add(new Candidate(item, score, reason(item, cuisineShare, categoryShare)));
        }
        out.sort(Comparator.comparingDouble(Candidate::score).reversed()
                .thenComparing(c -> c.item().name(), Comparator.nullsLast(String.CASE_INSENSITIVE_ORDER))
                .thenComparing(c -> String.valueOf(c.item().itemId())));
        return out;
    }

    private static String reason(CatalogItem item, double cuisineShare, double categoryShare) {
        String text;
        if (cuisineShare > 0) {
            text = "Similar to your " + item.cuisine() + " orders";
        } else if (categoryShare > 0) {
            text = "Like the " + item.category() + " dishes you order";
        } else if (item.popularity() > 0) {
            text = "Popular with other customers";
        } else {
            text = "Available now";
        }
        return text.length() <= MAX_REASON ? text : text.substring(0, MAX_REASON);
    }

    private static void add(Map<String, Double> weights, String name, int count) {
        String k = key(name);
        if (!k.isEmpty()) {
            weights.merge(k, (double) count, Double::sum);
        }
    }

    private static String key(String name) {
        return name == null ? "" : name.strip().toLowerCase(Locale.ROOT);
    }
}
