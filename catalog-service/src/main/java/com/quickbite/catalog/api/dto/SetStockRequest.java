package com.quickbite.catalog.api.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

/** @param quantity the new freely available quantity (reserved stock is not affected) */
public record SetStockRequest(@NotNull @Min(0) @Max(1_000_000) Integer quantity) {
}
