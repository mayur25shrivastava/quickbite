package com.quickbite.payment.saga;

import com.quickbite.common.events.ChargePaymentCommand;
import com.quickbite.common.events.EventEnvelope;
import com.quickbite.common.events.EventTypes;
import com.quickbite.common.events.OrderCancelled;
import com.quickbite.common.events.OrderCreated;
import com.quickbite.common.events.PaymentCompleted;
import com.quickbite.common.events.PaymentFailed;
import com.quickbite.common.events.PaymentRefunded;
import com.quickbite.common.events.RefundPaymentCommand;
import com.quickbite.common.events.StockReserved;
import com.quickbite.common.events.Topics;
import com.quickbite.common.messaging.EventParsing;
import com.quickbite.common.messaging.OutboxWriter;
import com.quickbite.common.messaging.ProcessedEvents;
import com.quickbite.payment.gateway.ChargeResult;
import com.quickbite.payment.gateway.PaymentGateway;
import com.quickbite.payment.store.Payment;
import com.quickbite.payment.store.PaymentRequest;
import com.quickbite.payment.store.PaymentStatus;
import com.quickbite.payment.store.PaymentStore;
import java.math.BigDecimal;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The payment service's part of the order saga.
 *
 * <ul>
 *   <li>{@code OrderCreated}: remember what has to be paid (amount, token).</li>
 *   <li>{@code StockReserved}: charge. Answer {@code PaymentCompleted} or {@code PaymentFailed}.</li>
 *   <li>{@code OrderCancelled}: compensate. Refund a completed payment ({@code PaymentRefunded}); if nothing was
 *       charged yet, remember the cancellation so a late StockReserved does not charge.</li>
 * </ul>
 *
 * <p>The slow call to the gateway happens outside any database transaction. The payment row, the "event handled" mark
 * and the outgoing outbox event are then written in ONE short transaction. A crash after the gateway call but before
 * that transaction only repeats the call on redelivery, and the gateway answers idempotently per order id.
 */
@Service
public class PaymentSagaService {

    public static final String CONSUMER = "payment-service";
    public static final String PRODUCER = "payment-service";
    static final String DEFAULT_METHOD = "tok_success";

    private static final Logger log = LoggerFactory.getLogger(PaymentSagaService.class);

    private final PaymentStore store;
    private final PaymentGateway gateway;
    private final OutboxWriter outbox;
    private final ProcessedEvents processed;
    private final TransactionTemplate tx;

    public PaymentSagaService(
            PaymentStore store,
            PaymentGateway gateway,
            OutboxWriter outbox,
            ProcessedEvents processed,
            TransactionTemplate tx) {
        this.store = store;
        this.gateway = gateway;
        this.outbox = outbox;
        this.processed = processed;
        this.tx = tx;
    }

    public void handle(String json) {
        String type = EventParsing.eventType(json);
        switch (type) {
            case EventTypes.ORDER_CREATED -> onOrderCreated(EventParsing.parse(json, OrderCreated.class));
            case EventTypes.STOCK_RESERVED -> onStockReserved(EventParsing.parse(json, StockReserved.class));
            case EventTypes.ORDER_CANCELLED -> onOrderCancelled(EventParsing.parse(json, OrderCancelled.class));
            // Orchestration mode: the order's orchestrator sends commands instead of this service reacting to events.
            case EventTypes.CHARGE_PAYMENT -> onChargePayment(EventParsing.parse(json, ChargePaymentCommand.class));
            case EventTypes.REFUND_PAYMENT -> onRefundPayment(EventParsing.parse(json, RefundPaymentCommand.class));
            default -> log.debug("Ignoring event of type {}", type);
        }
    }

    void onOrderCreated(EventEnvelope<OrderCreated> event) {
        OrderCreated order = event.payload();
        String method = (order.paymentMethod() == null || order.paymentMethod().isBlank())
                ? DEFAULT_METHOD : order.paymentMethod();
        tx.executeWithoutResult(status -> {
            if (processed.markProcessed(CONSUMER, event.eventId())) {
                store.saveRequest(new PaymentRequest(
                        order.orderId(), order.customerId(), order.totalAmount(), order.currency(), method));
            }
        });
    }

    void onStockReserved(EventEnvelope<StockReserved> event) {
        if (processed.isProcessed(CONSUMER, event.eventId())) {
            return;
        }
        UUID orderId = event.payload().orderId();

        if (store.isCancelled(orderId)) {
            log.info("Order {} was cancelled before its stock reservation arrived; not charging", orderId);
            markOnly(event);
            return;
        }
        if (store.findPayment(orderId).isPresent()) {
            log.info("Order {} already has a payment; ignoring the extra StockReserved", orderId);
            markOnly(event);
            return;
        }
        PaymentRequest request = store.findRequest(orderId)
                .orElseThrow(() -> new PaymentRequestNotFoundException(orderId));

        chargeAndAnswer(event, orderId, request.amount(), request.currency(), request.method());
    }

