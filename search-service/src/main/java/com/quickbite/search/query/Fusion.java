package com.quickbite.search.query;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Reciprocal Rank Fusion: merges two ranked lists whose scores cannot be compared (a text rank is not a cosine similarity)
 * by using only the POSITIONS. A dish at rank r in a list earns 1 / (k + r); the two earnings are added. A dish found by both
 * searches therefore beats a dish found by one, and a very high rank in one list can still beat a middling rank in both.
 * k (default 60) flattens the curve so that rank 1 does not dominate rank 5.
 */
public final class Fusion {

    private Fusion() {
    }

    /** One fused result: where each search ranked it (1 = best, null = not found by that search). */
    public record Fused(DishRow row, double score, Integer textRank, Integer semanticRank, Double similarity) {
    }

    public static List<Fused> fuse(List<DishRow> text, List<DishRow> semantic, int k, int limit) {
        Map<UUID, Acc> byItem = new LinkedHashMap<>();
        for (int i = 0; i < text.size(); i++) {
            DishRow row = text.get(i);
            Acc acc = byItem.computeIfAbsent(row.itemId(), id -> new Acc(row));
            acc.textRank = i + 1;
        }
        for (int i = 0; i < semantic.size(); i++) {
            DishRow row = semantic.get(i);
            Acc acc = byItem.computeIfAbsent(row.itemId(), id -> new Acc(row));
            acc.semanticRank = i + 1;
            acc.similarity = row.score();
        }
        List<Fused> fused = new ArrayList<>();
        for (Acc acc : byItem.values()) {
            double score = 0;
            if (acc.textRank != null) {
                score += 1.0 / (k + acc.textRank);
            }
            if (acc.semanticRank != null) {
                score += 1.0 / (k + acc.semanticRank);
            }
            fused.add(new Fused(acc.row, score, acc.textRank, acc.semanticRank, acc.similarity));
        }
        // equal scores: found by the text search first, then alphabetical, so the order is always the same
        fused.sort(Comparator.comparingDouble(Fused::score).reversed()
                .thenComparing(f -> f.textRank() == null ? Integer.MAX_VALUE : f.textRank())
                .thenComparing(f -> f.row().name(), String.CASE_INSENSITIVE_ORDER));
        return fused.size() <= limit ? fused : new ArrayList<>(fused.subList(0, limit));
    }

    private static final class Acc {
        DishRow row;
        Integer textRank;
        Integer semanticRank;
        Double similarity;

        Acc(DishRow row) {
            this.row = row;
        }
    }
}
