package com.quickbite.delivery.api.dto;

import com.quickbite.delivery.store.Delivery;
import java.util.UUID;

public record DeliveryResponse(UUID orderId, UUID courierId, String status) {

    public static DeliveryResponse from(Delivery delivery) {
        return new DeliveryResponse(delivery.orderId(), delivery.courierId(), delivery.status().name());
    }
}
