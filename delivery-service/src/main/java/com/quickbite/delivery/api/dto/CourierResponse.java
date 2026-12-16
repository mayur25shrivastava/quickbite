package com.quickbite.delivery.api.dto;

import com.quickbite.delivery.store.Courier;
import java.util.UUID;

public record CourierResponse(UUID id, String name, boolean available) {

    public static CourierResponse from(Courier courier) {
        return new CourierResponse(courier.id(), courier.name(), courier.available());
    }
}
