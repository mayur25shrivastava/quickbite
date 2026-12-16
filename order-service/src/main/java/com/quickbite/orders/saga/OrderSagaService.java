package com.quickbite.orders.saga;

import com.quickbite.common.events.EventEnvelope;
import com.quickbite.common.events.EventTypes;
import com.quickbite.common.events.CourierAssigned;
import com.quickbite.common.events.OrderDelivered;
import com.quickbite.common.events.OrderPickedUp;
import com.quickbite.common.events.PaymentCompleted;
import com.quickbite.common.events.PaymentFailed;
import com.quickbite.common.events.StockRejected;
import com.quickbite.common.events.Topics;
import com.quickbite.common.messaging.EventParsing;
import com.quickbite.common.messaging.OutboxWriter;
import com.quickbite.common.messaging.ProcessedEvents;
import com.quickbite.orders.application.OrderEvents;
import com.quickbite.orders.domain.Order;
import com.quickbite.orders.domain.OrderRepository;
import com.quickbite.orders.domain.OrderStatus;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The order service's part of the saga: it listens to what the other services report and moves the order.
 *
 * <pre>
 * StockRejected    : PENDING -&gt; REJECTED                      (+ OrderRejected)
 * PaymentFailed    : PENDING -&gt; CANCELLED                     (+ OrderCancelled; catalog releases the stock)
 * PaymentCompleted : PENDING -&gt; CONFIRMED                     (+ OrderConfirmed)
 * CourierAssigned / OrderPickedUp / OrderDelivered : CONFIRMED -&gt; ASSIGNED -&gt; PICKED_UP -&gt; DELIVERED
 * </pre>
 *
 * <p>Each handler is ONE transaction: the "event handled" mark, the status change and the outgoing outbox event
 * commit together or not at all. An event for an order that is no longer PENDING (for example the customer cancelled
 * in the meantime) changes nothing.
 *
 * <p>Known race, kept on purpose and fixed by orchestration in Phase 5: if the customer cancels while payment is still
 * being processed, a PaymentCompleted can arrive for a CANCELLED order. The order then announces the cancellation
 * again so the payment service refunds and the catalog releases (both are idempotent).
 */
@Service
public class OrderSagaService {

    public static final String CONSUMER = "order-saga";
    public static final Duration DELIVERY_ESTIMATE = Duration.ofMinutes(30);

    private static final Logger log = LoggerFactory.getLogger(OrderSagaService.class);

    private final OrderRepository orders;
    private final OutboxWriter outbox;
    private final ProcessedEvents processed;
    private final TransactionTemplate tx;

    public OrderSagaService(
            OrderRepository orders, OutboxWriter outbox, ProcessedEvents processed, TransactionTemplate tx) {
        this.orders = orders;
        this.outbox = outbox;
        this.processed = processed;
        this.tx = tx;
    }

    public void handle(String json) {
        String type = EventParsing.eventType(json);
        switch (type) {
            case EventTypes.STOCK_REJECTED -> onStockRejected(EventParsing.parse(json, StockRejected.class));
            case EventTypes.PAYMENT_FAILED -> onPaymentFailed(EventParsing.parse(json, PaymentFailed.class));
            case EventTypes.PAYMENT_COMPLETED -> onPaymentCompleted(EventParsing.parse(json, PaymentCompleted.class));
            case EventTypes.COURIER_ASSIGNED -> onDeliveryStep(EventParsing.parse(json, CourierAssigned.class),
                    event -> event.payload().orderId(), OrderStatus.CONFIRMED, OrderStatus.ASSIGNED, "Courier assigned");
            case EventTypes.ORDER_PICKED_UP -> onDeliveryStep(EventParsing.parse(json, OrderPickedUp.class),
                    event -> event.payload().orderId(), OrderStatus.ASSIGNED, OrderStatus.PICKED_UP, "Picked up");
            case EventTypes.ORDER_DELIVERED -> onDeliveryStep(EventParsing.parse(json, OrderDelivered.class),
                    event -> event.payload().orderId(), OrderStatus.PICKED_UP, OrderStatus.DELIVERED, "Delivered");
            default -> log.debug("Ignoring event of type {}", type);
        }
    }

    void onStockRejected(EventEnvelope<StockRejected> event) {
        UUID orderId = event.payload().orderId();
        tx.executeWithoutResult(status -> {
            if (!processed.markProcessed(CONSUMER, event.eventId())) {
                return;
            }
            Order order = load(orderId);
            if (order.getStatus() != OrderStatus.PENDING) {
                log.info("StockRejected for order {} in status {}: ignored", orderId, order.getStatus());
                return;
            }
            String reason = "Out of stock: " + event.payload().reason();
            order.transitionTo(OrderStatus.REJECTED, reason, Instant.now());
            orders.saveAndFlush(order);
            outbox.append(Topics.ORDER_REJECTED, OrderEvents.rejected(order, reason, event.correlationId()));
        });
    }

