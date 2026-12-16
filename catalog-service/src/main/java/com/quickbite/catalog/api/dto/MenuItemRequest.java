package com.quickbite.catalog.api.dto;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;

/**
 * Used for both create and update.
 *
 * @param available    optional; a new item is available by default
 * @param initialStock only used when the item is created (stock is changed later with the stock endpoint); default 0
 */
public record MenuItemRequest(
        @NotBlank @Size(max = 100) String name,
        @Size(max = 500) String description,
        @NotNull @DecimalMin("0.00") @Digits(integer = 8, fraction = 2) BigDecimal price,
        @Size(max = 50) String category,
        Boolean available,
        @Min(0) @Max(1_000_000) Integer initialStock) {
}
