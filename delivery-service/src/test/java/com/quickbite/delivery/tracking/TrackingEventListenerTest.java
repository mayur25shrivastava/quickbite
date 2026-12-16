package com.quickbite.delivery.tracking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import com.quickbite.common.events.CourierAssigned;
import com.quickbite.common.events.EventEnvelope;
import com.quickbite.common.events.EventJson;
import com.quickbite.common.events.EventTypes;
import com.quickbite.common.events.LocationUpdated;
import com.quickbite.common.events.OrderDelivered;
import com.quickbite.common.events.OrderPickedUp;
import com.quickbite.common.messaging.PoisonMessageException;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;

class TrackingEventListenerTest {

    private static final UUID ORDER = UUID.randomUUID();
    private static final UUID COURIER = UUID.randomUUID();

    private TrackingHub hub;
    private TrackingEventListener listener;

    @BeforeEach
    void setUp() {
        hub = Mockito.mock(TrackingHub.class);
        listener = new TrackingEventListener(hub);
    }

    private static <T> String json(String type, T payload) {
        return EventJson.toJson(EventEnvelope.of(type, ORDER.toString(), "delivery-service", null, null, payload));
    }

    @Test
    void aLocationUpdateIsPassedOnAsALocationEvent() {
        LocationUpdated payload = new LocationUpdated(ORDER, COURIER, "TO_CUSTOMER", 22.7, 75.8, 0.5, Instant.now());

        listener.handle(json(EventTypes.LOCATION_UPDATED, payload));

        verify(hub).send(ORDER, "location", payload);
    }

    @Test
    void courierAssignedBecomesAnAssignedStatus() {
        listener.handle(json(EventTypes.COURIER_ASSIGNED,
                new CourierAssigned(ORDER, COURIER, "Asha", Instant.now().plusSeconds(1200))));

        ArgumentCaptor<Object> sent = ArgumentCaptor.forClass(Object.class);
        verify(hub).send(eq(ORDER), eq("status"), sent.capture());
        assertThat(((StatusMessage) sent.getValue()).status()).isEqualTo("ASSIGNED");
    }

    @Test
    void pickedUpBecomesAPickedUpStatus() {
        listener.handle(json(EventTypes.ORDER_PICKED_UP, new OrderPickedUp(ORDER, COURIER, Instant.now())));

        ArgumentCaptor<Object> sent = ArgumentCaptor.forClass(Object.class);
        verify(hub).send(eq(ORDER), eq("status"), sent.capture());
        assertThat(((StatusMessage) sent.getValue()).status()).isEqualTo("PICKED_UP");
        verify(hub, never()).complete(any());
    }

    @Test
    void deliveredIsSentAndThenTheStreamsAreClosed() {
        listener.handle(json(EventTypes.ORDER_DELIVERED, new OrderDelivered(ORDER, COURIER, Instant.now())));

        ArgumentCaptor<Object> sent = ArgumentCaptor.forClass(Object.class);
        verify(hub).send(eq(ORDER), eq("status"), sent.capture());
        assertThat(((StatusMessage) sent.getValue()).status()).isEqualTo("DELIVERED");
        verify(hub).complete(ORDER);
    }

    @Test
    void otherEventTypesAreIgnored() {
        listener.handle(json(EventTypes.ORDER_CONFIRMED, java.util.Map.of("orderId", ORDER.toString())));

        verifyNoInteractions(hub);
    }

    @Test
    void anUnreadableMessageIsSkippedInsteadOfBlockingTheConsumer() {
        assertThatThrownBy(() -> listener.handle("this is not json")).isInstanceOf(PoisonMessageException.class);
        assertThatCode(() -> listener.onMessage("this is not json")).doesNotThrowAnyException();

        verify(hub, never()).send(any(), anyString(), any());
    }
}
