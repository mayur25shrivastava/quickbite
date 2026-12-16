package com.quickbite.catalog.api.dto;

import com.quickbite.catalog.domain.Restaurant;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record RestaurantResponse(
        UUID id,
        UUID ownerId,
        String name,
        String cuisine,
        String address,
        Double latitude,
        Double longitude,
        boolean open,
        BigDecimal ratingAvg,
        int ratingCount,
        Instant createdAt,
        Instant updatedAt) {

    public static RestaurantResponse from(Restaurant r) {
        return new RestaurantResponse(
                r.getId(), r.getOwnerId(), r.getName(), r.getCuisine(), r.getAddress(),
                r.getLatitude(), r.getLongitude(), r.isOpen(), r.getRatingAvg(), r.getRatingCount(),
                r.getCreatedAt(), r.getUpdatedAt());
    }
}
