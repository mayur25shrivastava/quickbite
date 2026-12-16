package com.quickbite.delivery.tracking;

import java.time.Instant;
import java.util.UUID;

/** Sent on the stream as event "status" when the delivery moves on: ASSIGNED, PICKED_UP or DELIVERED. */
public record StatusMessage(UUID orderId, String status, Instant at) {
}
