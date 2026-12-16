package com.quickbite.search.query;

import com.quickbite.search.embedding.Tokens;
import java.util.List;

/**
 * Builds a {@code to_tsquery} string from what the user typed. Only letters and digits survive (so no tsquery operator or
 * quote can be injected), words are joined with OR (one unknown word must not empty the result, the vector search covers the
 * rest), and the LAST word is a prefix ("marg" finds "margherita" while the user is still typing).
 */
public final class TextQuery {

    private TextQuery() {
    }

    public static String build(String userText) {
        List<String> words = Tokens.words(userText);
        if (words.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < words.size(); i++) {
            if (i > 0) {
                sb.append(" | ");
            }
            sb.append(words.get(i));
            if (i == words.size() - 1 && words.get(i).length() >= 3) {
                sb.append(":*");
            }
        }
        return sb.toString();
    }
}
