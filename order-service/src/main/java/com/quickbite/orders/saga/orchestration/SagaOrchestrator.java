package com.quickbite.orders.saga.orchestration;

import com.quickbite.common.events.ChargePaymentCommand;
import com.quickbite.common.events.EventEnvelope;
import com.quickbite.common.events.EventTypes;
import com.quickbite.common.events.OrderCreated;
import com.quickbite.common.events.PaymentCompleted;
import com.quickbite.common.events.PaymentFailed;
import com.quickbite.common.events.PaymentRefunded;
import com.quickbite.common.events.RefundPaymentCommand;
import com.quickbite.common.events.ReleaseStockCommand;
import com.quickbite.common.events.ReserveStockCommand;
import com.quickbite.common.events.StockRejected;
import com.quickbite.common.events.StockReleased;
import com.quickbite.common.events.StockReserved;
import com.quickbite.common.events.Topics;
import com.quickbite.common.messaging.EventParsing;
import com.quickbite.common.messaging.OutboxWriter;
import com.quickbite.common.messaging.ProcessedEvents;
import com.quickbite.orders.application.OrderEvents;
import com.quickbite.orders.config.SagaProperties;
import com.quickbite.orders.domain.Order;
import com.quickbite.orders.domain.OrderRepository;
import com.quickbite.orders.domain.OrderStatus;
import com.quickbite.orders.saga.OrderSagaService;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The saga ORCHESTRATOR: one place that knows the whole order flow and tells the other services what to do by sending
 * commands. (Choreography, the other mode, has no such place: every service reacts to events on its own.)
 *
 * <pre>
 * OrderCreated        -> send ReserveStock                              state STOCK_PENDING
 * StockReserved       -> send ChargePayment                             state PAYMENT_PENDING
 * StockRejected       -> order REJECTED                                 state REJECTED
 * PaymentCompleted    -> order CONFIRMED                                state COMPLETED
 * PaymentFailed       -> order CANCELLED, send ReleaseStock             state RELEASE_PENDING
 * StockReleased       ->                                                state CANCELLED
 *
 * Compensation when a payment may exist (customer cancelled, or a step timed out), in REVERSE order of the steps:
 *   send RefundPayment  (state REFUND_PENDING)  -> PaymentRefunded -> send ReleaseStock (RELEASE_PENDING) -> StockReleased -> CANCELLED
 * </pre>
 *
 * <p><b>Where the order status comes from.</b> The customer can cancel a PENDING order at any moment. The orchestrator
 * does not listen for that: whenever a reply arrives it looks at the order. If the order is no longer PENDING the
 * customer cancelled, so instead of moving forward the saga compensates. That closes the race of choreography
 * (a payment completing for an order the customer just cancelled is refunded and the stock released).
 *
 * <p><b>Timeouts.</b> Every waiting state has a deadline. A forward step that times out starts compensation (we cannot
 * know whether the other service did its work, and compensation commands are safe to send twice). A compensation step
 * that times out is sent again, and after {@code maxCompensationAttempts} the saga is marked STUCK and logged as an error.
 *
 * <p><b>Late replies.</b> A reply that arrives after the saga moved on (for example StockReserved after a timeout) is
 * answered with the matching compensation command again, so nothing stays reserved or charged by accident.
 *
 * <p>Every handler is ONE transaction: "event handled" mark, saga row (locked with FOR UPDATE), order change and the
 * outgoing outbox commands commit together or not at all. An exception rolls everything back and the retry topics try
 * again (for example when a reply overtakes the OrderCreated that starts the saga).
 */
@Service
@ConditionalOnProperty(name = "app.saga.mode", havingValue = "orchestration")
public class SagaOrchestrator {

    public static final String CONSUMER = "order-orchestrator";
    private static final int TIMEOUT_BATCH = 20;

    private static final Logger log = LoggerFactory.getLogger(SagaOrchestrator.class);

    private final SagaRepository sagas;
    private final OrderRepository orders;
    private final OutboxWriter outbox;
    private final ProcessedEvents processed;
    private final TransactionTemplate tx;
    private final SagaProperties properties;
    private final Clock clock;

    @Autowired
    public SagaOrchestrator(SagaRepository sagas, OrderRepository orders, OutboxWriter outbox,
                            ProcessedEvents processed, TransactionTemplate tx, SagaProperties properties) {
        this(sagas, orders, outbox, processed, tx, properties, Clock.systemUTC());
    }

