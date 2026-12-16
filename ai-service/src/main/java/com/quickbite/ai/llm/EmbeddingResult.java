package com.quickbite.ai.llm;

import java.util.List;

public record EmbeddingResult(List<float[]> vectors, int inputTokens) {
}
