package com.quickbite.ai.prompt;

import java.util.regex.Pattern;

/**
 * Prompt-injection hygiene for text that goes INTO a prompt (customer questions, menu text written by restaurant
 * owners, order data). The prompt tells the model that the tagged blocks are data; this makes sure the data cannot close
 * a block and pretend to be an instruction, and removes control characters. It reduces the risk, it does not remove it:
 * the real protection is that the model has no tools and no data except what the service chose to put in the prompt.
 */
public final class PromptSanitizer {

    private static final Pattern PROMPT_TAGS =
            Pattern.compile("</?\\s*(context|user_question|review|ticket|history|candidates|system|assistant|instructions?)\\s*>", Pattern.CASE_INSENSITIVE);
    private static final Pattern CONTROL = Pattern.compile("[\\p{Cntrl}&&[^\\n\\t]]");

    private PromptSanitizer() {
    }

    public static String clean(String text) {
        if (text == null) {
            return "";
        }
        String s = CONTROL.matcher(text).replaceAll(" ");
        s = PROMPT_TAGS.matcher(s).replaceAll(" ");
        return s.strip();
    }

    /** For one numbered fact: also flattened to a single line, because the model and the mock read facts line by line. */
    public static String oneLine(String text) {
        return clean(text).replaceAll("\\s+", " ");
    }
}
