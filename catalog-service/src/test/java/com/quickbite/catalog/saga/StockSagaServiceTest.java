package com.quickbite.catalog.saga;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.quickbite.catalog.api.dto.ReservationResponse;
import com.quickbite.catalog.application.InsufficientStockException;
import com.quickbite.catalog.application.InventoryService;
import com.quickbite.catalog.domain.ReservationStatus;
import com.quickbite.common.events.EventEnvelope;
import com.quickbite.common.events.EventJson;
import com.quickbite.common.events.EventTypes;
import com.quickbite.common.events.OrderCancelled;
import com.quickbite.common.events.OrderCreated;
import com.quickbite.common.events.OrderDelivered;
import com.quickbite.common.events.StockRejected;
import com.quickbite.common.events.Topics;
import com.quickbite.common.messaging.OutboxWriter;
import com.quickbite.common.messaging.PoisonMessageException;
import com.quickbite.common.messaging.ProcessedEvents;
import com.quickbite.common.web.ApiException;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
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
class StockSagaServiceTest {

    private static class PassThroughTx extends TransactionTemplate {
        @Override
        public <T> T execute(TransactionCallback<T> action) {
            return action.doInTransaction(null);
        }
    }

    private static final UUID ORDER = UUID.randomUUID();
    private static final UUID ITEM = UUID.randomUUID();

    @Mock
    private InventoryService inventory;

    @Mock
    private OutboxWriter outbox;

    @Mock
    private ProcessedEvents processed;

    private StockSagaService saga;

    @BeforeEach
    void setUp() {
        saga = new StockSagaService(inventory, outbox, processed, new PassThroughTx());
        when(processed.isProcessed(anyString(), any())).thenReturn(false);
        when(processed.markProcessed(anyString(), any())).thenReturn(true);
    }

    private static String createdJson() {
        OrderCreated payload = new OrderCreated(ORDER, UUID.randomUUID(), UUID.randomUUID(), "Napoli",
                List.of(new OrderCreated.Item(ITEM, "Pizza", 2, new BigDecimal("249.00"))),
                new BigDecimal("498.00"), "INR", "addr", "tok_success");
        return EventJson.toJson(EventEnvelope.of(
                EventTypes.ORDER_CREATED, ORDER.toString(), "order-service", "corr-1", null, payload));
    }

    private static String cancelledJson() {
        OrderCancelled payload = new OrderCancelled(ORDER, UUID.randomUUID(), "PAYMENT_FAILED", Instant.now());
        return EventJson.toJson(EventEnvelope.of(
                EventTypes.ORDER_CANCELLED, ORDER.toString(), "order-service", "corr-1", null, payload));
    }

    private static ReservationResponse reserved() {
        return new ReservationResponse(ORDER, List.of(new ReservationResponse.Line(ITEM, 2, ReservationStatus.RESERVED)));
    }

    @Test
    void reservedStockIsAnnouncedAndCarriesTheCorrelationId() {
        when(inventory.reserve(eq(ORDER), any())).thenReturn(reserved());

        saga.handle(createdJson());

        ArgumentCaptor<EventEnvelope<?>> sent = ArgumentCaptor.forClass(EventEnvelope.class);
        verify(outbox).append(eq(Topics.STOCK_RESERVED), sent.capture());
        assertThat(sent.getValue().eventType()).isEqualTo(EventTypes.STOCK_RESERVED);
        assertThat(sent.getValue().aggregateId()).isEqualTo(ORDER.toString());
        assertThat(sent.getValue().correlationId()).isEqualTo("corr-1");
    }

    @Test
    void notEnoughStockIsAnnouncedAsRejected() {
        when(inventory.reserve(eq(ORDER), any())).thenThrow(new InsufficientStockException(ITEM));

        saga.handle(createdJson());

        ArgumentCaptor<EventEnvelope<?>> sent = ArgumentCaptor.forClass(EventEnvelope.class);
        verify(outbox).append(eq(Topics.STOCK_REJECTED), sent.capture());
        StockRejected payload = (StockRejected) sent.getValue().payload();
        assertThat(payload.unavailableItems()).containsExactly(ITEM);
    }

