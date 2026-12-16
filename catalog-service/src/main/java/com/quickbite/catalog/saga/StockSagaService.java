package com.quickbite.catalog.saga;

import com.quickbite.catalog.api.dto.ItemQuantity;
import com.quickbite.catalog.api.dto.ReservationResponse;
import com.quickbite.catalog.application.InsufficientStockException;
import com.quickbite.catalog.application.InventoryService;
import com.quickbite.common.events.EventEnvelope;
import com.quickbite.common.events.EventTypes;
import com.quickbite.common.events.OrderCancelled;
import com.quickbite.common.events.OrderCreated;
import com.quickbite.common.events.OrderDelivered;
import com.quickbite.common.events.ReleaseStockCommand;
import com.quickbite.common.events.ReserveStockCommand;
import com.quickbite.common.events.StockRejected;
import com.quickbite.common.events.StockReleased;
import com.quickbite.common.events.StockReserved;
import com.quickbite.common.events.Topics;
import com.quickbite.common.messaging.EventParsing;
import com.quickbite.common.messaging.OutboxWriter;
import com.quickbite.common.messaging.ProcessedEvents;
import com.quickbite.common.web.ApiException;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The catalog's part of the order saga (choreography: no central coordinator, each service reacts to events).
 *
 * <ul>
 *   <li>{@code OrderCreated}: reserve stock for the whole order. Answer with {@code StockReserved}, or with
 *       {@code StockRejected} when there really is not enough stock (or an item is unknown).</li>
 *   <li>{@code OrderDelivered}: the order is fulfilled, so the reserved stock is consumed for good (commit).</li>
 *   <li>{@code OrderCancelled}: give the reserved stock back (compensation) and announce {@code StockReleased}.</li>
 * </ul>
 *
 * <p><b>Exactly-once effect from at-least-once delivery.</b> Kafka may deliver an event twice. The reservation itself
 * is idempotent per order (see {@link InventoryService}), and the "event handled" mark is written in the SAME
 * transaction as the outgoing outbox event. If the process dies between the reservation and that transaction, the
 * redelivery repeats the (idempotent) reservation and then records the result once.
 *
 * <p>Not {@code @Transactional}: the reservation runs its own transactions under a Redis lock.
 */
@Service
public class StockSagaService {

    public static final String CONSUMER = "catalog-stock";
    public static final String PRODUCER = "catalog-service";

    private static final Logger log = LoggerFactory.getLogger(StockSagaService.class);

    private final InventoryService inventory;
    private final OutboxWriter outbox;
    private final ProcessedEvents processed;
    private final TransactionTemplate tx;

    public StockSagaService(
            InventoryService inventory, OutboxWriter outbox, ProcessedEvents processed, TransactionTemplate tx) {
        this.inventory = inventory;
        this.outbox = outbox;
        this.processed = processed;
        this.tx = tx;
    }

    /** Entry point: routes one raw Kafka message by its event type. Unknown types are ignored. */
    public void handle(String json) {
        String type = EventParsing.eventType(json);
        switch (type) {
            case EventTypes.ORDER_CREATED -> onOrderCreated(EventParsing.parse(json, OrderCreated.class));
            case EventTypes.ORDER_CANCELLED -> onOrderCancelled(EventParsing.parse(json, OrderCancelled.class));
            case EventTypes.ORDER_DELIVERED -> onOrderDelivered(EventParsing.parse(json, OrderDelivered.class));
            // Orchestration mode: the order's orchestrator sends commands instead of the catalog reacting to events.
            case EventTypes.RESERVE_STOCK -> onReserveStock(EventParsing.parse(json, ReserveStockCommand.class));
            case EventTypes.RELEASE_STOCK -> onReleaseStock(EventParsing.parse(json, ReleaseStockCommand.class));
            default -> log.debug("Ignoring event of type {}", type);
        }
    }

    void onOrderCreated(EventEnvelope<OrderCreated> event) {
        if (processed.isProcessed(CONSUMER, event.eventId())) {
            log.debug("OrderCreated {} already handled", event.eventId());
            return;
        }
        OrderCreated order = event.payload();
        List<ItemQuantity> wanted = order.items().stream()
                .map(i -> new ItemQuantity(i.itemId(), i.qty()))
                .toList();
        reserveAndAnswer(event, order.orderId(), wanted);
    }

    /** Orchestration: same work as {@link #onOrderCreated}, triggered by the orchestrator's command. */
    void onReserveStock(EventEnvelope<ReserveStockCommand> event) {
        if (processed.isProcessed(CONSUMER, event.eventId())) {
            log.debug("ReserveStock {} already handled", event.eventId());
            return;
        }
        ReserveStockCommand command = event.payload();
        List<ItemQuantity> wanted = command.items().stream()
                .map(i -> new ItemQuantity(i.itemId(), i.qty()))
                .toList();
        reserveAndAnswer(event, command.orderId(), wanted);
    }

