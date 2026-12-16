package com.quickbite.delivery.api.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** A courier registers their name and goes online ({@code available: true}) or offline. */
public record CourierRequest(@NotBlank @Size(max = 100) String name, boolean available) {
}
