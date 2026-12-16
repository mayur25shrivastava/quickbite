package com.quickbite.ai.eval.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;

/** {@code promptVersion} is optional: without it the ACTIVE version of the suite's prompt is measured. */
public record EvalRunRequest(
        @NotBlank(message = "suite is required")
        String suite,
        @Positive(message = "promptVersion must be positive")
        Integer promptVersion) {
}
