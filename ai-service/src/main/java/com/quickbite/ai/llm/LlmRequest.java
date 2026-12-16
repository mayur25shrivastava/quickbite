package com.quickbite.ai.llm;

/** One model call. {@code system} holds the rules, {@code user} the data and the question. */
public record LlmRequest(String system, String user, int maxOutputTokens, double temperature) {
}
