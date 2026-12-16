package com.quickbite.ai.review.dto;

import java.util.UUID;

/** A stored review. {@code status} is PENDING: the analysis happens asynchronously and shows up in the restaurant summary. */
public record ReviewResponse(UUID id, UUID orderId, UUID restaurantId, int rating, String status) {
}
