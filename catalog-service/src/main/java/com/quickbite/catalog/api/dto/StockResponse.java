package com.quickbite.catalog.api.dto;

import com.quickbite.catalog.domain.Inventory;
import java.util.UUID;

public record StockResponse(UUID itemId, int availableQty, int reservedQty) {

    public static StockResponse from(Inventory inventory) {
        return new StockResponse(inventory.getItemId(), inventory.getAvailableQty(), inventory.getReservedQty());
    }
}
