package com.quickbite.delivery.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.quickbite.common.events.CourierAssigned;
import com.quickbite.common.events.EventEnvelope;
import com.quickbite.common.events.EventTypes;
import com.quickbite.common.events.OrderConfirmed;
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
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class DeliveryServiceTest {

    private static class PassThroughTx extends TransactionTemplate {
        @Override
        public <T> T execute(TransactionCallback<T> action) {
            return action.doInTransaction(null);
        }
    }

    private static final UUID ORDER = UUID.randomUUID();
    private static final UUID RESTAURANT = UUID.randomUUID();
    private static final UUID CUSTOMER = UUID.randomUUID();
    private static final UUID COURIER = UUID.randomUUID();

    @Mock
    private CourierStore couriers;

    @Mock
    private DeliveryStore deliveries;

    @Mock
    private OutboxWriter outbox;

    @Mock
    private ProcessedEvents processed;

    private DeliveryService service;

    @BeforeEach
    void setUp() {
        service = new DeliveryService(couriers, deliveries, outbox, processed, new PassThroughTx(),
                new DeliveryProperties(Duration.ofMinutes(20)));
        when(processed.markProcessed(anyString(), any())).thenReturn(true);
        when(deliveries.insertUnassigned(any(), any(), any())).thenReturn(true);
        when(deliveries.lockOldestUnassigned()).thenReturn(Optional.empty());
        when(deliveries.findActiveForCourier(any())).thenReturn(Optional.empty());
        when(couriers.lockNextAvailable()).thenReturn(Optional.empty());
    }

    private static EventEnvelope<OrderConfirmed> confirmed() {
        return EventEnvelope.of(EventTypes.ORDER_CONFIRMED, ORDER.toString(), "order-service", "corr-1", null,
                new OrderConfirmed(ORDER, CUSTOMER, RESTAURANT, Instant.now().plusSeconds(1800)));
    }

    private static Delivery delivery(DeliveryStatus status, UUID courier) {
        return new Delivery(ORDER, RESTAURANT, CUSTOMER, courier, status);
    }

    // ------------------------------------------------------------------ OrderConfirmed

    @Test
    void confirmedOrderIsAssignedToTheNextAvailableCourier() {
        when(couriers.lockNextAvailable()).thenReturn(Optional.of(new Courier(COURIER, "Asha", true)));

        service.onOrderConfirmed(confirmed());

        verify(couriers).markBusy(COURIER);
        verify(deliveries).assign(ORDER, COURIER);
        ArgumentCaptor<EventEnvelope<?>> sent = ArgumentCaptor.forClass(EventEnvelope.class);
        verify(outbox).append(eq(Topics.COURIER_ASSIGNED), sent.capture());
        CourierAssigned payload = (CourierAssigned) sent.getValue().payload();
        assertThat(payload.courierId()).isEqualTo(COURIER);
        assertThat(payload.courierName()).isEqualTo("Asha");
        assertThat(payload.eta()).isAfter(Instant.now().plusSeconds(60));
        assertThat(sent.getValue().correlationId()).isEqualTo("corr-1");
    }

    @Test
    void withoutACourierTheDeliveryWaits() {
        service.onOrderConfirmed(confirmed());

        verify(deliveries).insertUnassigned(ORDER, RESTAURANT, CUSTOMER);
        verify(deliveries, never()).assign(any(), any());
        verify(outbox, never()).append(anyString(), any());
    }

    @Test
    void aDuplicateConfirmedEventChangesNothing() {
        when(processed.markProcessed(anyString(), any())).thenReturn(false);

        service.onOrderConfirmed(confirmed());

        verify(deliveries, never()).insertUnassigned(any(), any(), any());
    }

    @Test
    void anOrderThatAlreadyHasADeliveryIsNotAssignedTwice() {
        when(deliveries.insertUnassigned(any(), any(), any())).thenReturn(false);
        when(couriers.lockNextAvailable()).thenReturn(Optional.of(new Courier(COURIER, "Asha", true)));

        service.onOrderConfirmed(confirmed());

        verify(deliveries, never()).assign(any(), any());
    }

    // ------------------------------------------------------------------ courier goes online

    @Test
    void aCourierGoingOnlineTakesTheOldestWaitingDelivery() {
        when(deliveries.lockOldestUnassigned()).thenReturn(Optional.of(delivery(DeliveryStatus.UNASSIGNED, null)));
        when(couriers.lockNextAvailable()).thenReturn(Optional.of(new Courier(COURIER, "Asha", true)));
        when(couriers.find(COURIER)).thenReturn(Optional.of(new Courier(COURIER, "Asha", false)));

        service.updateCourier(COURIER, "Asha", true, "corr-2");

        verify(couriers).upsert(COURIER, "Asha", true);
        verify(deliveries).assign(ORDER, COURIER);
        verify(outbox).append(eq(Topics.COURIER_ASSIGNED), any());
    }

    @Test
    void aCourierGoingOfflineDoesNotTriggerAnAssignment() {
        when(couriers.find(COURIER)).thenReturn(Optional.of(new Courier(COURIER, "Asha", false)));

        service.updateCourier(COURIER, "Asha", false, null);

        verify(deliveries, never()).lockOldestUnassigned();
    }

    @Test
    void aCourierWithAnActiveDeliveryCannotGoAvailable() {
        when(deliveries.findActiveForCourier(COURIER)).thenReturn(Optional.of(delivery(DeliveryStatus.ASSIGNED, COURIER)));

        assertThatThrownBy(() -> service.updateCourier(COURIER, "Asha", true, null))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getStatus()).isEqualTo(HttpStatus.CONFLICT));
        verify(couriers, never()).upsert(any(), anyString(), anyBoolean());
    }

    // ------------------------------------------------------------------ pickup and delivery

    @Test
    void pickUpMovesAnAssignedDeliveryAndAnnouncesIt() {
        when(deliveries.lockByOrder(ORDER)).thenReturn(Optional.of(delivery(DeliveryStatus.ASSIGNED, COURIER)));

        Delivery result = service.pickUp(COURIER, ORDER, "corr-3");

        assertThat(result.status()).isEqualTo(DeliveryStatus.PICKED_UP);
        verify(deliveries).updateStatus(ORDER, DeliveryStatus.PICKED_UP);
        verify(outbox).append(eq(Topics.ORDER_PICKED_UP), any());
    }

    @Test
    void pickUpTwiceIsHarmless() {
        when(deliveries.lockByOrder(ORDER)).thenReturn(Optional.of(delivery(DeliveryStatus.PICKED_UP, COURIER)));

        Delivery result = service.pickUp(COURIER, ORDER, null);

        assertThat(result.status()).isEqualTo(DeliveryStatus.PICKED_UP);
        verify(outbox, never()).append(anyString(), any());
    }

    @Test
    void anotherCouriersDeliveryIsNotFound() {
        when(deliveries.lockByOrder(ORDER)).thenReturn(Optional.of(delivery(DeliveryStatus.ASSIGNED, UUID.randomUUID())));

        assertThatThrownBy(() -> service.pickUp(COURIER, ORDER, null))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getStatus()).isEqualTo(HttpStatus.NOT_FOUND));
    }

    @Test
    void anUnknownDeliveryIsNotFound() {
        when(deliveries.lockByOrder(ORDER)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.deliver(COURIER, ORDER, null))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getStatus()).isEqualTo(HttpStatus.NOT_FOUND));
    }

    @Test
    void deliverFreesTheCourierAndOffersTheNextWaitingDelivery() {
        when(deliveries.lockByOrder(ORDER)).thenReturn(Optional.of(delivery(DeliveryStatus.PICKED_UP, COURIER)));

        Delivery result = service.deliver(COURIER, ORDER, "corr-4");

        assertThat(result.status()).isEqualTo(DeliveryStatus.DELIVERED);
        verify(deliveries).updateStatus(ORDER, DeliveryStatus.DELIVERED);
        verify(couriers).markAvailable(COURIER);
        verify(deliveries).lockOldestUnassigned();
        verify(outbox).append(eq(Topics.ORDER_DELIVERED), any());
    }

    @Test
    void deliverBeforePickupIsRefused() {
        when(deliveries.lockByOrder(ORDER)).thenReturn(Optional.of(delivery(DeliveryStatus.ASSIGNED, COURIER)));

        assertThatThrownBy(() -> service.deliver(COURIER, ORDER, null))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getStatus()).isEqualTo(HttpStatus.CONFLICT));
        verify(outbox, never()).append(anyString(), any());
    }

    @Test
    void deliverTwiceIsHarmless() {
        when(deliveries.lockByOrder(ORDER)).thenReturn(Optional.of(delivery(DeliveryStatus.DELIVERED, COURIER)));

        Delivery result = service.deliver(COURIER, ORDER, null);

        assertThat(result.status()).isEqualTo(DeliveryStatus.DELIVERED);
        verify(outbox, never()).append(anyString(), any());
    }
}
