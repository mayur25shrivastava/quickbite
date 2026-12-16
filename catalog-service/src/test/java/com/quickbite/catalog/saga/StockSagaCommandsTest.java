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
import com.quickbite.common.events.ReleaseStockCommand;
import com.quickbite.common.events.ReserveStockCommand;
import com.quickbite.common.events.StockReleased;
import com.quickbite.common.events.Topics;
import com.quickbite.common.messaging.OutboxWriter;
import com.quickbite.common.messaging.ProcessedEvents;
import com.quickbite.common.web.ApiException;
import java.util.List;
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

/** The catalog's side of ORCHESTRATION: it obeys the commands of the order orchestrator and always answers. */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class StockSagaCommandsTest {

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

    private static String reserveJson() {
        return EventJson.toJson(EventEnvelope.of(EventTypes.RESERVE_STOCK, ORDER.toString(), "order-service",
                "corr-1", null, new ReserveStockCommand(ORDER, List.of(new ReserveStockCommand.Line(ITEM, 2)))));
    }

    private static String releaseJson() {
        return EventJson.toJson(EventEnvelope.of(EventTypes.RELEASE_STOCK, ORDER.toString(), "order-service",
                "corr-1", null, new ReleaseStockCommand(ORDER, "Payment failed")));
    }

    private static ReservationResponse reserved() {
        return new ReservationResponse(ORDER, List.of(new ReservationResponse.Line(ITEM, 2, ReservationStatus.RESERVED)));
    }

    @Test
    void reserveStockCommandReservesAndAnswersStockReserved() {
        when(inventory.reserve(eq(ORDER), any())).thenReturn(reserved());

        saga.handle(reserveJson());

        ArgumentCaptor<EventEnvelope<?>> sent = ArgumentCaptor.forClass(EventEnvelope.class);
        verify(outbox).append(eq(Topics.STOCK_RESERVED), sent.capture());
        assertThat(sent.getValue().correlationId()).isEqualTo("corr-1");
    }

    @Test
    void reserveStockCommandWithoutEnoughStockAnswersStockRejected() {
        when(inventory.reserve(eq(ORDER), any())).thenThrow(new InsufficientStockException(ITEM));

        saga.handle(reserveJson());

        verify(outbox).append(eq(Topics.STOCK_REJECTED), any());
    }

    @Test
    void reserveStockCommandSeenBeforeIsSkipped() {
        when(processed.isProcessed(anyString(), any())).thenReturn(true);

        saga.handle(reserveJson());

        verify(inventory, never()).reserve(any(), any());
        verify(outbox, never()).append(anyString(), any());
    }

    @Test
    void releaseStockCommandReleasesAndAnswersStockReleased() {
        when(inventory.release(ORDER)).thenReturn(reserved());

        saga.handle(releaseJson());

        ArgumentCaptor<EventEnvelope<?>> sent = ArgumentCaptor.forClass(EventEnvelope.class);
        verify(outbox).append(eq(Topics.STOCK_RELEASED), sent.capture());
        assertThat(((StockReleased) sent.getValue().payload()).reason()).isEqualTo("Payment failed");
    }

    @Test
    void releaseStockCommandAnswersEvenWhenNothingWasReserved() {
        when(inventory.release(ORDER)).thenThrow(new ApiException(HttpStatus.NOT_FOUND, "none"));

        saga.handle(releaseJson());

        ArgumentCaptor<EventEnvelope<?>> sent = ArgumentCaptor.forClass(EventEnvelope.class);
        verify(outbox).append(eq(Topics.STOCK_RELEASED), sent.capture());   // the orchestrator is waiting for this
        assertThat(((StockReleased) sent.getValue().payload()).reason()).contains("nothing was reserved");
    }

    @Test
    void releaseStockCommandOnCommittedStockAnswersWithoutReleasing() {
        when(inventory.release(ORDER)).thenThrow(new ApiException(HttpStatus.CONFLICT, "committed"));

        saga.handle(releaseJson());

        ArgumentCaptor<EventEnvelope<?>> sent = ArgumentCaptor.forClass(EventEnvelope.class);
        verify(outbox).append(eq(Topics.STOCK_RELEASED), sent.capture());
        assertThat(((StockReleased) sent.getValue().payload()).reason()).contains("already committed");
    }

    @Test
    void releaseStockCommandHitByATemporaryProblemIsRetried() {
        when(inventory.release(ORDER)).thenThrow(new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "busy"));

        assertThatThrownBy(() -> saga.handle(releaseJson())).isInstanceOf(ApiException.class);

        verify(outbox, never()).append(anyString(), any());
    }
}
