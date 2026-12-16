package com.quickbite.ai.rag;

import com.quickbite.common.events.MenuChanged;

/** How a menu item is written as text for the knowledge base. One short, self-contained fact per item. */
final class MenuChunkText {

    private MenuChunkText() {
    }

    static String title(MenuChanged m) {
        return m.itemName() + " at " + m.restaurantName();
    }

    /**
     * Example: "Margherita - Classic pizza with basil, vegetarian. Restaurant: Napoli Corner (Italian). Category: main.
     * Price: 249.00. Currently available." The description comes first, so a question about the dish matches its first sentence.
     */
    static String text(MenuChanged m) {
        StringBuilder sb = new StringBuilder(m.itemName());
        if (m.description() != null && !m.description().isBlank()) {
            sb.append(" — ").append(stripTrailingDot(m.description().trim()));
        }
        sb.append(". Restaurant: ").append(m.restaurantName());
        if (m.cuisine() != null && !m.cuisine().isBlank()) {
            sb.append(" (").append(m.cuisine().trim()).append(')');
        }
        sb.append('.');
        if (m.category() != null && !m.category().isBlank()) {
            sb.append(" Category: ").append(m.category().trim()).append('.');
        }
        sb.append(" Price: ").append(m.price() == null ? "unknown" : m.price().toPlainString()).append('.');
        sb.append(m.available() ? " Currently available." : " Currently unavailable.");
        return sb.toString();
    }

    private static String stripTrailingDot(String s) {
        String t = s;
        while (t.endsWith(".")) {
            t = t.substring(0, t.length() - 1);
        }
        return t;
    }
}
