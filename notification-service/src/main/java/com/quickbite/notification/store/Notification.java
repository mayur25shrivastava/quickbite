package com.quickbite.notification.store;

import java.time.Instant;
import java.util.UUID;

/** One message to one user on one channel. */
public record Notification(
        UUID id,
        UUID userId,
        UUID orderId,
        String type,
        Channel channel,
        String title,
        String body,
        NotificationStatus status,
        int attempts,
        Instant createdAt,
        Instant sentAt) {
}
