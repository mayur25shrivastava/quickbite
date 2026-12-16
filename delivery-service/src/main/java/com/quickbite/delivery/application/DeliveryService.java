package com.quickbite.delivery.application;

import com.quickbite.common.events.CourierAssigned;
import com.quickbite.common.events.EventEnvelope;
import com.quickbite.common.events.EventTypes;
import com.quickbite.common.events.OrderConfirmed;
import com.quickbite.common.events.OrderDelivered;
import com.quickbite.common.events.OrderPickedUp;
import com.quickbite.common.events.Topics;
import com.quickbite.common.messaging.OutboxWriter;
import com.quickbite.common.messaging.ProcessedEvents;
import com.quickbite.common.web.ApiException;
import com.quickbite.delivery.config.DeliveryProperties;
import com.quickbite.delivery.store.Courier;
import com.quickbite.delivery.store.CourierStore;
import com.quickbite.delivery.store.Delivery;
import com.quickbite.delivery.store.DeliveryStatus;
import com.quickbite.delivery.store.DeliveryStore;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Deliveries and couriers.
 *
 * <p>An {@code OrderConfirmed} event creates a delivery and gives it to the courier who has been idle the longest. If
 * nobody is available the delivery waits as UNASSIGNED and is handed out as soon as a courier becomes available
 * (a courier going online, or finishing a delivery). Every change commits together with its outbox event.
 */
@Service
public class DeliveryService {

    public static final String CONSUMER = "delivery-service";
    public static final String PRODUCER = "delivery-service";

    private static final Logger log = LoggerFactory.getLogger(DeliveryService.class);

    private final CourierStore couriers;
    private final DeliveryStore deliveries;
    private final OutboxWriter outbox;
    private final ProcessedEvents processed;
    private final TransactionTemplate tx;
    private final DeliveryProperties properties;

    public DeliveryService(
            CourierStore couriers,
            DeliveryStore deliveries,
            OutboxWriter outbox,
            ProcessedEvents processed,
            TransactionTemplate tx,
            DeliveryProperties properties) {
        this.couriers = couriers;
        this.deliveries = deliveries;
        this.outbox = outbox;
        this.processed = processed;
        this.tx = tx;
        this.properties = properties;
    }

    // ------------------------------------------------------------------ from Kafka

    /** An order was confirmed: create its delivery and try to assign a courier right away. */
    public void onOrderConfirmed(EventEnvelope<OrderConfirmed> event) {
        OrderConfirmed order = event.payload();
        tx.executeWithoutResult(status -> {
            if (!processed.markProcessed(CONSUMER, event.eventId())) {
                return;
            }
            if (!deliveries.insertUnassigned(order.orderId(), order.restaurantId(), order.customerId())) {
                log.info("Order {} already has a delivery; ignoring the duplicate OrderConfirmed", order.orderId());
                return;
            }
            tryAssign(order.orderId(), event.correlationId());
        });
    }

    // ------------------------------------------------------------------ from the courier REST API

    /** A courier goes online or offline (and registers their name). Going online may immediately give them a job. */
    public Courier updateCourier(UUID courierId, String name, boolean available, String correlationId) {
        return tx.execute(status -> {
            if (available && deliveries.findActiveForCourier(courierId).isPresent()) {
                throw new ApiException(HttpStatus.CONFLICT, "Finish your current delivery before going available");
            }
            couriers.upsert(courierId, name, available);
            if (available) {
                assignWaitingDelivery(correlationId);
            }
            return couriers.find(courierId).orElseThrow();
        });
    }

    public Optional<Delivery> currentDelivery(UUID courierId) {
        return deliveries.findActiveForCourier(courierId);
    }

    /** The courier collected the order. Repeating the call is harmless. */
    public Delivery pickUp(UUID courierId, UUID orderId, String correlationId) {
        return tx.execute(status -> {
            Delivery delivery = ownDelivery(courierId, orderId);
            if (delivery.status() == DeliveryStatus.PICKED_UP || delivery.status() == DeliveryStatus.DELIVERED) {
                return delivery;
            }
            deliveries.updateStatus(orderId, DeliveryStatus.PICKED_UP);
            outbox.append(Topics.ORDER_PICKED_UP, EventEnvelope.of(EventTypes.ORDER_PICKED_UP, orderId.toString(),
                    PRODUCER, correlationId, null, new OrderPickedUp(orderId, courierId, Instant.now())));
            return new Delivery(orderId, delivery.restaurantId(), delivery.customerId(), courierId,
                    DeliveryStatus.PICKED_UP);
        });
    }

    /** The courier handed the order over. The courier becomes available and may get the next waiting delivery. */
    public Delivery deliver(UUID courierId, UUID orderId, String correlationId) {
        return tx.execute(status -> {
            Delivery delivery = ownDelivery(courierId, orderId);
            if (delivery.status() == DeliveryStatus.DELIVERED) {
                return delivery;
            }
            if (delivery.status() != DeliveryStatus.PICKED_UP) {
                throw new ApiException(HttpStatus.CONFLICT, "The order must be picked up before it is delivered");
            }
            deliveries.updateStatus(orderId, DeliveryStatus.DELIVERED);
            outbox.append(Topics.ORDER_DELIVERED, EventEnvelope.of(EventTypes.ORDER_DELIVERED, orderId.toString(),
                    PRODUCER, correlationId, null, new OrderDelivered(orderId, courierId, Instant.now())));
            couriers.markAvailable(courierId);
            assignWaitingDelivery(correlationId);
            return new Delivery(orderId, delivery.restaurantId(), delivery.customerId(), courierId,
                    DeliveryStatus.DELIVERED);
        });
    }

    // ------------------------------------------------------------------ internals (always inside a transaction)

    /** The delivery must exist AND belong to this courier; otherwise it is "not found" (do not reveal others' jobs). */
    private Delivery ownDelivery(UUID courierId, UUID orderId) {
        Delivery delivery = deliveries.lockByOrder(orderId).orElse(null);
        if (delivery == null || !courierId.equals(delivery.courierId())) {
            throw new ApiException(HttpStatus.NOT_FOUND, "No delivery " + orderId + " for this courier");
        }
        return delivery;
    }

    /** Hands the oldest waiting delivery (if any) to the next available courier (if any). */
    private void assignWaitingDelivery(String correlationId) {
        deliveries.lockOldestUnassigned().ifPresent(waiting -> tryAssign(waiting.orderId(), correlationId));
    }

    private void tryAssign(UUID orderId, String correlationId) {
        Optional<Courier> courier = couriers.lockNextAvailable();
        if (courier.isEmpty()) {
            log.info("No courier available for order {}; it waits", orderId);
            return;
        }
        Courier chosen = courier.get();
        couriers.markBusy(chosen.id());
        deliveries.assign(orderId, chosen.id());
        Instant eta = Instant.now().plus(properties.eta());
        outbox.append(Topics.COURIER_ASSIGNED, EventEnvelope.of(EventTypes.COURIER_ASSIGNED, orderId.toString(),
                PRODUCER, correlationId, null, new CourierAssigned(orderId, chosen.id(), chosen.name(), eta)));
        log.info("Order {} assigned to courier {}", orderId, chosen.id());
    }
}