    @Test
    void unknownItemIsAlsoRejected() {
        when(inventory.reserve(eq(ORDER), any())).thenThrow(new ApiException(HttpStatus.NOT_FOUND, "No stock record"));

        saga.handle(createdJson());

        verify(outbox).append(eq(Topics.STOCK_REJECTED), any());
    }

    @Test
    void temporaryProblemsAreRethrownSoTheRetryTopicTakesOver() {
        when(inventory.reserve(eq(ORDER), any()))
                .thenThrow(new ApiException(HttpStatus.CONFLICT, "Stock is being updated concurrently, please retry"));

        assertThatThrownBy(() -> saga.handle(createdJson())).isInstanceOf(ApiException.class);

        verify(outbox, never()).append(anyString(), any());
        verify(processed, never()).markProcessed(anyString(), any());
    }

    @Test
    void anEventSeenBeforeIsSkippedWithoutTouchingStock() {
        when(processed.isProcessed(anyString(), any())).thenReturn(true);

        saga.handle(createdJson());

        verify(inventory, never()).reserve(any(), any());
        verify(outbox, never()).append(anyString(), any());
    }

    @Test
    void aRaceOnTheMarkMeansNoSecondOutgoingEvent() {
        when(inventory.reserve(eq(ORDER), any())).thenReturn(reserved());
        when(processed.markProcessed(anyString(), any())).thenReturn(false); // another delivery won the race

        saga.handle(createdJson());

        verify(outbox, never()).append(anyString(), any());
    }

    @Test
    void cancelReleasesStockAndAnnouncesIt() {
        when(inventory.release(ORDER)).thenReturn(reserved());

        saga.handle(cancelledJson());

        verify(outbox).append(eq(Topics.STOCK_RELEASED), any());
    }

    @Test
    void cancelWithoutAReservationAnnouncesNothingButIsRemembered() {
        when(inventory.release(ORDER)).thenThrow(new ApiException(HttpStatus.NOT_FOUND, "none"));

        saga.handle(cancelledJson());

        verify(outbox, never()).append(anyString(), any());
        verify(processed).markProcessed(anyString(), any());
    }

    @Test
    void garbageIsAPoisonMessage() {
        assertThatThrownBy(() -> saga.handle("{nope")).isInstanceOf(PoisonMessageException.class);
    }

    @Test
    void unknownEventTypesAreIgnored() {
        saga.handle(EventJson.toJson(EventEnvelope.of(
                "SomethingElse", ORDER.toString(), "x", null, null, Map.of("a", 1))));

        verify(inventory, never()).reserve(any(), any());
    }

    private static String deliveredJson() {
        return EventJson.toJson(EventEnvelope.of(EventTypes.ORDER_DELIVERED, ORDER.toString(), "delivery-service",
                "corr-1", null, new OrderDelivered(ORDER, UUID.randomUUID(), Instant.now())));
    }

    @Test
    void deliveredOrderCommitsItsStock() {
        saga.handle(deliveredJson());

        verify(inventory).commit(ORDER);
        verify(processed).markProcessed(anyString(), any());
    }

    @Test
    void deliveredOrderWithoutAReservationIsRememberedAndIgnored() {
        when(inventory.commit(ORDER)).thenThrow(new ApiException(HttpStatus.NOT_FOUND, "none"));

        saga.handle(deliveredJson());

        verify(processed).markProcessed(anyString(), any());
    }

    @Test
    void otherCommitProblemsAreRetried() {
        when(inventory.commit(ORDER)).thenThrow(new ApiException(HttpStatus.CONFLICT, "already RELEASED"));

        assertThatThrownBy(() -> saga.handle(deliveredJson())).isInstanceOf(ApiException.class);

        verify(processed, never()).markProcessed(anyString(), any());
    }
}
