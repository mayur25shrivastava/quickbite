package com.quickbite.catalog.api.dto;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Used for both create and update (an update replaces all editable fields).
 *
 * @param open optional; a new restaurant is open by default
 */
public record RestaurantRequest(
        @NotBlank @Size(max = 100) String name,
        @Size(max = 50) String cuisine,
        @NotBlank @Size(max = 255) String address,
        @DecimalMin("-90.0") @DecimalMax("90.0") Double latitude,
        @DecimalMin("-180.0") @DecimalMax("180.0") Double longitude,
        Boolean open) {
}
