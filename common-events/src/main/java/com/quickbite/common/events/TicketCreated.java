package com.quickbite.common.events;

import java.util.UUID;

/** Payload of {@code support.ticket.created.v1}: a customer opened a support ticket (optionally about one of their orders). */
public record TicketCreated(UUID ticketId, UUID userId, UUID orderId, String text) {
}
