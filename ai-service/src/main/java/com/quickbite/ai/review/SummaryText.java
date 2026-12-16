package com.quickbite.ai.review;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * The rolling summary of a restaurant, written from COUNTS. No model is involved: SQL aggregates plus a fixed sentence
 * pattern are cheaper, deterministic, never hallucinate and are the same on every recompute.
 */
public final class SummaryText {

    private static final int TOP = 3;

    private SummaryText() {
    }

    /** Counts of one aspect over all reviews of a restaurant. */
    public record AspectCounts(int positive, int neutral, int negative) {
    }

    public record Stats(int reviewCount, double avgRating, int positive, int neutral, int negative,
                        Map<String, AspectCounts> aspects) {
    }

    public static String build(Stats s) {
        if (s.reviewCount() == 0) {
            return "No reviews yet.";
        }
        StringBuilder sb = new StringBuilder();
        sb.append(String.format(Locale.ROOT, "%.1f/5 from %d review%s. ", s.avgRating(), s.reviewCount(),
                s.reviewCount() == 1 ? "" : "s"));
        sb.append(String.format(Locale.ROOT, "%d%% positive, %d%% neutral, %d%% negative.",
                percent(s.positive(), s.reviewCount()), percent(s.neutral(), s.reviewCount()),
                percent(s.negative(), s.reviewCount())));
        String liked = top(s.aspects(), true);
        if (!liked.isEmpty()) {
            sb.append(" Customers like: ").append(liked).append('.');
        }
        String disliked = top(s.aspects(), false);
        if (!disliked.isEmpty()) {
            sb.append(" Common complaints: ").append(disliked).append('.');
        }
        return sb.toString();
    }

    private static int percent(int part, int whole) {
        return (int) Math.round(100.0 * part / whole);
    }

    /** The TOP aspects by number of positive (or negative) mentions, "food (7), delivery (3)"; ties by name. */
    private static String top(Map<String, AspectCounts> aspects, boolean positive) {
        List<Map.Entry<String, AspectCounts>> entries = new ArrayList<>(new TreeMap<>(aspects).entrySet());
        entries.removeIf(e -> count(e.getValue(), positive) == 0);
        entries.sort(Comparator.<Map.Entry<String, AspectCounts>>comparingInt(e -> count(e.getValue(), positive)).reversed());
        List<String> parts = new ArrayList<>();
        for (Map.Entry<String, AspectCounts> e : entries.subList(0, Math.min(TOP, entries.size()))) {
            parts.add(e.getKey() + " (" + count(e.getValue(), positive) + ")");
        }
        return String.join(", ", parts);
    }

    private static int count(AspectCounts c, boolean positive) {
        return positive ? c.positive() : c.negative();
    }
}
