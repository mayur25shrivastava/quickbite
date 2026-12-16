package com.quickbite.orders.api.dto;

import jakarta.validation.constraints.Size;

/** Optional body of the cancel call. */
public record CancelOrderRequest(@Size(max = 200) String reason) {
}
