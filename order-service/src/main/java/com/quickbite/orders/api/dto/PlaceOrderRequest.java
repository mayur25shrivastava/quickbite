package com.quickbite.orders.api.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;

/**
 * What the client sends. Prices are NOT accepted from the client: they are read from the catalog, so a customer
 * cannot choose their own price. The same item listed twice is added up.
 *
 * <p>{@code paymentMethod} is optional and is a payment TOKEN (the mock gateway understands test tokens such as
 * {@code tok_success} and {@code tok_declined}); card numbers must never be sent here.
 */
public record PlaceOrderRequest(
        @NotNull UUID restaurantId,
        @NotEmpty @Size(max = 50) List<@Valid @NotNull Line> items,
        @NotBlank @Size(max = 255) String deliveryAddress,
        @Pattern(regexp = "[A-Za-z0-9_]{1,40}") String paymentMethod) {

    public record Line(@NotNull UUID itemId, @Min(1) @Max(50) int qty) {
    }
}
