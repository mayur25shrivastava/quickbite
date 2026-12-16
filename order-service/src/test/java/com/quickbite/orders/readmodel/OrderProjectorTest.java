package com.quickbite.orders.readmodel;

import com.quickbite.common.messaging.ProcessedEvents;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.quickbite.common.events.EventEnvelope;
import com.quickbite.common.events.EventJson;
import com.quickbite.common.events.EventTypes;
import com.quickbite.common.events.OrderCancelled;
import com.quickbite.common.events.CourierAssigned;
import com.quickbite.common.events.OrderConfirmed;
import com.quickbite.common.events.OrderDelivered;
import com.quickbite.common.events.OrderCreated;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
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

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class OrderProjectorTest {

    private static final UUID ORDER = UUID.randomUUID();
    private static final UUID CUSTOMER = UUID.randomUUID();
    private static final Instant T0 = Instant.parse("2026-01-01T10:00:00Z");

    @Mock
    private OrderViewStore views;

    @Mock
    private ProcessedEvents processed;

    private OrderProjector projector;

    @BeforeEach
    void setUp() {
        ObjectMapper mapper = new ObjectMapper().findAndRegisterModules()
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
        projector = new OrderProjector(views, processed, mapper);
        when(processed.markProcessed(anyString(), any())).thenReturn(true);
    }

    private static EventEnvelope<OrderCreated> createdEvent() {
        OrderCreated payload = new OrderCreated(ORDER, CUSTOMER, UUID.randomUUID(), "Napoli",
                List.of(new OrderCreated.Item(UUID.randomUUID(), "Pizza", 2, new BigDecimal("249.00"))),
                new BigDecimal("498.00"), "INR", "addr", "tok_success");
        return new EventEnvelope<>(UUID.randomUUID(), EventTypes.ORDER_CREATED, 1, T0, "corr", null,
                ORDER.toString(), "order-service", payload);
    }

    @Test
    void createdEventInsertsAPendingViewWithAOneEntryTimeline() {
        EventEnvelope<OrderCreated> event = createdEvent();

        projector.project(EventJson.toJson(event));

        ArgumentCaptor<OrderViewRow> row = ArgumentCaptor.forClass(OrderViewRow.class);
        verify(views).insertIfAbsent(row.capture());
        assertThat(row.getValue().orderId()).isEqualTo(ORDER);
        assertThat(row.getValue().customerId()).isEqualTo(CUSTOMER);
        assertThat(row.getValue().status()).isEqualTo("PENDING");
        assertThat(row.getValue().totalAmount()).isEqualByComparingTo("498.00");
        assertThat(row.getValue().itemsJson()).contains("Pizza");
        assertThat(row.getValue().timelineJson()).contains("PENDING").contains("2026-01-01T10:00:00Z");
        assertThat(row.getValue().createdAt()).isEqualTo(T0);
    }

    @Test
    void duplicateEventIsSkipped() {
        EventEnvelope<OrderCreated> event = createdEvent();
        when(processed.markProcessed(anyString(), eq(event.eventId()))).thenReturn(false);

        projector.project(EventJson.toJson(event));

        verify(views, never()).insertIfAbsent(any());
    }

    @Test
    void confirmedEventAppendsToTheTimelineAndSetsTheEta() {
        Instant eta = T0.plusSeconds(1800);
        EventEnvelope<OrderConfirmed> event = new EventEnvelope<>(UUID.randomUUID(), EventTypes.ORDER_CONFIRMED, 1,
                T0.plusSeconds(60), null, null, ORDER.toString(), "order-service",
                new OrderConfirmed(ORDER, CUSTOMER, UUID.randomUUID(), eta));
        when(views.lockTimeline(ORDER)).thenReturn(Optional.of(
                "[{\"status\":\"PENDING\",\"at\":\"2026-01-01T10:00:00Z\",\"reason\":\"Order placed\"}]"));

        projector.project(EventJson.toJson(event));

        ArgumentCaptor<String> timeline = ArgumentCaptor.forClass(String.class);
        verify(views).updateStatus(eq(ORDER), eq("CONFIRMED"), timeline.capture(), eq(eta), eq(T0.plusSeconds(60)));
        assertThat(timeline.getValue()).contains("PENDING").contains("CONFIRMED");
    }

    @Test
    void cancelledEventRecordsTheReason() {
        EventEnvelope<OrderCancelled> event = new EventEnvelope<>(UUID.randomUUID(), EventTypes.ORDER_CANCELLED, 1,
                T0.plusSeconds(10), null, null, ORDER.toString(), "order-service",
                new OrderCancelled(ORDER, CUSTOMER, "too slow", T0.plusSeconds(10)));
        when(views.lockTimeline(ORDER)).thenReturn(Optional.of("[]"));

        projector.project(EventJson.toJson(event));

        ArgumentCaptor<String> timeline = ArgumentCaptor.forClass(String.class);
        verify(views).updateStatus(eq(ORDER), eq("CANCELLED"), timeline.capture(), eq(null), eq(T0.plusSeconds(10)));
        assertThat(timeline.getValue()).contains("too slow");
    }

    @Test
    void statusEventForAnUnknownOrderFailsSoItIsRetried() {
        EventEnvelope<OrderCancelled> event = new EventEnvelope<>(UUID.randomUUID(), EventTypes.ORDER_CANCELLED, 1,
                T0, null, null, ORDER.toString(), "order-service", new OrderCancelled(ORDER, CUSTOMER, "x", T0));
        when(views.lockTimeline(ORDER)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> projector.project(EventJson.toJson(event)))
                .isInstanceOf(IllegalStateException.class);
        verify(views, never()).updateStatus(any(), anyString(), anyString(), any(), any());
    }

    @Test
    void unknownEventTypesAreIgnored() {
        String json = "{\"eventId\":\"" + UUID.randomUUID() + "\",\"eventType\":\"SomethingNew\",\"version\":1,"
                + "\"occurredAt\":\"2026-01-01T10:00:00Z\",\"aggregateId\":\"x\",\"producer\":\"p\",\"payload\":{}}";

        projector.project(json);

        verifyNoInteractions(views, processed);
    }

    @Test
    void malformedMessageIsRejected() {
        assertThatThrownBy(() -> projector.project("not json"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    // ------------------------------------------------------------------ delivery events (forward-only)

    private static <T> EventEnvelope<T> deliveryEvent(String type, T payload) {
        return new EventEnvelope<>(UUID.randomUUID(), type, 1, T0.plusSeconds(120), null, null,
                ORDER.toString(), "delivery-service", payload);
    }

    @Test
    void courierAssignedMovesAConfirmedViewForward() {
        when(views.lockTimeline(ORDER)).thenReturn(Optional.of(
                "[{\"status\":\"PENDING\",\"at\":\"2026-01-01T10:00:00Z\",\"reason\":\"x\"},"
                        + "{\"status\":\"CONFIRMED\",\"at\":\"2026-01-01T10:01:00Z\",\"reason\":\"x\"}]"));

        projector.project(EventJson.toJson(deliveryEvent(EventTypes.COURIER_ASSIGNED,
                new CourierAssigned(ORDER, UUID.randomUUID(), "Asha", T0.plusSeconds(1200)))));

        ArgumentCaptor<String> timeline = ArgumentCaptor.forClass(String.class);
        verify(views).updateStatus(eq(ORDER), eq("ASSIGNED"), timeline.capture(), eq(null), eq(T0.plusSeconds(120)));
        assertThat(timeline.getValue()).contains("Asha");
    }

    @Test
    void aLateAssignedEventDoesNotMoveADeliveredViewBack() {
        when(views.lockTimeline(ORDER)).thenReturn(Optional.of(
                "[{\"status\":\"DELIVERED\",\"at\":\"2026-01-01T10:30:00Z\",\"reason\":\"x\"}]"));

        projector.project(EventJson.toJson(deliveryEvent(EventTypes.COURIER_ASSIGNED,
                new CourierAssigned(ORDER, UUID.randomUUID(), "Asha", T0))));

        verify(views, never()).updateStatus(any(), anyString(), anyString(), any(), any());
    }

    @Test
    void aLateConfirmedEventDoesNotMoveAnAssignedViewBack() {
        when(views.lockTimeline(ORDER)).thenReturn(Optional.of(
                "[{\"status\":\"ASSIGNED\",\"at\":\"2026-01-01T10:05:00Z\",\"reason\":\"x\"}]"));
        EventEnvelope<OrderConfirmed> event = new EventEnvelope<>(UUID.randomUUID(), EventTypes.ORDER_CONFIRMED, 1,
                T0.plusSeconds(60), null, null, ORDER.toString(), "order-service",
                new OrderConfirmed(ORDER, CUSTOMER, UUID.randomUUID(), T0.plusSeconds(1800)));

        projector.project(EventJson.toJson(event));

        verify(views, never()).updateStatus(any(), anyString(), anyString(), any(), any());
    }

    @Test
    void deliveredEventDoesNotTouchACancelledView() {
        when(views.lockTimeline(ORDER)).thenReturn(Optional.of(
                "[{\"status\":\"CANCELLED\",\"at\":\"2026-01-01T10:05:00Z\",\"reason\":\"x\"}]"));

        projector.project(EventJson.toJson(deliveryEvent(EventTypes.ORDER_DELIVERED,
                new OrderDelivered(ORDER, UUID.randomUUID(), T0))));

        verify(views, never()).updateStatus(any(), anyString(), anyString(), any(), any());
    }
}
