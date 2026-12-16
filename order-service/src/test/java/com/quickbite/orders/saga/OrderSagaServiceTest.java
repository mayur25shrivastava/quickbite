package com.quickbite.orders.saga;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.quickbite.common.events.EventEnvelope;
import com.quickbite.common.events.EventJson;
import com.quickbite.common.events.EventTypes;
import com.quickbite.common.events.CourierAssigned;
import com.quickbite.common.events.OrderConfirmed;
import com.quickbite.common.events.OrderDelivered;
import com.quickbite.common.events.OrderPickedUp;
import com.quickbite.common.events.PaymentCompleted;
import com.quickbite.common.events.PaymentFailed;
import com.quickbite.common.events.StockRejected;
import com.quickbite.common.events.Topics;
import com.quickbite.common.messaging.OutboxWriter;
import com.quickbite.common.messaging.PoisonMessageException;
import com.quickbite.common.messaging.ProcessedEvents;
import com.quickbite.orders.domain.Order;
import com.quickbite.orders.domain.OrderItem;
import com.quickbite.orders.domain.OrderRepository;
import com.quickbite.orders.domain.OrderStatus;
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
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class OrderSagaServiceTest {

    private static class PassThroughTx extends TransactionTemplate {
        @Override
        public <T> T execute(TransactionCallback<T> action) {
            return action.doInTransaction(null);
        }
    }

    private static final UUID CUSTOMER = UUID.randomUUID();
    private static final UUID RESTAURANT = UUID.randomUUID();

    @Mock
    private OrderRepository orders;

    @Mock
    private OutboxWriter outbox;

    @Mock
    private ProcessedEvents processed;

    private OrderSagaService saga;
    private Order order;

    @BeforeEach
    void setUp() {
        saga = new OrderSagaService(orders, outbox, processed, new PassThroughTx());
        order = Order.place(CUSTOMER, RESTAURANT, "Napoli",
                List.of(new OrderItem(UUID.randomUUID(), "Pizza", 1, new BigDecimal("249.00"))),
                "INR", "addr", Instant.now());
        when(orders.findById(any())).thenAnswer(call -> Optional.of(order));
        when(processed.markProcessed(anyString(), any())).thenReturn(true);
    }

    private static <T> String json(String type, UUID orderId, T payload) {
        return EventJson.toJson(EventEnvelope.of(type, String.valueOf(orderId), "test", "corr-1", null, payload));
    }

    private String stockRejected() {
        return json(EventTypes.STOCK_REJECTED, order.getId(),
                new StockRejected(order.getId(), "Insufficient stock", List.of()));
    }

    private String paymentFailed() {
        return json(EventTypes.PAYMENT_FAILED, order.getId(), new PaymentFailed(order.getId(), "CARD_DECLINED"));
    }

    private String paymentCompleted() {
        return json(EventTypes.PAYMENT_COMPLETED, order.getId(),
                new PaymentCompleted(order.getId(), UUID.randomUUID(), new BigDecimal("249.00"), "tok_success"));
    }

    @Test
    void stockRejectedRejectsAPendingOrder() {
        saga.handle(stockRejected());

        assertThat(order.getStatus()).isEqualTo(OrderStatus.REJECTED);
        verify(outbox).append(eq(Topics.ORDER_REJECTED), any());
    }

    @Test
    void paymentFailedCancelsAPendingOrderAndAnnouncesTheCompensation() {
        saga.handle(paymentFailed());

        assertThat(order.getStatus()).isEqualTo(OrderStatus.CANCELLED);
        ArgumentCaptor<EventEnvelope<?>> sent = ArgumentCaptor.forClass(EventEnvelope.class);
        verify(outbox).append(eq(Topics.ORDER_CANCELLED), sent.capture());
        assertThat(sent.getValue().correlationId()).isEqualTo("corr-1");
    }

    @Test
    void paymentCompletedConfirmsAPendingOrderWithAnEta() {
        saga.handle(paymentCompleted());

        assertThat(order.getStatus()).isEqualTo(OrderStatus.CONFIRMED);
        ArgumentCaptor<EventEnvelope<?>> sent = ArgumentCaptor.forClass(EventEnvelope.class);
        verify(outbox).append(eq(Topics.ORDER_CONFIRMED), sent.capture());
        OrderConfirmed payload = (OrderConfirmed) sent.getValue().payload();
        assertThat(payload.eta()).isAfter(Instant.now());
    }

    @Test
    void paymentCompletedForACancelledOrderAnnouncesTheCancellationAgain() {
        order.transitionTo(OrderStatus.CANCELLED, "changed my mind", Instant.now());

        saga.handle(paymentCompleted());

        assertThat(order.getStatus()).isEqualTo(OrderStatus.CANCELLED);
        verify(outbox).append(eq(Topics.ORDER_CANCELLED), any());
        verify(outbox, never()).append(eq(Topics.ORDER_CONFIRMED), any());
    }

    @Test
    void eventsForOrdersThatAreNotPendingChangeNothing() {
        order.transitionTo(OrderStatus.CANCELLED, "changed my mind", Instant.now());

        saga.handle(stockRejected());
        saga.handle(paymentFailed());

        assertThat(order.getStatus()).isEqualTo(OrderStatus.CANCELLED);
        verify(outbox, never()).append(anyString(), any());
    }

    @Test
    void aRedeliveredEventIsSkipped() {
        when(processed.markProcessed(anyString(), any())).thenReturn(false);

        saga.handle(paymentCompleted());

        assertThat(order.getStatus()).isEqualTo(OrderStatus.PENDING);
        verify(outbox, never()).append(anyString(), any());
    }

    @Test
    void anUnknownOrderIsAnErrorSoTheMessageIsRetried() {
        when(orders.findById(any())).thenReturn(Optional.empty());

        assertThatThrownBy(() -> saga.handle(paymentCompleted())).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void garbageIsAPoisonMessage() {
        assertThatThrownBy(() -> saga.handle("nope")).isInstanceOf(PoisonMessageException.class);
    }

    // ------------------------------------------------------------------ delivery steps

    private String courierAssigned() {
        return json(EventTypes.COURIER_ASSIGNED, order.getId(),
                new CourierAssigned(order.getId(), UUID.randomUUID(), "Asha", Instant.now().plusSeconds(1200)));
    }

    private String pickedUp() {
        return json(EventTypes.ORDER_PICKED_UP, order.getId(),
                new OrderPickedUp(order.getId(), UUID.randomUUID(), Instant.now()));
    }

    private String delivered() {
        return json(EventTypes.ORDER_DELIVERED, order.getId(),
                new OrderDelivered(order.getId(), UUID.randomUUID(), Instant.now()));
    }

    private void confirm() {
        order.transitionTo(OrderStatus.CONFIRMED, "Payment completed", Instant.now());
    }

    @Test
    void deliveryEventsWalkTheOrderThroughAssignedPickedUpAndDelivered() {
        confirm();

        saga.handle(courierAssigned());
        assertThat(order.getStatus()).isEqualTo(OrderStatus.ASSIGNED);
        saga.handle(pickedUp());
        assertThat(order.getStatus()).isEqualTo(OrderStatus.PICKED_UP);
        saga.handle(delivered());
        assertThat(order.getStatus()).isEqualTo(OrderStatus.DELIVERED);
    }

    @Test
    void aDeliveryEventThatOvertakesTheOneBeforeItIsRetried() {
        confirm(); // CourierAssigned has not been applied yet

        assertThatThrownBy(() -> saga.handle(pickedUp())).isInstanceOf(IllegalStateException.class);

        assertThat(order.getStatus()).isEqualTo(OrderStatus.CONFIRMED);
    }

    @Test
    void aDeliveryEventForAnOrderThatIsNotConfirmedYetIsRetried() {
        assertThatThrownBy(() -> saga.handle(courierAssigned())).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void aLateOrRepeatedDeliveryEventIsIgnored() {
        confirm();
        saga.handle(courierAssigned());
        saga.handle(pickedUp());

        saga.handle(courierAssigned()); // arrives late, with a new event id

        assertThat(order.getStatus()).isEqualTo(OrderStatus.PICKED_UP);
    }

    @Test
    void deliveryEventsForACancelledOrderAreIgnored() {
        confirm();
        order.transitionTo(OrderStatus.CANCELLED, "x", Instant.now());

        saga.handle(courierAssigned());

        assertThat(order.getStatus()).isEqualTo(OrderStatus.CANCELLED);
    }
}
