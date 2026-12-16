package com.quickbite.ai.support;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/** One row of support_tickets. */
public record Ticket(UUID id, UUID userId, UUID orderId, String text, String status, String category, String priority,
                     String handoffReason, String autoReply, BigDecimal confidence, String source, Integer promptVersion,
                     String resolution, Instant createdAt, Instant triagedAt, Instant closedAt) {
}
