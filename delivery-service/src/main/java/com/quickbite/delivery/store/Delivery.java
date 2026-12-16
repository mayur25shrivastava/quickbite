package com.quickbite.delivery.store;

import java.util.UUID;

/** The delivery of one order. {@code courierId} is null while UNASSIGNED. */
public record Delivery(UUID orderId, UUID restaurantId, UUID customerId, UUID courierId, DeliveryStatus status) {
}