    /** Tests pass their own clock. */
    SagaOrchestrator(SagaRepository sagas, OrderRepository orders, OutboxWriter outbox, ProcessedEvents processed,
                     TransactionTemplate tx, SagaProperties properties, Clock clock) {
        this.sagas = sagas;
        this.orders = orders;
        this.outbox = outbox;
        this.processed = processed;
        this.tx = tx;
        this.properties = properties;
        this.clock = clock;
    }

    /** Routes one raw Kafka message by its event type. */
    public void handle(String json) {
        String type = EventParsing.eventType(json);
        switch (type) {
            case EventTypes.ORDER_CREATED -> start(EventParsing.parse(json, OrderCreated.class));
            case EventTypes.STOCK_RESERVED -> onStockReserved(EventParsing.parse(json, StockReserved.class));
            case EventTypes.STOCK_REJECTED -> onStockRejected(EventParsing.parse(json, StockRejected.class));
            case EventTypes.PAYMENT_COMPLETED -> onPaymentCompleted(EventParsing.parse(json, PaymentCompleted.class));
            case EventTypes.PAYMENT_FAILED -> onPaymentFailed(EventParsing.parse(json, PaymentFailed.class));
            case EventTypes.PAYMENT_REFUNDED -> onPaymentRefunded(EventParsing.parse(json, PaymentRefunded.class));
            case EventTypes.STOCK_RELEASED -> onStockReleased(EventParsing.parse(json, StockReleased.class));
            default -> log.debug("Ignoring event of type {}", type);
        }
    }

    // ------------------------------------------------------------------ forward steps

    void start(EventEnvelope<OrderCreated> event) {
        OrderCreated created = event.payload();
        tx.executeWithoutResult(status -> {
            if (!processed.markProcessed(CONSUMER, event.eventId())) {
                return;
            }
            Instant now = clock.instant();
            SagaInstance saga = new SagaInstance(created.orderId(), SagaState.STOCK_PENDING, created.customerId(),
                    created.totalAmount(), created.currency(), created.paymentMethod(), event.correlationId(),
                    0, now.plus(properties.stepTimeout()), now, now);
            if (!sagas.insertIfAbsent(saga)) {
                log.info("Saga for order {} already exists: ignoring the duplicate OrderCreated", created.orderId());
                return;
            }
            List<ReserveStockCommand.Line> lines = created.items().stream()
                    .map(i -> new ReserveStockCommand.Line(i.itemId(), i.qty()))
                    .toList();
            sendCommand(saga, EventTypes.RESERVE_STOCK, new ReserveStockCommand(created.orderId(), lines));
        });
    }

    void onStockReserved(EventEnvelope<StockReserved> event) {
        inSaga(event, event.payload().orderId(), (saga, now) -> {
            switch (saga.state()) {
                case STOCK_PENDING -> {
                    Order order = loadOrder(saga.orderId());
                    if (order.getStatus() != OrderStatus.PENDING) {
                        compensate(saga, order, "Order cancelled", false, now);   // customer cancelled meanwhile
                    } else {
                        sendCommand(saga, EventTypes.CHARGE_PAYMENT, new ChargePaymentCommand(saga.orderId(),
                                saga.customerId(), saga.totalAmount(), saga.currency(), saga.paymentMethod()));
                        sagas.update(saga.moveTo(SagaState.PAYMENT_PENDING, now.plus(properties.stepTimeout()), now));
                    }
                }
                case RELEASE_PENDING, CANCELLED -> {
                    log.warn("Late StockReserved for order {} in state {}: releasing again", saga.orderId(), saga.state());
                    sendCommand(saga, EventTypes.RELEASE_STOCK,
                            new ReleaseStockCommand(saga.orderId(), "Late reservation after cancellation"));
                }
                default -> log.info("StockReserved for order {} in state {}: ignored", saga.orderId(), saga.state());
            }
        });
    }