    void onPaymentFailed(EventEnvelope<PaymentFailed> event) {
        UUID orderId = event.payload().orderId();
        tx.executeWithoutResult(status -> {
            if (!processed.markProcessed(CONSUMER, event.eventId())) {
                return;
            }
            Order order = load(orderId);
            if (order.getStatus() != OrderStatus.PENDING) {
                log.info("PaymentFailed for order {} in status {}: ignored", orderId, order.getStatus());
                return;
            }
            Instant now = Instant.now();
            String reason = "Payment failed: " + event.payload().reason();
            order.transitionTo(OrderStatus.CANCELLED, reason, now);
            orders.saveAndFlush(order);
            // The compensation: this event makes the catalog release the stock it reserved for the order.
            outbox.append(Topics.ORDER_CANCELLED, OrderEvents.cancelled(order, reason, now, event.correlationId()));
        });
    }

    void onPaymentCompleted(EventEnvelope<PaymentCompleted> event) {
        UUID orderId = event.payload().orderId();
        tx.executeWithoutResult(status -> {
            if (!processed.markProcessed(CONSUMER, event.eventId())) {
                return;
            }
            Order order = load(orderId);
            Instant now = Instant.now();
            if (order.getStatus() == OrderStatus.PENDING) {
                order.transitionTo(OrderStatus.CONFIRMED, "Payment completed", now);
                orders.saveAndFlush(order);
                outbox.append(Topics.ORDER_CONFIRMED,
                        OrderEvents.confirmed(order, now.plus(DELIVERY_ESTIMATE), event.correlationId()));
            } else if (order.getStatus() == OrderStatus.CANCELLED) {
                log.warn("Payment completed for already cancelled order {}: announcing the cancellation again", orderId);
                outbox.append(Topics.ORDER_CANCELLED, OrderEvents.cancelled(
                        order, "Cancelled before the payment completed", now, event.correlationId()));
            } else {
                log.info("PaymentCompleted for order {} in status {}: ignored", orderId, order.getStatus());
            }
        });
    }

    /**
     * Delivery events move the order one step: {@code expected} -> {@code target}. The delivery service is the source of
     * truth for these steps, and the three events travel on different topics, so one may arrive before the one it
     * follows. Rules:
     * <ul>
     *   <li>order already in {@code target} or further along, or cancelled/rejected: ignore (a duplicate or a late event)</li>
     *   <li>order still before {@code expected} (the earlier event has not been applied yet): throw, so the retry topic
     *       delivers this event again later</li>
     * </ul>
     */
    private <P> void onDeliveryStep(
            EventEnvelope<P> event,
            Function<EventEnvelope<P>, UUID> orderIdOf,
            OrderStatus expected,
            OrderStatus target,
            String reason) {
        UUID orderId = orderIdOf.apply(event);
        tx.executeWithoutResult(status -> {
            if (!processed.markProcessed(CONSUMER, event.eventId())) {
                return;
            }
            Order order = load(orderId);
            OrderStatus current = order.getStatus();
            if (current == expected) {
                order.transitionTo(target, reason, Instant.now());
                orders.saveAndFlush(order);
            } else if (isBefore(current, expected)) {
                throw new IllegalStateException("Order " + orderId + " is " + current + ", cannot apply " + target
                        + " yet (waiting for an earlier event)");
            } else {
                log.info("Delivery event {} for order {} in status {}: ignored", target, orderId, current);
            }
        });
    }

    /** True for the statuses that come strictly before {@code reference} on the happy path. */
    private static boolean isBefore(OrderStatus status, OrderStatus reference) {
        List<OrderStatus> path = List.of(
                OrderStatus.PENDING, OrderStatus.CONFIRMED, OrderStatus.ASSIGNED, OrderStatus.PICKED_UP,
                OrderStatus.DELIVERED);
        int a = path.indexOf(status);
        int b = path.indexOf(reference);
        return a >= 0 && b >= 0 && a < b;
    }

    private Order load(UUID orderId) {
        // Unknown order: the exception rolls the transaction back (including the "handled" mark) and the message is
        // retried through the retry topics, then dead-lettered if it never appears.
        return orders.findById(orderId)
                .orElseThrow(() -> new IllegalStateException("Saga event for unknown order " + orderId));
    }
}
