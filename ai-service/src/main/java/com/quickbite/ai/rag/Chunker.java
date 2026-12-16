package com.quickbite.ai.rag;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Cuts text into pieces that fit a prompt and carry one idea each. Sentences are never cut in the middle (unless a single
 * sentence is longer than the limit), and each piece starts with the last sentence(s) of the previous one (the overlap), so
 * a fact that sits on a boundary still appears whole in one of the chunks.
 */
public final class Chunker {

    private static final Pattern SENTENCE_END = Pattern.compile("(?<=[.!?])\\s+");

    private final int maxChars;
    private final int overlapChars;

    public Chunker(int maxChars, int overlapChars) {
        if (maxChars < 50) {
            throw new IllegalArgumentException("maxChars must be at least 50");
        }
        if (overlapChars < 0 || overlapChars >= maxChars / 2) {
            throw new IllegalArgumentException("overlapChars must be between 0 and half of maxChars");
        }
        this.maxChars = maxChars;
        this.overlapChars = overlapChars;
    }

    public List<String> split(String text) {
        List<String> sentences = sentences(text);
        List<String> chunks = new ArrayList<>();
        List<String> current = new ArrayList<>();
        int currentLength = 0;
        for (String sentence : sentences) {
            int added = sentence.length() + (current.isEmpty() ? 0 : 1);
            if (!current.isEmpty() && currentLength + added > maxChars) {
                chunks.add(String.join(" ", current));
                current = overlapTail(current);
                currentLength = length(current);
                added = sentence.length() + (current.isEmpty() ? 0 : 1);
                // the overlap plus this sentence may still be too long: drop the overlap rather than exceed the limit
                if (currentLength + added > maxChars) {
                    current = new ArrayList<>();
                    currentLength = 0;
                    added = sentence.length();
                }
            }
            current.add(sentence);
            currentLength += added;
        }
        if (!current.isEmpty()) {
            chunks.add(String.join(" ", current));
        }
        return chunks;
    }

    /** Sentences of the text, with every sentence that is longer than the limit cut into pieces of at most maxChars. */
    private List<String> sentences(String text) {
        List<String> out = new ArrayList<>();
        if (text == null) {
            return out;
        }
        String normalised = text.replaceAll("\\s+", " ").trim();
        if (normalised.isEmpty()) {
            return out;
        }
        for (String sentence : SENTENCE_END.split(normalised)) {
            String s = sentence.trim();
            while (s.length() > maxChars) {
                int cut = s.lastIndexOf(' ', maxChars);
                if (cut <= 0) {
                    cut = maxChars;
                }
                out.add(s.substring(0, cut).trim());
                s = s.substring(cut).trim();
            }
            if (!s.isEmpty()) {
                out.add(s);
            }
        }
        return out;
    }

    /** The last sentences of a chunk whose total length is at most overlapChars. */
    private List<String> overlapTail(List<String> chunk) {
        List<String> tail = new ArrayList<>();
        int length = 0;
        for (int i = chunk.size() - 1; i >= 0; i--) {
            int added = chunk.get(i).length() + (tail.isEmpty() ? 0 : 1);
            if (length + added > overlapChars) {
                break;
            }
            tail.add(0, chunk.get(i));
            length += added;
        }
        return tail;
    }

    private static int length(List<String> sentences) {
        int total = 0;
        for (int i = 0; i < sentences.size(); i++) {
            total += sentences.get(i).length() + (i > 0 ? 1 : 0);
        }
        return total;
    }
}
