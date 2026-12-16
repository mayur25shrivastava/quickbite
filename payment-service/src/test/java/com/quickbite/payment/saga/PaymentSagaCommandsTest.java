package com.quickbite.payment.saga;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.quickbite.common.events.ChargePaymentCommand;
import com.quickbite.common.events.EventEnvelope;
import com.quickbite.common.events.EventJson;
import com.quickbite.common.events.EventTypes;
import com.quickbite.common.events.PaymentRefunded;
import com.quickbite.common.events.RefundPaymentCommand;
import com.quickbite.common.events.Topics;
import com.quickbite.common.messaging.OutboxWriter;
import com.quickbite.common.messaging.ProcessedEvents;
import com.quickbite.payment.gateway.ChargeResult;
import com.quickbite.payment.gateway.GatewayException;
import com.quickbite.payment.gateway.PaymentGateway;
import com.quickbite.payment.store.Payment;
import com.quickbite.payment.store.PaymentStatus;
import com.quickbite.payment.store.PaymentStore;
import java.math.BigDecimal;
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

/** The payment service's side of ORCHESTRATION: it obeys the orchestrator's commands and always answers. */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class PaymentSagaCommandsTest {

    private static class PassThroughTx extends TransactionTemplate {
        @Override
        public <T> T execute(TransactionCallback<T> action) {
            return action.doInTransaction(null);
        }
    }

    private static final UUID ORDER = UUID.randomUUID();
    private static final UUID CUSTOMER = UUID.randomUUID();
    private static final BigDecimal AMOUNT = new BigDecimal("249.00");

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
    }

    private static String chargeJson(String method) {
        return EventJson.toJson(EventEnvelope.of(EventTypes.CHARGE_PAYMENT, ORDER.toString(), "order-service",
                "corr-1", null, new ChargePaymentCommand(ORDER, CUSTOMER, AMOUNT, "INR", method)));
    }

    private static String refundJson() {
        return EventJson.toJson(EventEnvelope.of(EventTypes.REFUND_PAYMENT, ORDER.toString(), "order-service",
                "corr-1", null, new RefundPaymentCommand(ORDER, "Order cancelled")));
    }

    private static Payment payment(PaymentStatus status) {
        return new Payment(UUID.randomUUID(), ORDER, AMOUNT, "INR", "tok_success", status, null);
    }

    @Test
    void chargeCommandChargesWithTheTokenFromTheCommand() {
        when(gateway.charge(anyString(), any(), anyString(), anyString())).thenReturn(ChargeResult.ok());

        saga.handle(chargeJson("tok_success"));

        verify(gateway).charge(eq(ORDER.toString()), eq(AMOUNT), eq("INR"), eq("tok_success"));
        verify(store).insertPayment(any());
        verify(outbox).append(eq(Topics.PAYMENT_COMPLETED), any());
    }

    @Test
    void chargeCommandWithoutATokenUsesTheDefault() {
        when(gateway.charge(anyString(), any(), anyString(), anyString())).thenReturn(ChargeResult.ok());

        saga.handle(chargeJson(null));

        verify(gateway).charge(anyString(), any(), anyString(), eq("tok_success"));
    }

    @Test
    void declinedChargeCommandAnswersPaymentFailed() {
        when(gateway.charge(anyString(), any(), anyString(), anyString()))
                .thenReturn(ChargeResult.declined("CARD_DECLINED"));

        saga.handle(chargeJson("tok_declined"));

        verify(outbox).append(eq(Topics.PAYMENT_FAILED), any());
    }

    @Test
    void chargeCommandForAnOrderAlreadyRefundedAsNothingChargedDoesNotCharge() {
        when(store.isCancelled(ORDER)).thenReturn(true);

        saga.handle(chargeJson("tok_success"));

        verify(gateway, never()).charge(anyString(), any(), anyString(), anyString());
        verify(outbox, never()).append(anyString(), any());
    }

    @Test
    void chargeCommandForAnOrderThatAlreadyHasAPaymentDoesNotChargeTwice() {
        when(store.findPayment(ORDER)).thenReturn(Optional.of(payment(PaymentStatus.COMPLETED)));

        saga.handle(chargeJson("tok_success"));

        verify(gateway, never()).charge(anyString(), any(), anyString(), anyString());
    }

    @Test
    void temporaryGatewayErrorOnAChargeCommandIsRethrownForTheRetryTopic() {
        when(gateway.charge(anyString(), any(), anyString(), anyString())).thenThrow(new GatewayException("down"));

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> saga.handle(chargeJson("tok_timeout")))
                .isInstanceOf(GatewayException.class);

        verify(outbox, never()).append(anyString(), any());
    }

    @Test
    void refundCommandRefundsACompletedPaymentAndAnswers() {
        Payment paid = payment(PaymentStatus.COMPLETED);
        when(store.findPayment(ORDER)).thenReturn(Optional.of(paid));

        saga.handle(refundJson());

        verify(gateway).refund(ORDER.toString(), AMOUNT, "INR");
        verify(store).markRefunded(ORDER);
        ArgumentCaptor<EventEnvelope<?>> sent = ArgumentCaptor.forClass(EventEnvelope.class);
        verify(outbox).append(eq(Topics.PAYMENT_REFUNDED), sent.capture());
        assertThat(((PaymentRefunded) sent.getValue().payload()).paymentId()).isEqualTo(paid.id());
    }

    @Test
    void refundCommandForAnAlreadyRefundedPaymentAnswersAgainWithoutRefundingTwice() {
        when(store.findPayment(ORDER)).thenReturn(Optional.of(payment(PaymentStatus.REFUNDED)));

        saga.handle(refundJson());

        verify(gateway, never()).refund(anyString(), any(), anyString());
        verify(outbox).append(eq(Topics.PAYMENT_REFUNDED), any());
    }

    @Test
    void refundCommandWhenNothingWasChargedAnswersWithAnEmptyRefundAndBlocksALateCharge() {
        saga.handle(refundJson());

        verify(gateway, never()).refund(anyString(), any(), anyString());
        verify(store).markCancelled(ORDER);
        ArgumentCaptor<EventEnvelope<?>> sent = ArgumentCaptor.forClass(EventEnvelope.class);
        verify(outbox).append(eq(Topics.PAYMENT_REFUNDED), sent.capture());
        PaymentRefunded payload = (PaymentRefunded) sent.getValue().payload();
        assertThat(payload.paymentId()).isNull();
        assertThat(payload.amount()).isEqualByComparingTo("0");
    }

    @Test
    void refundCommandForAFailedPaymentCountsAsNothingCharged() {
        when(store.findPayment(ORDER)).thenReturn(Optional.of(payment(PaymentStatus.FAILED)));

        saga.handle(refundJson());

        verify(gateway, never()).refund(anyString(), any(), anyString());
        verify(store).markCancelled(ORDER);
    }

    @Test
    void refundCommandSeenBeforeIsSkipped() {
        when(processed.isProcessed(anyString(), any())).thenReturn(true);

        saga.handle(refundJson());

        verify(outbox, never()).append(anyString(), any());
    }
}