    /** Reserves the stock and answers with StockReserved or StockRejected (same answer for both trigger styles). */
    private void reserveAndAnswer(EventEnvelope<?> event, UUID orderId, List<ItemQuantity> wanted) {
        String topic;
        EventEnvelope<?> result;
        try {
            ReservationResponse reservation = inventory.reserve(orderId, wanted);
            List<StockReserved.Line> lines = reservation.items().stream()
                    .map(l -> new StockReserved.Line(l.itemId(), l.qty()))
                    .toList();
            topic = Topics.STOCK_RESERVED;
            result = answer(event, EventTypes.STOCK_RESERVED, new StockReserved(orderId, lines));
        } catch (InsufficientStockException e) {
            topic = Topics.STOCK_REJECTED;
            result = answer(event, EventTypes.STOCK_REJECTED,
                    new StockRejected(orderId, e.getMessage(), List.of(e.getItemId())));
        } catch (ApiException e) {
            if (e.getStatus() != HttpStatus.NOT_FOUND) {
                throw e; // e.g. "stock is being updated concurrently": let the retry topic try again later
            }
            topic = Topics.STOCK_REJECTED;
            result = answer(event, EventTypes.STOCK_REJECTED, new StockRejected(orderId, e.getMessage(), List.of()));
        }
        record(event, topic, result);
    }

    /**
     * Orchestration: compensation. Unlike {@link #onOrderCancelled} this ALWAYS answers {@code StockReleased}, also
     * when there was nothing to release, because the orchestrator waits for the answer before it moves on.
     */
    void onReleaseStock(EventEnvelope<ReleaseStockCommand> event) {
        if (processed.isProcessed(CONSUMER, event.eventId())) {
            return;
        }
        UUID orderId = event.payload().orderId();
        String reason = event.payload().reason();
        String note;
        try {
            inventory.release(orderId);
            note = reason;
        } catch (ApiException e) {
            if (e.getStatus() == HttpStatus.NOT_FOUND) {
                note = reason + " (nothing was reserved)";
            } else if (e.getStatus() == HttpStatus.CONFLICT) {
                log.warn("Order {} release requested but its stock is already committed; not released", orderId);
                note = reason + " (stock already committed)";
            } else {
                throw e;
            }
        }
        record(event, Topics.STOCK_RELEASED, answer(event, EventTypes.STOCK_RELEASED, new StockReleased(orderId, note)));
    }

    void onOrderCancelled(EventEnvelope<OrderCancelled> event) {
        if (processed.isProcessed(CONSUMER, event.eventId())) {
            log.debug("OrderCancelled {} already handled", event.eventId());
            return;
        }
        UUID orderId = event.payload().orderId();
        boolean released = false;
        try {
            inventory.release(orderId);
            released = true;
        } catch (ApiException e) {
            if (e.getStatus() == HttpStatus.NOT_FOUND) {
                log.info("Order {} cancelled but it holds no stock reservation; nothing to release", orderId);
            } else if (e.getStatus() == HttpStatus.CONFLICT) {
                log.warn("Order {} cancelled but its stock is already committed; not released", orderId);
            } else {
                throw e;
            }
        }
        if (released) {
            record(event, Topics.STOCK_RELEASED, answer(event, EventTypes.STOCK_RELEASED,
                    new StockReleased(orderId, "Order cancelled: " + event.payload().reason())));
        } else {
            tx.executeWithoutResult(status -> processed.markProcessed(CONSUMER, event.eventId()));
        }
    }

    void onOrderDelivered(EventEnvelope<OrderDelivered> event) {
        if (processed.isProcessed(CONSUMER, event.eventId())) {
            return;
        }
        UUID orderId = event.payload().orderId();
        try {
            inventory.commit(orderId);
        } catch (ApiException e) {
            if (e.getStatus() == HttpStatus.NOT_FOUND) {
                log.warn("Order {} delivered but it holds no stock reservation; nothing to commit", orderId);
            } else {
                throw e; // e.g. the stock was already released: surfaces in the retry topics and the DLQ
            }
        }
        tx.executeWithoutResult(status -> processed.markProcessed(CONSUMER, event.eventId()));
    }

    /** One transaction: mark the incoming event handled and write the outgoing event. A duplicate does nothing. */
    private void record(EventEnvelope<?> incoming, String topic, EventEnvelope<?> outgoing) {
        tx.executeWithoutResult(status -> {
            if (processed.markProcessed(CONSUMER, incoming.eventId())) {
                outbox.append(topic, outgoing);
            }
        });
    }

    private static <T> EventEnvelope<T> answer(EventEnvelope<?> cause, String type, T payload) {
        return EventEnvelope.of(type, cause.aggregateId(), PRODUCER, cause.correlationId(),
                cause.eventId().toString(), payload);
    }
}
