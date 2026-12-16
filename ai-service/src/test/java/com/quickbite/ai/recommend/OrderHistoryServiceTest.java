package com.quickbite.ai.recommend;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.quickbite.common.events.EventEnvelope;
import com.quickbite.common.events.EventJson;
import com.quickbite.common.events.EventTypes;
import com.quickbite.common.events.OrderCreated;
import com.quickbite.common.messaging.PoisonMessageException;
import com.quickbite.common.messaging.ProcessedEvents;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

class OrderHistoryServiceTest {

    private final RecommendationStore store = mock(RecommendationStore.class);
    private final ProcessedEvents processed = mock(ProcessedEvents.class);
    private final TransactionTemplate tx = mock(TransactionTemplate.class);
    private OrderHistoryService service;

    private final UUID customer = UUID.randomUUID();
    private final UUID pizza = UUID.randomUUID();
    private final UUID pasta = UUID.randomUUID();

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        doAnswer(invocation -> {
            ((Consumer<TransactionStatus>) invocation.getArgument(0)).accept(null);
            return null;
        }).when(tx).executeWithoutResult(any());
        when(processed.markProcessed(anyString(), any())).thenReturn(true);
        service = new OrderHistoryService(store, processed, tx);
    }

    private static OrderCreated.Item line(UUID id, int qty) {
        return new OrderCreated.Item(id, "dish", qty, new BigDecimal("5.00"));
    }

    private EventEnvelope<OrderCreated> event(UUID customerId, List<OrderCreated.Item> items) {
        return EventEnvelope.of(EventTypes.ORDER_CREATED, UUID.randomUUID().toString(), "order-service", null, null,
                new OrderCreated(UUID.randomUUID(), customerId, UUID.randomUUID(), "R", items, new BigDecimal("10.00"), "INR", "addr", null));
    }

    @Test
    void everyDishOfAnOrderCountsOnce() {
        var e = event(customer, List.of(line(pizza, 3), line(pasta, 1), line(pizza, 1)));

        service.onOrderCreated(EventJson.toJson(e));

        verify(store, times(1)).recordOrder(customer, pizza, e.occurredAt());
        verify(store, times(1)).recordOrder(customer, pasta, e.occurredAt());
    }

    @Test
    void theSameEventTwiceCountsOnce() {
        var e = event(customer, List.of(line(pizza, 1)));
        when(processed.isProcessed(OrderHistoryService.CONSUMER, e.eventId())).thenReturn(true);

        service.onOrderCreated(EventJson.toJson(e));

        verify(store, never()).recordOrder(any(), any(), any());
    }

    @Test
    void anotherInstanceHandlingTheSameEventMeansNoWork() {
        var e = event(customer, List.of(line(pizza, 1)));
        when(processed.markProcessed(OrderHistoryService.CONSUMER, e.eventId())).thenReturn(false);

        service.onOrderCreated(EventJson.toJson(e));

        verify(store, never()).recordOrder(any(), any(), any());
    }

    @Test
    void brokenEventsArePoison() {
        for (var bad : List.of(event(null, List.of(line(pizza, 1))), event(customer, List.of()), event(customer, null),
                event(customer, List.of(line(null, 1))))) {
            assertThatThrownBy(() -> service.onOrderCreated(EventJson.toJson(bad))).isInstanceOf(PoisonMessageException.class);
        }
        assertThatThrownBy(() -> service.onOrderCreated("not json")).isInstanceOf(PoisonMessageException.class);
    }
}
