package com.quickbite.ai.support.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.UUID;

/** {@code orderId} is optional: the ticket may be about one of the caller's orders. */
public record TicketRequest(
        @NotBlank(message = "text must not be blank")
        @Size(max = 1000, message = "text must be at most 1000 characters")
        String text,
        UUID orderId) {
}
