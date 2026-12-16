package com.quickbite.catalog.api.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.util.UUID;

public record ItemQuantity(
        @NotNull UUID itemId,
        @Min(1) @Max(1000) int qty) {
}
