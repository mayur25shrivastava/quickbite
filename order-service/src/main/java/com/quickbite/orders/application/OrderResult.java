package com.quickbite.orders.application;

import com.quickbite.orders.api.dto.OrderResponse;

/** Result of placing an order: the response, and whether it is a replay of an earlier identical request. */
public record OrderResult(OrderResponse order, boolean replayed) {
}
