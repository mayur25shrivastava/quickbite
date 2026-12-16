package com.quickbite.ai.recommend;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * What the mock "model" answers to the rerank prompt. It stands in for a real model so the pipeline and the evaluation harness
 * run offline, and it obeys the one instruction that matters for the demo: a system prompt that asks for alphabetical order
 * gets an alphabetical ranking (a deliberately bad prompt), anything else gets dishes ranked by how well their cuisine and
 * category match the dishes in {@code <history>}. A real provider is measured by the same harness.
 */
public final class MockReranker {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Pattern CANDIDATE = Pattern.compile("^\\[(\\d+)]\\s*(.*?)\\s*\\|\\s*(.*?)\\s*\\|\\s*(.*?)\\s*\\|.*$");
    private static final Pattern HISTORY = Pattern.compile("^-\\s*(.*?)\\s*\\|\\s*(.*?)\\s*\\|\\s*(.*)$");

    private MockReranker() {
    }

    private record Dish(int id, String name, String cuisine, String category, int score) {
    }

    public static String answer(String systemPrompt, String historyBlock, String candidatesBlock, int limit) {
        Set<String> cuisines = new HashSet<>();
        Set<String> categories = new HashSet<>();
        for (String line : historyBlock.split("\\R")) {
            Matcher m = HISTORY.matcher(line.strip());
            if (m.matches()) {
                cuisines.add(m.group(2).toLowerCase(Locale.ROOT));
                categories.add(m.group(3).toLowerCase(Locale.ROOT));
            }
        }
        List<Dish> dishes = new ArrayList<>();
        for (String line : candidatesBlock.split("\\R")) {
            Matcher m = CANDIDATE.matcher(line.strip());
            if (m.matches()) {
                int score = (cuisines.contains(m.group(3).toLowerCase(Locale.ROOT)) ? 2 : 0)
                        + (categories.contains(m.group(4).toLowerCase(Locale.ROOT)) ? 1 : 0);
                dishes.add(new Dish(Integer.parseInt(m.group(1)), m.group(2), m.group(3), m.group(4), score));
            }
        }
        boolean alphabetical = systemPrompt != null && systemPrompt.toLowerCase(Locale.ROOT).contains("alphabetical");
        if (alphabetical) {
            dishes.sort(Comparator.comparing(Dish::name, String.CASE_INSENSITIVE_ORDER));
        } else {
            dishes.sort(Comparator.comparingInt(Dish::score).reversed());   // stable: equal scores keep the candidate order
        }
        ObjectNode root = JSON.createObjectNode();
        var ranking = root.putArray("ranking");
        for (Dish d : dishes.stream().limit(Math.max(1, limit)).toList()) {
            String reason = alphabetical ? "Listed alphabetically"
                    : d.score() >= 2 ? "Similar to your " + d.cuisine() + " orders" : "Worth trying";
            ranking.addObject().put("id", d.id()).put("reason", reason.length() <= 100 ? reason : reason.substring(0, 100));
        }
        return root.toString();
    }
}
