package com.quickbite.ai.review.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.UUID;

public record ReviewRequest(
        @NotNull(message = "orderId is required")
        UUID orderId,
        @NotNull(message = "rating is required")
        @Min(value = 1, message = "rating must be between 1 and 5")
        @Max(value = 5, message = "rating must be between 1 and 5")
        Integer rating,
        @NotBlank(message = "text must not be blank")
        @Size(max = 1000, message = "text must be at most 1000 characters")
        String text) {
}
