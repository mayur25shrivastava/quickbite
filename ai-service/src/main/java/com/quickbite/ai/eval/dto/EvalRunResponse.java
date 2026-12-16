package com.quickbite.ai.eval.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record EvalRunResponse(UUID id, String suite, String promptName, int promptVersion, String provider, int total, int passed,
                              BigDecimal score, List<Failure> failures, Instant createdAt) {

    public record Failure(String name, String detail) {
    }
}
