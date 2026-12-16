package com.quickbite.orders.saga.orchestration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.atLeast;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.quickbite.common.events.EventEnvelope;
import com.quickbite.common.events.EventJson;
import com.quickbite.common.events.EventTypes;
import com.quickbite.common.events.OrderCreated;
import com.quickbite.common.events.PaymentCompleted;
import com.quickbite.common.events.PaymentFailed;
import com.quickbite.common.events.PaymentRefunded;
import com.quickbite.common.events.StockRejected;
import com.quickbite.common.events.StockReleased;
import com.quickbite.common.events.StockReserved;
import com.quickbite.common.events.Topics;
import com.quickbite.common.messaging.OutboxWriter;
import com.quickbite.common.messaging.ProcessedEvents;
import com.quickbite.orders.config.SagaProperties;
import com.quickbite.orders.domain.Order;
import com.quickbite.orders.domain.OrderItem;
import com.quickbite.orders.domain.OrderRepository;
import com.quickbite.orders.domain.OrderStatus;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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

/** The state machine without Spring or a database: in-memory saga store, fake clock, mocked order repository/outbox. */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class SagaOrchestratorTest {

    private static class PassThroughTx extends TransactionTemplate {
        @Override
        public <T> T execute(TransactionCallback<T> action) {
            return action.doInTransaction(null);
        }
    }

    private static class InMemorySagas implements SagaRepository {
        final Map<UUID, SagaInstance> rows = new LinkedHashMap<>();

        @Override
        public boolean insertIfAbsent(SagaInstance saga) {
            return rows.putIfAbsent(saga.orderId(), saga) == null;
        }

        @Override
        public Optional<SagaInstance> lock(UUID orderId) {
            return Optional.ofNullable(rows.get(orderId));
        }

        @Override
        public void update(SagaInstance saga) {
            rows.put(saga.orderId(), saga);
        }

        @Override
        public List<UUID> findTimedOut(Instant now, int limit) {
            return rows.values().stream()
                    .filter(s -> s.deadline() != null && s.deadline().isBefore(now))
                    .map(SagaInstance::orderId)
                    .limit(limit)
                    .toList();
        }
    }

    /** A clock the test can move forward. */
    private static class MutableClock extends Clock {
        Instant now = Instant.parse("2026-01-01T10:00:00Z");

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }

        void advance(Duration d) {
            now = now.plus(d);
        }
    }

    private static final Duration STEP_TIMEOUT = Duration.ofSeconds(60);
    private static final int MAX_ATTEMPTS = 3;

    @Mock
    private OrderRepository orders;

    @Mock
    private OutboxWriter outbox;

    @Mock
    private ProcessedEvents processed;

    private final InMemorySagas sagas = new InMemorySagas();
    private final MutableClock clock = new MutableClock();
    private SagaOrchestrator orchestrator;
    private Order order;

    @BeforeEach
    void setUp() {
        orchestrator = new SagaOrchestrator(sagas, orders, outbox, processed, new PassThroughTx(),
                new SagaProperties(STEP_TIMEOUT, MAX_ATTEMPTS), clock);
        order = Order.place(UUID.randomUUID(), UUID.randomUUID(), "Napoli",
                List.of(new OrderItem(UUID.randomUUID(), "Pizza", 1, new BigDecimal("249.00"))),
                "INR", "addr", Instant.now());
        when(orders.findById(any())).thenAnswer(call -> Optional.of(order));
        when(processed.markProcessed(anyString(), any())).thenReturn(true);
    }

    // ------------------------------------------------------------ helpers

    private static <T> String json(String type, UUID orderId, T payload) {
        return EventJson.toJson(EventEnvelope.of(type, orderId.toString(), "test", "corr-1", null, payload));
    }

    private void orderCreated() {
        OrderCreated payload = new OrderCreated(order.getId(), order.getCustomerId(), order.getRestaurantId(), "Napoli",
                List.of(new OrderCreated.Item(UUID.randomUUID(), "Pizza", 1, new BigDecimal("249.00"))),
                new BigDecimal("249.00"), "INR", "addr", "tok_success");
        orchestrator.handle(json(EventTypes.ORDER_CREATED, order.getId(), payload));
    }

    private void stockReserved() {
        orchestrator.handle(json(EventTypes.STOCK_RESERVED, order.getId(), new StockReserved(order.getId(), List.of())));
    }

    private void stockRejected() {
        orchestrator.handle(json(EventTypes.STOCK_REJECTED, order.getId(),
                new StockRejected(order.getId(), "Insufficient stock", List.of())));
    }

    private void paymentCompleted() {
        orchestrator.handle(json(EventTypes.PAYMENT_COMPLETED, order.getId(),
                new PaymentCompleted(order.getId(), UUID.randomUUID(), new BigDecimal("249.00"), "tok_success")));
    }

    private void paymentFailed() {
        orchestrator.handle(json(EventTypes.PAYMENT_FAILED, order.getId(), new PaymentFailed(order.getId(), "CARD_DECLINED")));
    }

    private void paymentRefunded() {
        orchestrator.handle(json(EventTypes.PAYMENT_REFUNDED, order.getId(),
                new PaymentRefunded(order.getId(), UUID.randomUUID(), new BigDecimal("249.00"))));
    }

    private void stockReleased() {
        orchestrator.handle(json(EventTypes.STOCK_RELEASED, order.getId(), new StockReleased(order.getId(), "x")));
    }

    private SagaState state() {
        return sagas.rows.get(order.getId()).state();
    }

    /** Everything written to the outbox so far, as "topic:eventType", in order. */
    private List<String> sent() {
        ArgumentCaptor<String> topics = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<EventEnvelope<?>> events = ArgumentCaptor.forClass(EventEnvelope.class);
        verify(outbox, atLeast(0)).append(topics.capture(), events.capture());
        List<String> result = new ArrayList<>();
        for (int i = 0; i < topics.getAllValues().size(); i++) {
            result.add(topics.getAllValues().get(i) + ":" + events.getAllValues().get(i).eventType());
        }
        return result;
    }

    private static String command(String type) {
        return Topics.SAGA_COMMAND + ":" + type;
    }

    // ------------------------------------------------------------ happy path and rejection

    @Test
    void orderCreatedStartsTheSagaAndReservesStock() {
        orderCreated();

        assertThat(state()).isEqualTo(SagaState.STOCK_PENDING);
        assertThat(sagas.rows.get(order.getId()).deadline()).isEqualTo(clock.now.plus(STEP_TIMEOUT));
        assertThat(sent()).containsExactly(command(EventTypes.RESERVE_STOCK));
    }

    @Test
    void duplicateOrderCreatedStartsOnlyOneSaga() {
        orderCreated();
        orderCreated();

        assertThat(sagas.rows).hasSize(1);
        assertThat(sent()).containsExactly(command(EventTypes.RESERVE_STOCK));
    }

    @Test
    void happyPathConfirmsTheOrder() {
        orderCreated();
        stockReserved();
        assertThat(state()).isEqualTo(SagaState.PAYMENT_PENDING);

        paymentCompleted();

        assertThat(state()).isEqualTo(SagaState.COMPLETED);
        assertThat(sagas.rows.get(order.getId()).deadline()).isNull();
        assertThat(order.getStatus()).isEqualTo(OrderStatus.CONFIRMED);
        assertThat(sent()).containsExactly(
                command(EventTypes.RESERVE_STOCK),
                command(EventTypes.CHARGE_PAYMENT),
                Topics.ORDER_CONFIRMED + ":" + EventTypes.ORDER_CONFIRMED);
    }

    @Test
    void chargeCommandCarriesTheAmountAndPaymentToken() {
        orderCreated();
        stockReserved();

        ArgumentCaptor<EventEnvelope<?>> events = ArgumentCaptor.forClass(EventEnvelope.class);
        verify(outbox, atLeast(1)).append(anyString(), events.capture());
        Object charge = events.getAllValues().stream()
                .filter(e -> e.eventType().equals(EventTypes.CHARGE_PAYMENT)).findFirst().orElseThrow().payload();
        assertThat(charge.toString()).contains("249.00").contains("INR").contains("tok_success");
    }

    @Test
    void stockRejectedRejectsTheOrderAndEndsTheSaga() {
        orderCreated();

        stockRejected();

        assertThat(state()).isEqualTo(SagaState.REJECTED);
        assertThat(order.getStatus()).isEqualTo(OrderStatus.REJECTED);
        assertThat(sent()).containsExactly(
                command(EventTypes.RESERVE_STOCK),
                Topics.ORDER_REJECTED + ":" + EventTypes.ORDER_REJECTED);
    }

    // ------------------------------------------------------------ compensation

    @Test
    void paymentFailedCancelsTheOrderAndReleasesTheStockButDoesNotRefund() {
        orderCreated();
        stockReserved();

        paymentFailed();

        assertThat(order.getStatus()).isEqualTo(OrderStatus.CANCELLED);
        assertThat(state()).isEqualTo(SagaState.RELEASE_PENDING);
        assertThat(sent()).containsExactly(
                command(EventTypes.RESERVE_STOCK),
                command(EventTypes.CHARGE_PAYMENT),
                Topics.ORDER_CANCELLED + ":" + EventTypes.ORDER_CANCELLED,
                command(EventTypes.RELEASE_STOCK));

        stockReleased();
        assertThat(state()).isEqualTo(SagaState.CANCELLED);
    }

    @Test
    void customerCancelDuringTheStockStepStopsTheSagaFromCharging() {
        orderCreated();
        order.transitionTo(OrderStatus.CANCELLED, "changed my mind", Instant.now());   // the customer cancels

        stockReserved();

        assertThat(state()).isEqualTo(SagaState.RELEASE_PENDING);
        // no ChargePayment, and no second OrderCancelled (the order was already cancelled)
        assertThat(sent()).containsExactly(command(EventTypes.RESERVE_STOCK), command(EventTypes.RELEASE_STOCK));
    }

    @Test
    void customerCancelDuringThePaymentStepRefundsFirstThenReleasesStock() {
        orderCreated();
        stockReserved();
        order.transitionTo(OrderStatus.CANCELLED, "changed my mind", Instant.now());

        paymentCompleted();                       // the payment went through anyway
        assertThat(state()).isEqualTo(SagaState.REFUND_PENDING);
        paymentRefunded();
        assertThat(state()).isEqualTo(SagaState.RELEASE_PENDING);
        stockReleased();

        assertThat(state()).isEqualTo(SagaState.CANCELLED);
        assertThat(sent()).containsExactly(
                command(EventTypes.RESERVE_STOCK),
                command(EventTypes.CHARGE_PAYMENT),
                command(EventTypes.REFUND_PAYMENT),     // reverse order of the steps: payment first ...
                command(EventTypes.RELEASE_STOCK));     // ... then the stock
    }

    @Test
    void customerCancelThenStockRejectedEndsCancelledWithoutTouchingTheOrder() {
        orderCreated();
        order.transitionTo(OrderStatus.CANCELLED, "changed my mind", Instant.now());

        stockRejected();

        assertThat(state()).isEqualTo(SagaState.CANCELLED);
        assertThat(order.getStatus()).isEqualTo(OrderStatus.CANCELLED);
        assertThat(sent()).containsExactly(command(EventTypes.RESERVE_STOCK));
    }

    // ------------------------------------------------------------ timeouts

    @Test
    void stockStepTimeoutCancelsTheOrderAndReleasesInCaseStockWasHeld() {
        orderCreated();
        clock.advance(STEP_TIMEOUT.plusSeconds(1));

        int handled = orchestrator.processTimeouts();

        assertThat(handled).isEqualTo(1);
        assertThat(order.getStatus()).isEqualTo(OrderStatus.CANCELLED);
        assertThat(state()).isEqualTo(SagaState.RELEASE_PENDING);
        assertThat(sent()).contains(command(EventTypes.RELEASE_STOCK)).doesNotContain(command(EventTypes.REFUND_PAYMENT));
    }

    @Test
    void paymentStepTimeoutRefundsFirstBecauseTheChargeMayHaveHappened() {
        orderCreated();
        stockReserved();
        clock.advance(STEP_TIMEOUT.plusSeconds(1));

        orchestrator.processTimeouts();

        assertThat(order.getStatus()).isEqualTo(OrderStatus.CANCELLED);
        assertThat(state()).isEqualTo(SagaState.REFUND_PENDING);
        assertThat(sent()).contains(command(EventTypes.REFUND_PAYMENT));
    }

    @Test
    void sagasThatAreNotDueAreLeftAlone() {
        orderCreated();
        clock.advance(STEP_TIMEOUT.minusSeconds(5));

        assertThat(orchestrator.processTimeouts()).isZero();
        assertThat(state()).isEqualTo(SagaState.STOCK_PENDING);
    }

    @Test
    void unansweredCompensationIsSentAgainAndThenMarkedStuck() {
        orderCreated();
        clock.advance(STEP_TIMEOUT.plusSeconds(1));
        orchestrator.processTimeouts();                      // -> RELEASE_PENDING (attempt 1 of the release)
        assertThat(state()).isEqualTo(SagaState.RELEASE_PENDING);

        clock.advance(STEP_TIMEOUT.plusSeconds(1));
        orchestrator.processTimeouts();                      // release sent again
        assertThat(state()).isEqualTo(SagaState.RELEASE_PENDING);
        assertThat(sent().stream().filter(command(EventTypes.RELEASE_STOCK)::equals).count()).isEqualTo(2);

        clock.advance(STEP_TIMEOUT.plusSeconds(1));
        orchestrator.processTimeouts();                      // sent again
        clock.advance(STEP_TIMEOUT.plusSeconds(1));
        orchestrator.processTimeouts();                      // attempts used up

        assertThat(state()).isEqualTo(SagaState.STUCK);
        assertThat(sagas.rows.get(order.getId()).deadline()).isNull();
    }

    // ------------------------------------------------------------ late and duplicate replies

    @Test
    void lateStockReservedAfterCancellationIsReleasedAgain() {
        orderCreated();
        clock.advance(STEP_TIMEOUT.plusSeconds(1));
        orchestrator.processTimeouts();
        stockReleased();                                      // compensation finished: CANCELLED
        assertThat(state()).isEqualTo(SagaState.CANCELLED);

        stockReserved();                                      // the reservation finally happened

        assertThat(state()).isEqualTo(SagaState.CANCELLED);
        assertThat(sent().stream().filter(command(EventTypes.RELEASE_STOCK)::equals).count()).isEqualTo(2);
    }

    @Test
    void latePaymentCompletedAfterCancellationIsRefunded() {
        orderCreated();
        stockReserved();
        clock.advance(STEP_TIMEOUT.plusSeconds(1));
        orchestrator.processTimeouts();                      // REFUND_PENDING
        paymentRefunded();
        stockReleased();
        assertThat(state()).isEqualTo(SagaState.CANCELLED);

        paymentCompleted();                                   // the charge finally went through

        assertThat(sent().stream().filter(command(EventTypes.REFUND_PAYMENT)::equals).count()).isEqualTo(2);
    }

    @Test
    void repliesInTheWrongStateAreIgnored() {
        orderCreated();

        paymentCompleted();       // we are still waiting for the stock
        paymentFailed();
        stockReleased();

        assertThat(state()).isEqualTo(SagaState.STOCK_PENDING);
        assertThat(order.getStatus()).isEqualTo(OrderStatus.PENDING);
        assertThat(sent()).containsExactly(command(EventTypes.RESERVE_STOCK));
    }

    @Test
    void alreadyHandledEventIsSkipped() {
        orderCreated();
        when(processed.markProcessed(anyString(), any())).thenReturn(false);   // redelivery

        stockReserved();

        assertThat(state()).isEqualTo(SagaState.STOCK_PENDING);
    }

    @Test
    void replyForUnknownSagaThrowsSoTheRetryTopicTriesLater() {
        assertThatThrownBy(this::stockReserved).isInstanceOf(IllegalStateException.class);
    }
}
