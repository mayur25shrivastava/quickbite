package com.quickbite.catalog.api.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;

/** Reserve stock for all items of one order, all or nothing. The same item listed twice is added up. */
public record ReserveRequest(
        @NotNull UUID orderId,
        @NotEmpty @Size(max = 50) List<@Valid ItemQuantity> items) {
}
