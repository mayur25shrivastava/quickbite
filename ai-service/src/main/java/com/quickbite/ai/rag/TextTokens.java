package com.quickbite.ai.rag;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Splits text into lower-case words for the mock embedding and the mock model. Stop words and plurals are dropped. */
public final class TextTokens {

    private static final Pattern WORD = Pattern.compile("[\\p{L}\\p{N}]+");
    private static final Set<String> STOP_WORDS = Set.of(
            "a", "an", "the", "is", "are", "was", "were", "be", "of", "to", "and", "or", "in", "on", "at", "by", "for",
            "with", "it", "its", "this", "that", "do", "does", "did", "you", "your", "me", "my", "what", "which",
            "how", "any", "can", "i", "there", "has", "have", "from", "as", "if", "not", "no", "yes");

    private TextTokens() {
    }

    public static List<String> tokens(String text) {
        List<String> out = new ArrayList<>();
        if (text == null) {
            return out;
        }
        Matcher m = WORD.matcher(text.toLowerCase(Locale.ROOT));
        while (m.find()) {
            String word = m.group();
            if (STOP_WORDS.contains(word)) {
                continue;
            }
            out.add(stem(word));
        }
        return out;
    }

    public static Set<String> tokenSet(String text) {
        return new LinkedHashSet<>(tokens(text));
    }

    /** Very light stemming: "pizzas" and "pizza" are the same word. */
    static String stem(String word) {
        if (word.length() > 3 && word.endsWith("s") && !word.endsWith("ss")) {
            return word.substring(0, word.length() - 1);
        }
        return word;
    }
}
