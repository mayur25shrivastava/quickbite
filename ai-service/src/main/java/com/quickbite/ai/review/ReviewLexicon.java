package com.quickbite.ai.review;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A small word-list analyser: deterministic, free, offline. It is used in two places: as the "model" of the mock provider
 * (so the whole pipeline runs without an API key) and as the rule-based FALLBACK when the real model fails or answers with
 * invalid JSON. It is not a language model: it knows only the words below, handles simple negation ("not good"), and
 * judges each sentence on its own.
 */
public final class ReviewLexicon {

    private static final Set<String> POSITIVE = Set.of(
            "great", "good", "tasty", "delicious", "amazing", "excellent", "fresh", "fast", "quick", "friendly", "polite",
            "love", "loved", "perfect", "yummy", "awesome", "generous", "worth", "clean", "crispy", "juicy", "hygienic",
            "wonderful", "superb", "best", "huge", "cheap", "prompt");
    private static final Set<String> NEGATIVE = Set.of(
            "bad", "terrible", "awful", "cold", "late", "slow", "stale", "bland", "rude", "dirty", "soggy", "leaked", "leak",
            "spilled", "missing", "wrong", "expensive", "overpriced", "tiny", "small", "worst", "horrible", "disgusting",
            "undercooked", "burnt", "hair", "delayed", "poor", "unhygienic");
    private static final Set<String> NEGATIONS = Set.of("not", "no", "never", "didn't", "wasn't", "isn't", "wouldn't", "hardly");

    /** Aspect name -> the words that mean the review is talking about it. Order = order in the output. */
    private static final Map<String, Set<String>> ASPECT_WORDS = new LinkedHashMap<>();

    static {
        ASPECT_WORDS.put("food", Set.of("food", "taste", "tasty", "delicious", "bland", "stale", "fresh", "flavour", "flavor",
                "yummy", "crispy", "juicy", "undercooked", "burnt"));
        ASPECT_WORDS.put("delivery", Set.of("delivery", "delivered", "rider", "courier", "late", "slow", "fast", "arrived",
                "delayed", "quick", "prompt", "cold"));
        ASPECT_WORDS.put("packaging", Set.of("packaging", "packed", "box", "leak", "leaked", "spilled", "container", "soggy"));
        ASPECT_WORDS.put("price", Set.of("price", "expensive", "cheap", "overpriced", "worth", "value", "cost"));
        ASPECT_WORDS.put("service", Set.of("service", "staff", "rude", "polite", "support", "friendly", "behaviour"));
        ASPECT_WORDS.put("portion", Set.of("portion", "portions", "quantity", "small", "huge", "generous", "tiny"));
        ASPECT_WORDS.put("hygiene", Set.of("hygiene", "hair", "dirty", "clean", "hygienic", "unhygienic"));
    }

    private static final Pattern SENTENCE_END = Pattern.compile("(?<=[.!?])\\s+|\\n+|;|,?\\s+but\\s+");
    private static final Pattern WORD = Pattern.compile("[\\p{L}']+");

    private ReviewLexicon() {
    }

    public static ReviewAnalysis analyze(int rating, String text) {
        String clean = text == null ? "" : text.strip();
        List<String> sentences = new ArrayList<>();
        for (String s : SENTENCE_END.split(clean)) {
            if (!s.isBlank()) {
                sentences.add(s.strip());
            }
        }

        int total = 0;
        Map<String, Integer> aspectScore = new LinkedHashMap<>();
        for (String sentence : sentences) {
            List<String> words = words(sentence);
            int polarity = polarity(words);
            total += polarity;
            for (Map.Entry<String, Set<String>> aspect : ASPECT_WORDS.entrySet()) {
                if (words.stream().anyMatch(aspect.getValue()::contains)) {
                    aspectScore.merge(aspect.getKey(), polarity, Integer::sum);
                }
            }
        }

        String sentiment = total > 0 ? "POSITIVE" : total < 0 ? "NEGATIVE" : fromRating(rating);
        if ((rating <= 2 && "POSITIVE".equals(sentiment)) || (rating >= 4 && "NEGATIVE".equals(sentiment))) {
            sentiment = "NEUTRAL";   // words and stars disagree: do not pick a side
        }
        List<ReviewAnalysis.Aspect> aspects = new ArrayList<>();
        for (Map.Entry<String, Integer> e : aspectScore.entrySet()) {
            if (aspects.size() == ReviewAnalysis.MAX_ASPECTS) {
                break;
            }
            int score = e.getValue();
            aspects.add(new ReviewAnalysis.Aspect(e.getKey(), score > 0 ? "POSITIVE" : score < 0 ? "NEGATIVE" : "NEUTRAL"));
        }
        return new ReviewAnalysis(sentiment, List.copyOf(aspects), summaryOf(sentences, rating));
    }

    static String fromRating(int rating) {
        return rating >= 4 ? "POSITIVE" : rating <= 2 ? "NEGATIVE" : "NEUTRAL";
    }

    /** Positive words minus negative words; a negation in the two words before flips a word. */
    private static int polarity(List<String> words) {
        int score = 0;
        for (int i = 0; i < words.size(); i++) {
            int value = POSITIVE.contains(words.get(i)) ? 1 : NEGATIVE.contains(words.get(i)) ? -1 : 0;
            if (value == 0) {
                continue;
            }
            boolean negated = (i >= 1 && NEGATIONS.contains(words.get(i - 1))) || (i >= 2 && NEGATIONS.contains(words.get(i - 2)));
            score += negated ? -value : value;
        }
        return score;
    }

    private static List<String> words(String sentence) {
        List<String> out = new ArrayList<>();
        Matcher m = WORD.matcher(sentence.toLowerCase(Locale.ROOT));
        while (m.find()) {
            out.add(m.group());
        }
        return out;
    }

    private static String summaryOf(List<String> sentences, int rating) {
        if (sentences.isEmpty()) {
            return "Rated " + rating + " out of 5.";
        }
        String first = sentences.get(0).replaceAll("\\s+", " ");
        return first.length() <= ReviewAnalysis.MAX_SUMMARY ? first : first.substring(0, ReviewAnalysis.MAX_SUMMARY - 3) + "...";
    }
}
