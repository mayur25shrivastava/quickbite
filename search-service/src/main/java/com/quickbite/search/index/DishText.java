package com.quickbite.search.index;

import com.quickbite.common.events.MenuChanged;

/** The text that is turned into a vector for a dish: name, description, restaurant, cuisine and category. */
final class DishText {

    private DishText() {
    }

    static String forEmbedding(MenuChanged m) {
        StringBuilder sb = new StringBuilder(m.itemName());
        append(sb, m.description());
        append(sb, m.restaurantName());
        append(sb, m.cuisine());
        append(sb, m.category());
        return sb.toString();
    }

    private static void append(StringBuilder sb, String part) {
        if (part != null && !part.isBlank()) {
            sb.append(". ").append(part.trim());
        }
    }
}
