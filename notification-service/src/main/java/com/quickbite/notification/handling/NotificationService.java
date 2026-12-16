package com.quickbite.notification.handling;

import com.quickbite.common.events.CourierAssigned;
import com.quickbite.common.events.EventEnvelope;
import com.quickbite.common.events.EventTypes;
import com.quickbite.common.events.OrderCancelled;
import com.quickbite.common.events.OrderConfirmed;
import com.quickbite.common.events.OrderCreated;
import com.quickbite.common.events.OrderDelivered;
import com.quickbite.common.events.OrderPickedUp;
import com.quickbite.common.events.OrderRejected;
import com.quickbite.common.events.PaymentCompleted;
import com.quickbite.common.events.PaymentFailed;
import com.quickbite.common.events.PaymentRefunded;
import com.quickbite.common.messaging.EventParsing;
import com.quickbite.common.messaging.ProcessedEvents;
import com.quickbite.notification.handling.NotificationTemplates.Content;
import com.quickbite.notification.handling.NotificationTemplates.Details;
import com.quickbite.notification.store.Channel;
import com.quickbite.notification.store.Notification;
import com.quickbite.notification.store.NotificationStatus;
import com.quickbite.notification.store.NotificationStore;
import com.quickbite.notification.store.Recipient;
import java.time.Clock;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Turns events into stored notifications. It never publishes anything and never calls another service: a pure consumer.
 *
 * <p><b>Exactly once, in two layers.</b> (1) The event id is recorded in {@code processed_events} in the same
 * transaction as the notifications, so a redelivered event does nothing. (2) Every notification has a business key
 * "order + kind" that is unique per channel, so even a DIFFERENT event that says the same thing (choreography can emit
 * a second OrderCancelled, for example) does not message the customer twice.
 *
 * <p>Who to notify comes from OrderCreated (stored in {@code order_recipients}). If another event for an order arrives
 * first, the handler throws and the retry topic delivers it again a few seconds later.
 */
@Service
public class NotificationService {

    public static final String CONSUMER = "notification-service";

    private static final Logger log = LoggerFactory.getLogger(NotificationService.class);

    private final NotificationStore store;
    private final NotificationTemplates templates;
    private final ProcessedEvents processed;
    private final TransactionTemplate tx;
    private final Clock clock;

    @Autowired
    public NotificationService(NotificationStore store, NotificationTemplates templates, ProcessedEvents processed,
                               TransactionTemplate tx) {
        this(store, templates, processed, tx, Clock.systemUTC());
    }

    NotificationService(NotificationStore store, NotificationTemplates templates, ProcessedEvents processed,
                        TransactionTemplate tx, Clock clock) {
        this.store = store;
        this.templates = templates;
        this.processed = processed;
        this.tx = tx;
        this.clock = clock;
    }

    /** Routes one raw Kafka message by its event type. Garbage becomes a PoisonMessageException (straight to the DLQ). */
    public void handle(String json) {
        String type = EventParsing.eventType(json);
        switch (type) {
            case EventTypes.ORDER_CREATED -> onOrderCreated(EventParsing.parse(json, OrderCreated.class));
            case EventTypes.ORDER_CONFIRMED -> {
                var e = EventParsing.parse(json, OrderConfirmed.class);
                notify(e, e.payload().orderId(), NotificationKind.ORDER_CONFIRMED, Details.eta(e.payload().eta()));
            }
            case EventTypes.ORDER_REJECTED -> {
                var e = EventParsing.parse(json, OrderRejected.class);
                notify(e, e.payload().orderId(), NotificationKind.ORDER_REJECTED, Details.reason(e.payload().reason()));
            }
            case EventTypes.ORDER_CANCELLED -> {
                var e = EventParsing.parse(json, OrderCancelled.class);
                notify(e, e.payload().orderId(), NotificationKind.ORDER_CANCELLED, Details.reason(e.payload().reason()));
            }
            case EventTypes.PAYMENT_COMPLETED -> {
                var e = EventParsing.parse(json, PaymentCompleted.class);
                notify(e, e.payload().orderId(), NotificationKind.PAYMENT_RECEIVED, Details.amount(e.payload().amount()));
            }
            case EventTypes.PAYMENT_FAILED -> {
                var e = EventParsing.parse(json, PaymentFailed.class);
                notify(e, e.payload().orderId(), NotificationKind.PAYMENT_FAILED, Details.reason(e.payload().reason()));
            }
            case EventTypes.PAYMENT_REFUNDED -> onPaymentRefunded(EventParsing.parse(json, PaymentRefunded.class));
            case EventTypes.COURIER_ASSIGNED -> {
                var e = EventParsing.parse(json, CourierAssigned.class);
                notify(e, e.payload().orderId(), NotificationKind.COURIER_ASSIGNED,
                        Details.courier(e.payload().courierName(), e.payload().eta()));
            }
            case EventTypes.ORDER_PICKED_UP -> {
                var e = EventParsing.parse(json, OrderPickedUp.class);
                notify(e, e.payload().orderId(), NotificationKind.ORDER_PICKED_UP, Details.none());
            }
            case EventTypes.ORDER_DELIVERED -> {
                var e = EventParsing.parse(json, OrderDelivered.class);
                notify(e, e.payload().orderId(), NotificationKind.ORDER_DELIVERED, Details.none());
            }
            default -> log.debug("Ignoring event of type {}", type);
        }
    }

    private void onOrderCreated(EventEnvelope<OrderCreated> event) {
        OrderCreated created = event.payload();
        tx.executeWithoutResult(status -> {
            if (!processed.markProcessed(CONSUMER, event.eventId())) {
                return;
            }
            Recipient recipient = new Recipient(created.orderId(), created.customerId(), created.restaurantName(),
                    created.totalAmount(), created.currency());
            store.saveRecipient(recipient);
            store(recipient, NotificationKind.ORDER_PLACED, Details.none());
        });
    }

    /** "Nothing had been charged" refunds (paymentId == null, sent by the saga orchestrator) are not news to the customer. */
    private void onPaymentRefunded(EventEnvelope<PaymentRefunded> event) {
        PaymentRefunded refunded = event.payload();
        if (refunded.paymentId() == null) {
            tx.executeWithoutResult(status -> processed.markProcessed(CONSUMER, event.eventId()));
            return;
        }
        notify(event, refunded.orderId(), NotificationKind.PAYMENT_REFUNDED, Details.amount(refunded.amount()));
    }

    private void notify(EventEnvelope<?> event, UUID orderId, NotificationKind kind, Details details) {
        tx.executeWithoutResult(status -> {
            if (!processed.markProcessed(CONSUMER, event.eventId())) {
                return;
            }
            Recipient recipient = store.findRecipient(orderId)
                    .orElseThrow(() -> new IllegalStateException("No recipient known yet for order " + orderId));
            store(recipient, kind, details);
        });
    }

    /** One PENDING row per channel of the kind; rows that already exist (same order + kind + channel) are skipped. */
    private void store(Recipient recipient, NotificationKind kind, Details details) {
        Content content = templates.render(kind, recipient, details);
        String dedupeKey = recipient.orderId() + ":" + kind.name();
        for (Channel channel : kind.channels()) {
            Notification notification = new Notification(UUID.randomUUID(), recipient.customerId(), recipient.orderId(),
                    kind.name(), channel, content.title(), content.body(),
                    NotificationStatus.PENDING, 0, clock.instant(), null);
            if (!store.insertPending(notification, dedupeKey)) {
                log.info("{} for order {} on {} was already stored: skipping", kind, recipient.orderId(), channel);
            }
        }
    }
}