    /** Orchestration: the command carries everything needed to charge, so no earlier OrderCreated is required. */
    void onChargePayment(EventEnvelope<ChargePaymentCommand> event) {
        if (processed.isProcessed(CONSUMER, event.eventId())) {
            return;
        }
        ChargePaymentCommand command = event.payload();
        UUID orderId = command.orderId();
        if (store.isCancelled(orderId)) {
            log.info("Order {} was already refunded/cancelled before its charge command arrived; not charging", orderId);
            markOnly(event);
            return;
        }
        if (store.findPayment(orderId).isPresent()) {
            log.info("Order {} already has a payment; ignoring the extra ChargePayment", orderId);
            markOnly(event);
            return;
        }
        String method = (command.method() == null || command.method().isBlank()) ? DEFAULT_METHOD : command.method();
        chargeAndAnswer(event, orderId, command.amount(), command.currency(), method);
    }

    /** Charges (outside any transaction), then records the payment and the answer in ONE short transaction. */
    private void chargeAndAnswer(EventEnvelope<?> event, UUID orderId, BigDecimal amount, String currency, String method) {
        // Outside any transaction: this call may be slow. GatewayException (temporary) propagates -> retry topic.
        ChargeResult result = gateway.charge(orderId.toString(), amount, currency, method);

        Payment payment = new Payment(
                UUID.randomUUID(), orderId, amount, currency, method,
                result.approved() ? PaymentStatus.COMPLETED : PaymentStatus.FAILED,
                result.approved() ? null : result.reason());

        tx.executeWithoutResult(status -> {
            if (!processed.markProcessed(CONSUMER, event.eventId())) {
                return;
            }
            store.insertPayment(payment);
            if (result.approved()) {
                outbox.append(Topics.PAYMENT_COMPLETED, answer(event, EventTypes.PAYMENT_COMPLETED,
                        new PaymentCompleted(orderId, payment.id(), payment.amount(), payment.method())));
            } else {
                outbox.append(Topics.PAYMENT_FAILED, answer(event, EventTypes.PAYMENT_FAILED,
                        new PaymentFailed(orderId, result.reason())));
            }
        });
    }

    /**
     * Orchestration: compensation. ALWAYS answers {@code PaymentRefunded}: with the payment's id and amount when a
     * completed payment was paid back (or had been already), with {@code paymentId == null} and amount 0 when nothing
     * was ever charged. In the second case the order is remembered as cancelled, so a charge command that is still on
     * its way does not charge afterwards.
     */
    void onRefundPayment(EventEnvelope<RefundPaymentCommand> event) {
        if (processed.isProcessed(CONSUMER, event.eventId())) {
            return;
        }
        UUID orderId = event.payload().orderId();
        Optional<Payment> payment = store.findPayment(orderId)
                .filter(p -> p.status() == PaymentStatus.COMPLETED || p.status() == PaymentStatus.REFUNDED);

        if (payment.isPresent()) {
            Payment paid = payment.get();
            if (paid.status() == PaymentStatus.COMPLETED) {
                gateway.refund(orderId.toString(), paid.amount(), paid.currency());
            }
            tx.executeWithoutResult(status -> {
                if (processed.markProcessed(CONSUMER, event.eventId())) {
                    store.markRefunded(orderId);   // 0 rows when it was refunded before: fine, we still answer
                    outbox.append(Topics.PAYMENT_REFUNDED, answer(event, EventTypes.PAYMENT_REFUNDED,
                            new PaymentRefunded(orderId, paid.id(), paid.amount())));
                }
            });
            return;
        }
        tx.executeWithoutResult(status -> {
            if (processed.markProcessed(CONSUMER, event.eventId())) {
                store.markCancelled(orderId);
                outbox.append(Topics.PAYMENT_REFUNDED, answer(event, EventTypes.PAYMENT_REFUNDED,
                        new PaymentRefunded(orderId, null, BigDecimal.ZERO)));
            }
        });
    }

    void onOrderCancelled(EventEnvelope<OrderCancelled> event) {
        if (processed.isProcessed(CONSUMER, event.eventId())) {
            return;
        }
        UUID orderId = event.payload().orderId();
        Optional<Payment> payment = store.findPayment(orderId);

        if (payment.isPresent() && payment.get().status() == PaymentStatus.COMPLETED) {
            Payment paid = payment.get();
            gateway.refund(orderId.toString(), paid.amount(), paid.currency());
            tx.executeWithoutResult(status -> {
                if (processed.markProcessed(CONSUMER, event.eventId()) && store.markRefunded(orderId) == 1) {
                    outbox.append(Topics.PAYMENT_REFUNDED, answer(event, EventTypes.PAYMENT_REFUNDED,
                            new PaymentRefunded(orderId, paid.id(), paid.amount())));
                }
            });
            return;
        }
        tx.executeWithoutResult(status -> {
            if (processed.markProcessed(CONSUMER, event.eventId()) && payment.isEmpty()) {
                // Nothing charged yet: make sure a StockReserved that arrives later does not charge this order.
                store.markCancelled(orderId);
            }
        });
    }

    private void markOnly(EventEnvelope<?> event) {
        tx.executeWithoutResult(status -> processed.markProcessed(CONSUMER, event.eventId()));
    }

    private static <T> EventEnvelope<T> answer(EventEnvelope<?> cause, String type, T payload) {
        return EventEnvelope.of(type, cause.aggregateId(), PRODUCER, cause.correlationId(),
                cause.eventId().toString(), payload);
    }
}
