package com.quickbite.ai.support;

import com.fasterxml.jackson.databind.JsonNode;
import com.quickbite.ai.config.AiProperties;
import com.quickbite.ai.rag.OrderClient;
import com.quickbite.ai.rag.OrderLookupException;
import com.quickbite.ai.support.dto.TicketResponse;
import com.quickbite.common.events.EventEnvelope;
import com.quickbite.common.events.EventTypes;
import com.quickbite.common.events.TicketCreated;
import com.quickbite.common.events.Topics;
import com.quickbite.common.messaging.OutboxWriter;
import com.quickbite.common.web.ApiException;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The synchronous half of support: a customer opens a ticket (202, triage comes later), reads their own tickets; an admin
 * lists the tickets that need a human and closes them. The ticket row and its {@code TicketCreated} event are written in one
 * transaction (outbox).
 */
@Service
public class TicketService {

    private static final Logger log = LoggerFactory.getLogger(TicketService.class);
    private static final Set<String> STATUSES = Set.of("OPEN", "AUTO_REPLIED", "HANDED_OFF", "CLOSED");
    private static final int LIST_LIMIT = 50;

    private final OrderClient orders;
    private final TicketStore store;
    private final OutboxWriter outbox;
    private final TransactionTemplate tx;
    private final int maxPerHour;

    public TicketService(OrderClient orders, TicketStore store, OutboxWriter outbox, TransactionTemplate tx, AiProperties properties) {
        this.orders = orders;
        this.store = store;
        this.outbox = outbox;
        this.tx = tx;
        this.maxPerHour = properties.getSupport().getMaxTicketsPerHour();
    }

    public TicketResponse create(UUID userId, String authorizationHeader, String rawText, UUID orderId) {
        String text = rawText == null ? "" : rawText.replaceAll("[\\p{Cntrl}&&[^\\n\\t]]", " ").strip();
        if (text.isEmpty()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "text must not be blank");
        }
        if (store.countLastHour(userId) >= maxPerHour) {
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "Too many tickets in the last hour. Please wait a little.");
        }
        if (orderId != null) {
            verifyOrderBelongsTo(authorizationHeader, orderId);
        }
        UUID id = UUID.randomUUID();
        tx.executeWithoutResult(status -> {
            store.insert(id, userId, orderId, text);
            outbox.append(Topics.TICKET_CREATED, EventEnvelope.of(EventTypes.TICKET_CREATED, id.toString(), "ai-service",
                    MDC.get("correlationId"), null, new TicketCreated(id, userId, orderId, text)));
        });
        log.info("Support ticket opened ticketId={} hasOrder={}", id, orderId != null);
        return TicketResponse.from(store.find(id).orElseThrow());
    }

    /** The caller's own ticket; somebody else's is a 404, like one that does not exist. */
    public TicketResponse get(UUID userId, UUID ticketId) {
        return store.find(ticketId).filter(t -> t.userId().equals(userId)).map(TicketResponse::from)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Ticket not found"));
    }

    public List<TicketResponse> mine(UUID userId) {
        return store.findByUser(userId, LIST_LIMIT).stream().map(TicketResponse::from).toList();
    }

    public List<TicketResponse> byStatus(String status) {
        String wanted = status == null ? "HANDED_OFF" : status.toUpperCase();
        if (!STATUSES.contains(wanted)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "status must be one of " + STATUSES);
        }
        return store.findByStatus(wanted, LIST_LIMIT).stream().map(TicketResponse::from).toList();
    }

    public TicketResponse close(UUID ticketId, String resolution) {
        if (!store.close(ticketId, resolution.strip())) {
            if (store.find(ticketId).isEmpty()) {
                throw new ApiException(HttpStatus.NOT_FOUND, "Ticket not found");
            }
            throw new ApiException(HttpStatus.CONFLICT, "The ticket is not waiting for triage or a human any more");
        }
        log.info("Support ticket closed ticketId={}", ticketId);
        return TicketResponse.from(store.find(ticketId).orElseThrow());
    }

    private void verifyOrderBelongsTo(String authorizationHeader, UUID orderId) {
        try {
            JsonNode order = orders.getOrder(authorizationHeader, orderId).orElse(null);
            if (order == null) {
                throw new ApiException(HttpStatus.NOT_FOUND, "Order not found");
            }
        } catch (OrderLookupException e) {
            log.warn("Ticket rejected, order service unavailable: {}", e.getMessage());
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "Orders cannot be checked right now. Please try again in a moment.");
        }
    }
}
