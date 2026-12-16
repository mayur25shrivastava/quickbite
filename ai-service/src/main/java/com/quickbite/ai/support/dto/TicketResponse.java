package com.quickbite.ai.support.dto;

import com.quickbite.ai.support.Ticket;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record TicketResponse(UUID id, UUID userId, UUID orderId, String text, String status, String category, String priority,
                             String handoffReason, String autoReply, BigDecimal confidence, String source, String resolution,
                             Instant createdAt, Instant triagedAt, Instant closedAt) {

    public static TicketResponse from(Ticket t) {
        return new TicketResponse(t.id(), t.userId(), t.orderId(), t.text(), t.status(), t.category(), t.priority(),
                t.handoffReason(), t.autoReply(), t.confidence(), t.source(), t.resolution(), t.createdAt(), t.triagedAt(),
                t.closedAt());
    }
}
