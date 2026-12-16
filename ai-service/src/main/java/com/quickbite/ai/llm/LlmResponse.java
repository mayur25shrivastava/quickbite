package com.quickbite.ai.llm;

/** The answer plus what the provider says it used (for the cost ledger). */
public record LlmResponse(String text, int inputTokens, int outputTokens, String model) {
}
