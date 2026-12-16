package com.quickbite.ai.review;

import com.fasterxml.jackson.databind.JsonNode;
import com.quickbite.ai.structured.InvalidOutputException;
import com.quickbite.ai.structured.JsonOutput;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * The gate between the model and the database. Strict on purpose: a value outside the allowed sets, a missing field, a
 * duplicate aspect or a too-long summary makes the whole answer invalid (it is not "repaired"), so what is stored is always
 * well-formed. One more check guards against a manipulated or confused model: a review that gives 1-2 stars cannot be
 * POSITIVE overall and 4-5 stars cannot be NEGATIVE.
 */
public final class ReviewAnalysisParser {

    private ReviewAnalysisParser() {
    }

    public static ReviewAnalysis parse(String modelText, int rating) {
        JsonNode root = JsonOutput.parseObject(modelText);

        String sentiment = text(root, "sentiment");
        if (!ReviewAnalysis.SENTIMENTS.contains(sentiment)) {
            throw new InvalidOutputException("sentiment must be POSITIVE, NEUTRAL or NEGATIVE");
        }
        if ((rating <= 2 && "POSITIVE".equals(sentiment)) || (rating >= 4 && "NEGATIVE".equals(sentiment))) {
            throw new InvalidOutputException("sentiment " + sentiment + " contradicts the rating " + rating);
        }

        JsonNode aspectsNode = root.get("aspects");
        if (aspectsNode == null || !aspectsNode.isArray()) {
            throw new InvalidOutputException("aspects must be an array");
        }
        if (aspectsNode.size() > ReviewAnalysis.MAX_ASPECTS) {
            throw new InvalidOutputException("at most " + ReviewAnalysis.MAX_ASPECTS + " aspects are allowed");
        }
        List<ReviewAnalysis.Aspect> aspects = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (JsonNode node : aspectsNode) {
            if (!node.isObject()) {
                throw new InvalidOutputException("every aspect must be an object");
            }
            String name = text(node, "name");
            String aspectSentiment = text(node, "sentiment");
            if (!ReviewAnalysis.ASPECTS.contains(name)) {
                throw new InvalidOutputException("unknown aspect '" + shorten(name) + "'");
            }
            if (!ReviewAnalysis.SENTIMENTS.contains(aspectSentiment)) {
                throw new InvalidOutputException("aspect sentiment must be POSITIVE, NEUTRAL or NEGATIVE");
            }
            if (!seen.add(name)) {
                throw new InvalidOutputException("aspect '" + name + "' appears twice");
            }
            aspects.add(new ReviewAnalysis.Aspect(name, aspectSentiment));
        }

        String summary = text(root, "summary").replaceAll("\\p{Cntrl}", " ").replaceAll("\\s+", " ").strip();
        if (summary.isEmpty()) {
            throw new InvalidOutputException("summary must not be empty");
        }
        if (summary.length() > ReviewAnalysis.MAX_SUMMARY) {
            throw new InvalidOutputException("summary is longer than " + ReviewAnalysis.MAX_SUMMARY + " characters");
        }
        return new ReviewAnalysis(sentiment, List.copyOf(aspects), summary);
    }

    /** A string field, or an {@link InvalidOutputException} when it is missing or not a string. */
    private static String text(JsonNode node, String field) {
        JsonNode value = node.get(field);
        if (value == null || !value.isTextual()) {
            throw new InvalidOutputException("'" + field + "' must be a string");
        }
        return value.asText().strip();
    }

    private static String shorten(String s) {
        return s.length() <= 30 ? s : s.substring(0, 30) + "...";
    }
}