    void onStockRejected(EventEnvelope<StockRejected> event) {
        inSaga(event, event.payload().orderId(), (saga, now) -> {
            if (saga.state() != SagaState.STOCK_PENDING) {
                log.info("StockRejected for order {} in state {}: ignored", saga.orderId(), saga.state());
                return;
            }
            Order order = loadOrder(saga.orderId());
            if (order.getStatus() == OrderStatus.PENDING) {
                String reason = "Out of stock: " + event.payload().reason();
                order.transitionTo(OrderStatus.REJECTED, reason, now);
                orders.saveAndFlush(order);
                outbox.append(Topics.ORDER_REJECTED, OrderEvents.rejected(order, reason, saga.correlationId()));
                sagas.update(saga.moveTo(SagaState.REJECTED, null, now));
            } else {
                // The customer cancelled in the meantime and nothing was reserved: nothing to undo.
                sagas.update(saga.moveTo(SagaState.CANCELLED, null, now));
            }
        });
    }

    void onPaymentCompleted(EventEnvelope<PaymentCompleted> event) {
        inSaga(event, event.payload().orderId(), (saga, now) -> {
            switch (saga.state()) {
                case PAYMENT_PENDING -> {
                    Order order = loadOrder(saga.orderId());
                    if (order.getStatus() == OrderStatus.PENDING) {
                        order.transitionTo(OrderStatus.CONFIRMED, "Payment completed", now);
                        orders.saveAndFlush(order);
                        outbox.append(Topics.ORDER_CONFIRMED, OrderEvents.confirmed(
                                order, now.plus(OrderSagaService.DELIVERY_ESTIMATE),
                                saga.correlationId()));
                        sagas.update(saga.moveTo(SagaState.COMPLETED, null, now));
                    } else {
                        compensate(saga, order, "Order cancelled", true, now);   // paid, but the customer cancelled
                    }
                }
                case RELEASE_PENDING, CANCELLED -> {
                    log.warn("Late PaymentCompleted for order {} in state {}: refunding again",
                            saga.orderId(), saga.state());
                    sendCommand(saga, EventTypes.REFUND_PAYMENT,
                            new RefundPaymentCommand(saga.orderId(), "Late payment after cancellation"));
                }
                default -> log.info("PaymentCompleted for order {} in state {}: ignored", saga.orderId(), saga.state());
            }
        });
    }

    void onPaymentFailed(EventEnvelope<PaymentFailed> event) {
        inSaga(event, event.payload().orderId(), (saga, now) -> {
            if (saga.state() != SagaState.PAYMENT_PENDING) {
                log.info("PaymentFailed for order {} in state {}: ignored", saga.orderId(), saga.state());
                return;
            }
            // Nothing was charged, but the stock is still reserved: release it (and cancel the order).
            compensate(saga, loadOrder(saga.orderId()), "Payment failed: " + event.payload().reason(), false, now);
        });
    }

    // ------------------------------------------------------------------ compensation steps

    void onPaymentRefunded(EventEnvelope<PaymentRefunded> event) {
        inSaga(event, event.payload().orderId(), (saga, now) -> {
            if (saga.state() != SagaState.REFUND_PENDING) {
                log.info("PaymentRefunded for order {} in state {}: ignored", saga.orderId(), saga.state());
                return;
            }
            sendCommand(saga, EventTypes.RELEASE_STOCK, new ReleaseStockCommand(saga.orderId(), "Compensation"));
            sagas.update(saga.moveTo(SagaState.RELEASE_PENDING, now.plus(properties.stepTimeout()), now));
        });
    }

    void onStockReleased(EventEnvelope<StockReleased> event) {
        inSaga(event, event.payload().orderId(), (saga, now) -> {
            if (saga.state() != SagaState.RELEASE_PENDING) {
                log.info("StockReleased for order {} in state {}: ignored", saga.orderId(), saga.state());
                return;
            }
            sagas.update(saga.moveTo(SagaState.CANCELLED, null, now));
        });
    }

    /**
     * Starts compensation: cancels the order if it is still PENDING (a customer cancel already did it otherwise), then
     * sends the first undo command. {@code mayHavePayment}: refund first, stock second; else just release the stock.
     */
    private void compensate(SagaInstance saga, Order order, String reason, boolean mayHavePayment, Instant now) {
        if (order.getStatus() == OrderStatus.PENDING) {
            order.transitionTo(OrderStatus.CANCELLED, reason, now);
            orders.saveAndFlush(order);
            outbox.append(Topics.ORDER_CANCELLED, OrderEvents.cancelled(order, reason, now, saga.correlationId()));
        }
        Instant deadline = now.plus(properties.stepTimeout());
        if (mayHavePayment) {
            sendCommand(saga, EventTypes.REFUND_PAYMENT, new RefundPaymentCommand(saga.orderId(), reason));
            sagas.update(saga.moveTo(SagaState.REFUND_PENDING, deadline, now));
        } else {
            sendCommand(saga, EventTypes.RELEASE_STOCK, new ReleaseStockCommand(saga.orderId(), reason));
            sagas.update(saga.moveTo(SagaState.RELEASE_PENDING, deadline, now));
        }
    }

