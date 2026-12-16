package com.quickbite.payment.saga;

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
import com.quickbite.common.events.OrderCancelled;
import com.quickbite.common.events.OrderCreated;
import com.quickbite.common.events.PaymentFailed;
import com.quickbite.common.events.StockReserved;
import com.quickbite.common.events.Topics;
import com.quickbite.common.messaging.OutboxWriter;
import com.quickbite.common.messaging.PoisonMessageException;
import com.quickbite.common.messaging.ProcessedEvents;
import com.quickbite.payment.gateway.ChargeResult;
import com.quickbite.payment.gateway.GatewayException;
import com.quickbite.payment.gateway.PaymentGateway;
import com.quickbite.payment.store.Payment;
import com.quickbite.payment.store.PaymentRequest;
import com.quickbite.payment.store.PaymentStatus;
import com.quickbite.payment.store.PaymentStore;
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
class PaymentSagaServiceTest {

    private static class PassThroughTx extends TransactionTemplate {
        @Override
        public <T> T execute(TransactionCallback<T> action) {
            return action.doInTransaction(null);
        }
    }

    private static final UUID ORDER = UUID.randomUUID();
    private static final UUID CUSTOMER = UUID.randomUUID();
    private static final BigDecimal AMOUNT = new BigDecimal("498.00");

    @Mock
    private PaymentStore store;

    @Mock
    private PaymentGateway gateway;

    @Mock
    private OutboxWriter outbox;

    @Mock
    private ProcessedEvents processed;

    private PaymentSagaService saga;

    @BeforeEach
    void setUp() {
        saga = new PaymentSagaService(store, gateway, outbox, processed, new PassThroughTx());
        when(processed.isProcessed(anyString(), any())).thenReturn(false);
        when(processed.markProcessed(anyString(), any())).thenReturn(true);
        when(store.findPayment(ORDER)).thenReturn(Optional.empty());
        when(store.isCancelled(ORDER)).thenReturn(false);
        when(store.findRequest(ORDER)).thenReturn(Optional.of(
                new PaymentRequest(ORDER, CUSTOMER, AMOUNT, "INR", "tok_success")));
    }

    private static String createdJson(String method) {
        OrderCreated payload = new OrderCreated(ORDER, CUSTOMER, UUID.randomUUID(), "Napoli",
                List.of(new OrderCreated.Item(UUID.randomUUID(), "Pizza", 2, new BigDecimal("249.00"))),
                AMOUNT, "INR", "addr", method);
        return EventJson.toJson(EventEnvelope.of(
                EventTypes.ORDER_CREATED, ORDER.toString(), "order-service", "corr-1", null, payload));
    }

    private static String reservedJson() {
        return EventJson.toJson(EventEnvelope.of(EventTypes.STOCK_RESERVED, ORDER.toString(), "catalog-service",
                "corr-1", null, new StockReserved(ORDER, List.of())));
    }

    private static String cancelledJson() {
        return EventJson.toJson(EventEnvelope.of(EventTypes.ORDER_CANCELLED, ORDER.toString(), "order-service",
                "corr-1", null, new OrderCancelled(ORDER, CUSTOMER, "changed my mind", Instant.now())));
    }

    @Test
    void orderCreatedRemembersWhatToCharge() {
        saga.handle(createdJson(null));

        ArgumentCaptor<PaymentRequest> saved = ArgumentCaptor.forClass(PaymentRequest.class);
        verify(store).saveRequest(saved.capture());
        assertThat(saved.getValue().method()).isEqualTo("tok_success"); // default when the order has no token
        assertThat(saved.getValue().amount()).isEqualByComparingTo(AMOUNT);
    }

    @Test
    void approvedChargeStoresACompletedPaymentAndAnnouncesIt() {
        when(gateway.charge(eq(ORDER.toString()), any(), anyString(), anyString())).thenReturn( ChargeResult.ok());

        saga.handle(reservedJson());

        ArgumentCaptor<Payment> payment = ArgumentCaptor.forClass(Payment.class);
        verify(store).insertPayment(payment.capture());
        assertThat(payment.getValue().status()).isEqualTo(PaymentStatus.COMPLETED);
        verify(outbox).append(eq(Topics.PAYMENT_COMPLETED), any());
    }

    @Test
    void declinedChargeStoresAFailedPaymentAndAnnouncesTheReason() {
        when(gateway.charge(anyString(), any(), anyString(), anyString())).thenReturn(ChargeResult.declined("CARD_DECLINED"));

        saga.handle(reservedJson());

        ArgumentCaptor<EventEnvelope<?>> sent = ArgumentCaptor.forClass(EventEnvelope.class);
        verify(outbox).append(eq(Topics.PAYMENT_FAILED), sent.capture());
        assertThat(((PaymentFailed) sent.getValue().payload()).reason()).isEqualTo("CARD_DECLINED");
    }

    @Test
    void stockReservedBeforeOrderCreatedIsRetriedLater() {
        when(store.findRequest(ORDER)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> saga.handle(reservedJson())).isInstanceOf(PaymentRequestNotFoundException.class);

        verify(gateway, never()).charge(anyString(), any(), anyString(), anyString());
    }

    @Test
    void temporaryGatewayErrorsPropagateAndNothingIsWritten() {
        when(gateway.charge(anyString(), any(), anyString(), anyString())).thenThrow(new GatewayException("down"));

        assertThatThrownBy(() -> saga.handle(reservedJson())).isInstanceOf(GatewayException.class);

        verify(store, never()).insertPayment(any());
        verify(outbox, never()).append(anyString(), any());
    }

    @Test
    void aCancelledOrderIsNeverCharged() {
        when(store.isCancelled(ORDER)).thenReturn(true);

        saga.handle(reservedJson());

        verify(gateway, never()).charge(anyString(), any(), anyString(), anyString());
        verify(outbox, never()).append(anyString(), any());
    }

    @Test
    void aRedeliveredEventIsSkipped() {
        when(processed.isProcessed(anyString(), any())).thenReturn(true);

        saga.handle(reservedJson());

        verify(gateway, never()).charge(anyString(), any(), anyString(), anyString());
    }

    @Test
    void cancellingACompletedPaymentRefundsIt() {
        UUID paymentId = UUID.randomUUID();
        when(store.findPayment(ORDER)).thenReturn(Optional.of(
                new Payment(paymentId, ORDER, AMOUNT, "INR", "tok_success", PaymentStatus.COMPLETED, null)));
        when(store.markRefunded(ORDER)).thenReturn(1);

        saga.handle(cancelledJson());

        verify(gateway).refund(ORDER.toString(), AMOUNT, "INR");
        verify(outbox).append(eq(Topics.PAYMENT_REFUNDED), any());
    }

    @Test
    void cancellingAFailedPaymentDoesNothingMore() {
        when(store.findPayment(ORDER)).thenReturn(Optional.of(
                new Payment(UUID.randomUUID(), ORDER, AMOUNT, "INR", "tok_declined", PaymentStatus.FAILED, "CARD_DECLINED")));

        saga.handle(cancelledJson());

        verify(gateway, never()).refund(anyString(), any(), anyString());
        verify(store, never()).markCancelled(any());
        verify(outbox, never()).append(anyString(), any());
    }

    @Test
    void cancellingBeforeAnyPaymentExistsRemembersTheCancellation() {
        saga.handle(cancelledJson());

        verify(store).markCancelled(ORDER);
        verify(outbox, never()).append(anyString(), any());
    }

    @Test
    void garbageIsAPoisonMessage() {
        assertThatThrownBy(() -> saga.handle("garbage")).isInstanceOf(PoisonMessageException.class);
    }
}
