package com.quickbite.ai.api.dto;

import java.util.List;

/**
 * @param answer        plain text: clients must show it as text, never as HTML
 * @param citations     the facts the answer used, so the customer can check them
 * @param degraded      true when the language model was unavailable and the answer is just the best matching fact
 * @param cached        true when the answer came from the cache (no model call, no cost)
 * @param promptVersion version of the prompt that produced the answer (null when no model was involved)
 */
public record ChatResponse(String answer, List<Citation> citations, boolean degraded, boolean cached, Integer promptVersion) {

    public record Citation(int index, String sourceType, String sourceId, String title) {
    }

    public static ChatResponse plain(String answer) {
        return new ChatResponse(answer, List.of(), false, false, null);
    }
}
