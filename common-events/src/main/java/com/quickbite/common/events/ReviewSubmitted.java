package com.quickbite.common.events;

import java.util.UUID;

/** Payload of {@code review.review.submitted.v1}: a customer reviewed a delivered order. Analysed asynchronously by the AI service. */
public record ReviewSubmitted(UUID reviewId, UUID orderId, UUID restaurantId, UUID userId, int rating, String text) {
}
