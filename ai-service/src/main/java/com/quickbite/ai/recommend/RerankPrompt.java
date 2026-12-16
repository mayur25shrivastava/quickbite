package com.quickbite.ai.recommend;

import com.quickbite.ai.prompt.PromptSanitizer;
import java.util.List;
import java.util.Map;

/**
 * The data part of the rerank prompt. Dish names come from restaurant owners, so they are untrusted: tag syntax is removed,
 * everything is one line, and '|' (the field separator) cannot appear inside a field. The model refers to dishes by NUMBER only,
 * so it cannot invent a dish or an id.
 */
public final class RerankPrompt {

    private static final int FIELD_MAX = 80;

    private RerankPrompt() {
    }

    /** Placeholders of the prompt template: {{limit}}, {{history}}, {{candidates}}. */
    public static Map<String, String> values(List<HistoryItem> history, List<Candidate> pool, int limit, int historyLines) {
        StringBuilder h = new StringBuilder();
        for (HistoryItem item : history.stream().limit(historyLines).toList()) {
            h.append("- ").append(field(item.name())).append(" | ").append(field(item.cuisine())).append(" | ")
                    .append(field(item.category())).append('\n');
        }
        StringBuilder c = new StringBuilder();
        for (int i = 0; i < pool.size(); i++) {
            CatalogItem item = pool.get(i).item();
            c.append('[').append(i + 1).append("] ").append(field(item.name())).append(" | ").append(field(item.cuisine()))
                    .append(" | ").append(field(item.category())).append(" | ")
                    .append(item.price() == null ? "" : item.price().toPlainString()).append('\n');
        }
        return Map.of("limit", String.valueOf(limit), "history", h.toString().stripTrailing(), "candidates", c.toString().stripTrailing());
    }

    private static String field(String text) {
        String s = PromptSanitizer.oneLine(text).replace('|', '/');
        return s.length() <= FIELD_MAX ? s : s.substring(0, FIELD_MAX);
    }
}
