package com.quickbite.common.events;

import java.util.UUID;

/**
 * Payload of {@code ai.ticket.triaged.v1}. Either the AI answered ({@code handoff} false, {@code autoReply} set) or a human must
 * take over ({@code handoff} true, {@code handoffReason} says why: SENSITIVE, USER_REQUESTED, HIGH_RISK_CATEGORY,
 * LOW_CONFIDENCE, HIGH_PRIORITY, UNSAFE_REPLY or MODEL_UNAVAILABLE).
 */
public record TicketTriaged(UUID ticketId, UUID userId, String category, String priority, String autoReply, boolean handoff,
                            String handoffReason) {
}
