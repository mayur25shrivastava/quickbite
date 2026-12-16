package com.quickbite.search.embedding;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Lower-case words of a text, without stop words, with plurals folded ("pizzas" = "pizza"). */
public final class Tokens {

    private static final Pattern WORD = Pattern.compile("[\\p{L}\\p{N}]+");
    private static final Set<String> STOP_WORDS = Set.of(
            "a", "an", "the", "is", "are", "was", "were", "be", "of", "to", "and", "or", "in", "on", "at", "by", "for",
            "with", "it", "its", "this", "that", "do", "does", "did", "you", "your", "me", "my", "what", "which",
            "how", "any", "can", "i", "there", "has", "have", "from", "as", "if", "not", "no", "yes", "something", "some");

    private Tokens() {
    }

    /** Words as written (lower case, no stemming, stop words kept): used to build the full-text query. */
    public static List<String> words(String text) {
        List<String> out = new ArrayList<>();
        if (text == null) {
            return out;
        }
        Matcher m = WORD.matcher(text.toLowerCase(Locale.ROOT));
        while (m.find()) {
            out.add(m.group());
        }
        return out;
    }

    /** Words for the embedding: stop words dropped, plurals folded. */
    public static List<String> tokens(String text) {
        List<String> out = new ArrayList<>();
        for (String word : words(text)) {
            if (!STOP_WORDS.contains(word)) {
                out.add(stem(word));
            }
        }
        return out;
    }

    static String stem(String word) {
        if (word.length() > 3 && word.endsWith("s") && !word.endsWith("ss")) {
            return word.substring(0, word.length() - 1);
        }
        return word;
    }
}
