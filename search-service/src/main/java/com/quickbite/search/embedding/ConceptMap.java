package com.quickbite.search.embedding;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * A tiny hand-written stand-in for "meaning": words of one group are treated as the same idea. A real embedding model learns
 * this from data; here it makes the offline demo show what semantic search is FOR (finding "meatless" when the menu says
 * "vegetarian"). It only knows the groups below, and nothing else.
 */
final class ConceptMap {

    private static final Map<String, String> CONCEPT_OF = new HashMap<>();

    static {
        add("vegetarian", "vegetarian", "veggie", "meatless", "plantbased", "vegan", "meatfree");
        add("spicy", "spicy", "hot", "fiery", "chilli", "chili", "pungent");
        add("sweet", "sweet", "dessert", "pudding", "cake", "sugary", "gulab", "brownie");
        add("drink", "drink", "beverage", "juice", "soda", "lassi", "shake", "smoothie");
        add("cheese", "cheese", "cheesy", "mozzarella", "cheddar", "paneer");
        add("chicken", "chicken", "poultry", "wings");
        add("light", "light", "salad", "healthy", "lowcal");
        add("breakfast", "breakfast", "brunch", "omelette", "pancake", "toast");
    }

    private ConceptMap() {
    }

    private static void add(String concept, String... words) {
        for (String word : words) {
            CONCEPT_OF.put(word, "concept:" + concept);
        }
    }

    /** The concept a (stemmed) token belongs to, if any. */
    static Optional<String> conceptOf(String token) {
        return Optional.ofNullable(CONCEPT_OF.get(token));
    }

    static List<String> allConcepts() {
        return CONCEPT_OF.values().stream().distinct().sorted().toList();
    }
}