    // ------------------------------------------------------------------ timeouts

    /** Called by the scheduler. Handles every saga whose step has waited too long. @return how many were handled */
    public int processTimeouts() {
        List<UUID> due = sagas.findTimedOut(clock.instant(), TIMEOUT_BATCH);
        int handled = 0;
        for (UUID orderId : due) {
            try {
                // One transaction per saga: a problem with one order must not block the others.
                Boolean done = tx.execute(status -> applyTimeout(orderId));
                if (Boolean.TRUE.equals(done)) {
                    handled++;
                }
            } catch (RuntimeException e) {
                log.error("Could not apply the timeout of the saga of order {}", orderId, e);
            }
        }
        return handled;
    }

    private boolean applyTimeout(UUID orderId) {
        Instant now = clock.instant();
        SagaInstance saga = sagas.lock(orderId).orElse(null);
        // Re-check under the lock: a reply or another instance may have handled it since the scan.
        if (saga == null || saga.deadline() == null || !saga.deadline().isBefore(now) || saga.state().isFinished()) {
            return false;
        }
        switch (saga.state()) {
            case STOCK_PENDING -> {
                log.warn("Saga of order {} timed out waiting for the stock reservation: compensating", orderId);
                compensate(saga, loadOrder(orderId), "Stock reservation timed out", false, now);
            }
            case PAYMENT_PENDING -> {
                log.warn("Saga of order {} timed out waiting for the payment: compensating", orderId);
                compensate(saga, loadOrder(orderId), "Payment timed out", true, now);
            }
            case REFUND_PENDING, RELEASE_PENDING -> retryCompensation(saga, now);
            default -> {
                return false;
            }
        }
        return true;
    }

    private void retryCompensation(SagaInstance saga, Instant now) {
        if (saga.attempts() + 1 >= properties.maxCompensationAttempts()) {
            log.error("Saga of order {} is STUCK: {} never answered after {} attempts. Needs a human.",
                    saga.orderId(), saga.state(), properties.maxCompensationAttempts());
            sagas.update(saga.moveTo(SagaState.STUCK, null, now));
            return;
        }
        log.warn("Saga of order {} still waits in {}: sending the command again (attempt {})",
                saga.orderId(), saga.state(), saga.attempts() + 2);
        if (saga.state() == SagaState.REFUND_PENDING) {
            sendCommand(saga, EventTypes.REFUND_PAYMENT, new RefundPaymentCommand(saga.orderId(), "Retry"));
        } else {
            sendCommand(saga, EventTypes.RELEASE_STOCK, new ReleaseStockCommand(saga.orderId(), "Retry"));
        }
        sagas.update(saga.retry(now.plus(properties.stepTimeout()), now));
    }

    // ------------------------------------------------------------------ helpers

    private interface SagaStep {
        void apply(SagaInstance saga, Instant now);
    }

    /** One transaction: dedupe mark + locked saga + the step. An unknown saga throws (the reply came too early: retry). */
    private void inSaga(EventEnvelope<?> event, UUID orderId, SagaStep step) {
        tx.executeWithoutResult(status -> {
            if (!processed.markProcessed(CONSUMER, event.eventId())) {
                return;
            }
            SagaInstance saga = sagas.lock(orderId)
                    .orElseThrow(() -> new IllegalStateException("No saga yet for order " + orderId));
            step.apply(saga, clock.instant());
        });
    }

    private void sendCommand(SagaInstance saga, String type, Object payload) {
        outbox.append(Topics.SAGA_COMMAND, EventEnvelope.of(
                type, saga.orderId().toString(), OrderEvents.PRODUCER, saga.correlationId(), null, payload));
    }

    private Order loadOrder(UUID orderId) {
        return orders.findById(orderId)
                .orElseThrow(() -> new IllegalStateException("Saga for unknown order " + orderId));
    }
}
