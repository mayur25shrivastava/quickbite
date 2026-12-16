package com.quickbite.notification.api.dto;

import com.quickbite.notification.store.Notification;
import java.time.Instant;
import java.util.UUID;

/** One entry of the user's notification history. */
public record NotificationResponse(
        UUID id, UUID orderId, String type, String channel, String title, String body, String status, Instant createdAt) {

    public static NotificationResponse from(Notification n) {
        return new NotificationResponse(n.id(), n.orderId(), n.type(), n.channel().name(), n.title(), n.body(),
                n.status().name(), n.createdAt());
    }
}
