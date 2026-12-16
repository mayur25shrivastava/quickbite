package com.quickbite.orders.api.dto;

import com.quickbite.orders.domain.OrderItem;
import java.math.BigDecimal;
import java.util.UUID;

public record OrderItemResponse(UUID itemId, String name, int qty, BigDecimal unitPrice) {

    public static OrderItemResponse from(OrderItem item) {
        return new OrderItemResponse(item.getItemId(), item.getName(), item.getQty(), item.getUnitPrice());
    }
}
