package com.quickbite.ai.support.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record CloseTicketRequest(
        @NotBlank(message = "resolution must not be blank")
        @Size(max = 500, message = "resolution must be at most 500 characters")
        String resolution) {
}
