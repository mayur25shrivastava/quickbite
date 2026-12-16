package com.quickbite.ai.review;

import java.util.List;

/** What is known about one review: overall feeling, the things it talks about, and a one-sentence summary. */
public record ReviewAnalysis(String sentiment, List<Aspect> aspects, String summary) {

    public static final List<String> SENTIMENTS = List.of("POSITIVE", "NEUTRAL", "NEGATIVE");
    /** The only aspect names allowed; fixed so they can be counted and charted. */
    public static final List<String> ASPECTS = List.of("food", "delivery", "packaging", "price", "service", "portion", "hygiene");
    public static final int MAX_ASPECTS = 5;
    public static final int MAX_SUMMARY = 200;

    public record Aspect(String name, String sentiment) {
    }
}
