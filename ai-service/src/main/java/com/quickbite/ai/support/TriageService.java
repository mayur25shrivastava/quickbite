package com.quickbite.ai.support;

import com.quickbite.ai.config.AiProperties;
import com.quickbite.ai.llm.LlmException;
import com.quickbite.ai.prompt.PromptSanitizer;
import com.quickbite.ai.structured.InvalidOutputException;
import com.quickbite.ai.structured.StructuredLlm;
import com.quickbite.ai.structured.StructuredResult;
import com.quickbite.common.events.EventEnvelope;
import com.quickbite.common.events.EventTypes;
import com.quickbite.common.events.TicketCreated;
import com.quickbite.common.events.TicketTriaged;
import com.quickbite.common.events.Topics;
import com.quickbite.common.messaging.EventParsing;
import com.quickbite.common.messaging.OutboxWriter;
import com.quickbite.common.messaging.PoisonMessageException;
import com.quickbite.common.messaging.ProcessedEvents;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The asynchronous half of support: {@code TicketCreated} in, triage stored, {@code TicketTriaged} out.
 *
 * <pre>
 * seen before / already triaged? -> ask the model (validated JSON) -> TriagePolicy decides (the model only advises)
 *   -> ONE transaction: mark event processed, update the ticket WHERE status='OPEN', outbox event (only if the row changed)
 * </pre>
 * Fail safe: when the model is down or keeps answering with invalid JSON, the ticket goes to a human (MODEL_UNAVAILABLE),
 * never to an automatic answer. The model call happens before the transaction.
 */
@Service
public class TriageService {

    public static final String CONSUMER = "ai-ticket-triage";

    private static final Logger log = LoggerFactory.getLogger(TriageService.class);

    private final StructuredLlm structured;
    private final TicketStore store;
    private final ProcessedEvents processed;
    private final OutboxWriter outbox;
    private final TransactionTemplate tx;
    private final AiProperties properties;

    public TriageService(StructuredLlm structured, TicketStore store, ProcessedEvents processed, OutboxWriter outbox,
                         TransactionTemplate tx, AiProperties properties) {
        this.structured = structured;
        this.store = store;
        this.processed = processed;
        this.outbox = outbox;
        this.tx = tx;
        this.properties = properties;
    }

    /** One raw Kafka message from {@code support.ticket.created.v1}. */
    public void onTicketCreated(String json) {
        EventEnvelope<TicketCreated> event = EventParsing.parse(json, TicketCreated.class);
        TicketCreated ticket = event.payload();
        if (ticket == null || ticket.ticketId() == null || ticket.userId() == null || ticket.text() == null
                || ticket.text().isBlank()) {
            throw new PoisonMessageException("TicketCreated with missing fields", null);
        }
        if (processed.isProcessed(CONSUMER, event.eventId())) {
            return;
        }
        if (!store.isOpen(ticket.ticketId())) {
            tx.executeWithoutResult(s -> processed.markProcessed(CONSUMER, event.eventId()));
            return;   // already triaged (or unknown): nothing to do
        }

        TicketTriage model = null;
        Integer promptVersion = null;
        try {
            StructuredResult<TicketTriage> result = structured.call("ticket", ticket.userId(),
                    properties.getStructured().getTicketPromptName(), Map.of("text", PromptSanitizer.oneLine(ticket.text())),
                    answer -> TicketTriageParser.parse(answer, properties.getSupport().getMaxReplyLength()));
            model = result.value();
            promptVersion = result.promptVersion();
        } catch (InvalidOutputException | LlmException e) {
            log.warn("Model triage failed for ticket {} ({}): a human will take it", ticket.ticketId(), e.getMessage());
        }
        TriagePolicy.Decision decision = TriagePolicy.decide(ticket.text(), model, properties.getSupport().getConfidenceThreshold());
        Integer version = promptVersion;

        tx.executeWithoutResult(s -> {
            if (!processed.markProcessed(CONSUMER, event.eventId())) {
                return;   // another instance is handling this exact event
            }
            if (!store.applyTriage(ticket.ticketId(), decision, version)) {
                return;   // triaged meanwhile: do not publish twice
            }
            outbox.append(Topics.TICKET_TRIAGED, EventEnvelope.of(EventTypes.TICKET_TRIAGED, ticket.ticketId().toString(),
                    "ai-service", MDC.get("correlationId"), event.eventId().toString(),
                    new TicketTriaged(ticket.ticketId(), ticket.userId(), decision.category(), decision.priority(),
                            decision.autoReply(), decision.handoff(), decision.handoffReason())));
        });
        log.info("Ticket triaged ticketId={} category={} handoff={} reason={} source={}", ticket.ticketId(), decision.category(),
                decision.handoff(), decision.handoffReason(), decision.source());
    }
}
