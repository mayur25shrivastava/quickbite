package com.quickbite.orders.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.quickbite.common.events.EventEnvelope;
import com.quickbite.common.events.EventTypes;
import com.quickbite.common.events.OrderCreated;
import com.quickbite.common.events.Topics;
import com.quickbite.common.web.ApiException;
import com.quickbite.orders.api.dto.OrderResponse;
import com.quickbite.orders.api.dto.PlaceOrderRequest;
import com.quickbite.orders.config.OrdersProperties;
import com.quickbite.orders.domain.Order;
import com.quickbite.orders.domain.OrderItem;
import com.quickbite.orders.domain.OrderRepository;
import com.quickbite.orders.domain.OrderStatus;
import com.quickbite.orders.infrastructure.catalog.CatalogClient;
import com.quickbite.orders.infrastructure.catalog.CatalogUnavailableException;
import com.quickbite.orders.infrastructure.catalog.MenuItemInfo;
import com.quickbite.orders.infrastructure.catalog.RestaurantInfo;
import com.quickbite.orders.infrastructure.idempotency.IdempotencyStore;
import com.quickbite.orders.infrastructure.idempotency.StoredKey;
import com.quickbite.common.messaging.OutboxWriter;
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
import org.springframework.http.HttpStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

/** Order creation, idempotency decisions and cancellation, with the database, catalog and outbox mocked. */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class OrderServiceTest {

    private static class PassThroughTx extends TransactionTemplate {
        @Override
        public <T> T execute(TransactionCallback<T> action) {
            return action.doInTransaction(null);
        }
    }

    private static final UUID CUSTOMER = UUID.randomUUID();
    private static final UUID RESTAURANT = UUID.randomUUID();
    private static final UUID PIZZA = UUID.randomUUID();
    private static final String KEY = "key-1";

    @Mock
    private OrderRepository orders;

    @Mock
    private CatalogClient catalog;

    @Mock
    private IdempotencyStore idempotency;

    @Mock
    private OutboxWriter outbox;

    private ObjectMapper mapper;
    private OrderService service;

    @BeforeEach
    void setUp() {
        mapper = new ObjectMapper().findAndRegisterModules().disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
        service = new OrderService(orders, catalog, idempotency, outbox, new PassThroughTx(), mapper,
                new OrdersProperties("INR"));
        when(catalog.findRestaurant(RESTAURANT)).thenReturn(Optional.of(new RestaurantInfo(RESTAURANT, "Napoli", true)));
        when(catalog.findMenu(RESTAURANT)).thenReturn(Optional.of(List.of(
                new MenuItemInfo(PIZZA, "Pizza", new BigDecimal("249.00"), true))));
        when(idempotency.find(any(), anyString())).thenReturn(Optional.empty());
        when(idempotency.tryInsert(any(), anyString(), anyString(), any())).thenReturn(true);
        when(orders.saveAndFlush(any(Order.class))).thenAnswer(call -> call.getArgument(0));
    }

    private static PlaceOrderRequest request(int qty) {
        return new PlaceOrderRequest(RESTAURANT, List.of(new PlaceOrderRequest.Line(PIZZA, qty)), "  12 Lake Road ", null);
    }

    private static Order pendingOrder() {
        return Order.place(CUSTOMER, RESTAURANT, "Napoli",
                List.of(new OrderItem(PIZZA, "Pizza", 1, new BigDecimal("249.00"))), "INR", "addr", Instant.now());
    }

    // ------------------------------------------------------------------ place order

    @Test
    void newOrderIsSavedWithItsOutboxEventAndItsResponseIsStored() throws Exception {
        OrderResult result = service.placeOrder(CUSTOMER, KEY, request(2));

        assertThat(result.replayed()).isFalse();
        OrderResponse response = result.order();
        assertThat(response.status()).isEqualTo("PENDING");
        assertThat(response.totalAmount()).isEqualByComparingTo("498.00");
        assertThat(response.currency()).isEqualTo("INR");
        assertThat(response.deliveryAddress()).isEqualTo("12 Lake Road");

        verify(orders).saveAndFlush(any(Order.class));

        ArgumentCaptor<EventEnvelope<?>> event = ArgumentCaptor.forClass(EventEnvelope.class);
        verify(outbox).append(eq(Topics.ORDER_CREATED), event.capture());
        assertThat(event.getValue().eventType()).isEqualTo(EventTypes.ORDER_CREATED);
        assertThat(event.getValue().aggregateId()).isEqualTo(response.id().toString());
        OrderCreated payload = (OrderCreated) event.getValue().payload();
        assertThat(payload.customerId()).isEqualTo(CUSTOMER);
        assertThat(payload.totalAmount()).isEqualByComparingTo("498.00");
        assertThat(payload.items()).hasSize(1);

        ArgumentCaptor<String> body = ArgumentCaptor.forClass(String.class);
        verify(idempotency).complete(eq(CUSTOMER), eq(KEY), eq(response.id()), eq(201), body.capture());
        assertThat(mapper.readValue(body.getValue(), OrderResponse.class).id()).isEqualTo(response.id());
    }

    @Test
    void retryOfAnAlreadyHandledRequestIsReplayedWithoutTouchingAnythingElse() throws Exception {
        OrderResult first = service.placeOrder(CUSTOMER, KEY, request(2));
        String hash = RequestFingerprint.of(request(2));
        String storedBody = mapper.writeValueAsString(first.order());
        when(idempotency.find(CUSTOMER, KEY))
                .thenReturn(Optional.of(new StoredKey(hash, first.order().id(), 201, storedBody)));
        org.mockito.Mockito.clearInvocations(orders, outbox, catalog);

        OrderResult second = service.placeOrder(CUSTOMER, KEY, request(2));

        assertThat(second.replayed()).isTrue();
        assertThat(second.order()).isEqualTo(first.order());
        verifyNoInteractions(orders, outbox, catalog);
    }

    @Test
    void sameKeyWithADifferentRequestIs422() {
        when(idempotency.find(CUSTOMER, KEY))
                .thenReturn(Optional.of(new StoredKey(RequestFingerprint.of(request(1)), UUID.randomUUID(), 201, "{}")));

        assertThatThrownBy(() -> service.placeOrder(CUSTOMER, KEY, request(3)))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY));
        verify(orders, never()).saveAndFlush(any());
        verify(outbox, never()).append(anyString(), any());
    }

    @Test
    void losingTheRaceReplaysTheWinnersResponseAndCreatesNothing() throws Exception {
        // First lookup: nothing yet. Then another request commits the same key before our INSERT.
        OrderResult winner = service.placeOrder(CUSTOMER, "other-key", request(2));
        org.mockito.Mockito.clearInvocations(orders, outbox);
        StoredKey stored = new StoredKey(
                RequestFingerprint.of(request(2)), winner.order().id(), 201, mapper.writeValueAsString(winner.order()));
        when(idempotency.find(CUSTOMER, KEY)).thenReturn(Optional.empty(), Optional.of(stored));
        when(idempotency.tryInsert(eq(CUSTOMER), eq(KEY), anyString(), any())).thenReturn(false);

        OrderResult result = service.placeOrder(CUSTOMER, KEY, request(2));

        assertThat(result.replayed()).isTrue();
        assertThat(result.order().id()).isEqualTo(winner.order().id());
        verify(orders, never()).saveAndFlush(any());
        verify(outbox, never()).append(anyString(), any());
    }

    @Test
    void losingTheRaceToADifferentRequestIs422() {
        StoredKey stored = new StoredKey(RequestFingerprint.of(request(1)), UUID.randomUUID(), 201, "{}");
        when(idempotency.find(CUSTOMER, KEY)).thenReturn(Optional.empty(), Optional.of(stored));
        when(idempotency.tryInsert(eq(CUSTOMER), eq(KEY), anyString(), any())).thenReturn(false);

        assertThatThrownBy(() -> service.placeOrder(CUSTOMER, KEY, request(5)))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY));
    }

    @Test
    void requestStillBeingProcessedIsAConflict() {
        when(idempotency.find(CUSTOMER, KEY))
                .thenReturn(Optional.of(new StoredKey(RequestFingerprint.of(request(1)), null, null, null)));

        assertThatThrownBy(() -> service.placeOrder(CUSTOMER, KEY, request(1)))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.getStatus()).isEqualTo(HttpStatus.CONFLICT));
    }

    @Test
    void badKeyIsRejectedBeforeAnythingElseHappens() {
        assertThatThrownBy(() -> service.placeOrder(CUSTOMER, "bad key!", request(1)))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST));
        verifyNoInteractions(idempotency, catalog, orders, outbox);
    }

    @Test
    void unknownRestaurantIs404AndTheKeyIsNotConsumed() {
        when(catalog.findRestaurant(RESTAURANT)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.placeOrder(CUSTOMER, KEY, request(1)))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.getStatus()).isEqualTo(HttpStatus.NOT_FOUND));
        verify(idempotency, never()).tryInsert(any(), anyString(), anyString(), any());
    }

    @Test
    void catalogOutageIs503AndNothingIsWritten() {
        when(catalog.findMenu(RESTAURANT)).thenThrow(new CatalogUnavailableException(new RuntimeException("timeout")));

        assertThatThrownBy(() -> service.placeOrder(CUSTOMER, KEY, request(1)))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.getStatus()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE));
        verify(idempotency, never()).tryInsert(any(), anyString(), anyString(), any());
        verify(orders, never()).saveAndFlush(any());
        verify(outbox, never()).append(anyString(), any());
    }

    @Test
    void pricingProblemsAreReportedBeforeAnythingIsWritten() {
        PlaceOrderRequest unknownItem = new PlaceOrderRequest(
                RESTAURANT, List.of(new PlaceOrderRequest.Line(UUID.randomUUID(), 1)), "addr", null);

        assertThatThrownBy(() -> service.placeOrder(CUSTOMER, KEY, unknownItem))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY));
        verify(idempotency, never()).tryInsert(any(), anyString(), anyString(), any());
    }

    // ------------------------------------------------------------------ cancel

    @Test
    void cancellingAPendingOrderMovesItAndWritesTheEvent() {
        Order order = pendingOrder();
        when(orders.findByIdAndCustomerId(order.getId(), CUSTOMER)).thenReturn(Optional.of(order));

        OrderResponse response = service.cancelOrder(CUSTOMER, order.getId(), "  too slow ");

        assertThat(response.status()).isEqualTo("CANCELLED");
        assertThat(order.getStatus()).isEqualTo(OrderStatus.CANCELLED);
        assertThat(order.getHistory().get(1).getReason()).isEqualTo("too slow");
        verify(outbox).append(eq(Topics.ORDER_CANCELLED), any());
    }

    @Test
    void cancelWithoutAReasonUsesTheDefault() {
        Order order = pendingOrder();
        when(orders.findByIdAndCustomerId(order.getId(), CUSTOMER)).thenReturn(Optional.of(order));

        service.cancelOrder(CUSTOMER, order.getId(), null);

        assertThat(order.getHistory().get(1).getReason()).isEqualTo("Cancelled by customer");
    }

    @Test
    void cancellingTwiceIsHarmlessAndPublishesOnlyOnce() {
        Order order = pendingOrder();
        when(orders.findByIdAndCustomerId(order.getId(), CUSTOMER)).thenReturn(Optional.of(order));

        service.cancelOrder(CUSTOMER, order.getId(), "x");
        OrderResponse second = service.cancelOrder(CUSTOMER, order.getId(), "x");

        assertThat(second.status()).isEqualTo("CANCELLED");
        verify(outbox, org.mockito.Mockito.times(1)).append(anyString(), any());
        assertThat(order.getHistory()).hasSize(2);
    }

    @Test
    void aConfirmedOrderCannotBeCancelledByTheCustomer() {
        Order order = pendingOrder();
        order.transitionTo(OrderStatus.CONFIRMED, "paid", Instant.now());
        when(orders.findByIdAndCustomerId(order.getId(), CUSTOMER)).thenReturn(Optional.of(order));

        assertThatThrownBy(() -> service.cancelOrder(CUSTOMER, order.getId(), null))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.getStatus()).isEqualTo(HttpStatus.CONFLICT));
        verify(outbox, never()).append(anyString(), any());
    }

    @Test
    void someoneElsesOrderLooksLikeAMissingOne() {
        UUID orderId = UUID.randomUUID();
        when(orders.findByIdAndCustomerId(orderId, CUSTOMER)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.cancelOrder(CUSTOMER, orderId, null))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.getStatus()).isEqualTo(HttpStatus.NOT_FOUND));
    }
}
