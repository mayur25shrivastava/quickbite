package com.quickbite.ai.recommend;

import com.quickbite.common.events.EventEnvelope;
import com.quickbite.common.events.OrderCreated;
import com.quickbite.common.messaging.EventParsing;
import com.quickbite.common.messaging.PoisonMessageException;
import com.quickbite.common.messaging.ProcessedEvents;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Builds the order history behind the recommendations from {@code order.order.created.v1}. Counting is not idempotent, so the
 * event id is recorded in the same transaction as the counters: a redelivered event counts once. A dish counts once per
 * order, whatever its quantity.
 */
@Service
public class OrderHistoryService {

    public static final String CONSUMER = "ai-order-history";

    private static final Logger log = LoggerFactory.getLogger(OrderHistoryService.class);

    private final RecommendationStore store;
    private final ProcessedEvents processed;
    private final TransactionTemplate tx;

    public OrderHistoryService(RecommendationStore store, ProcessedEvents processed, TransactionTemplate tx) {
        this.store = store;
        this.processed = processed;
        this.tx = tx;
    }

    public void onOrderCreated(String json) {
        EventEnvelope<OrderCreated> event = EventParsing.parse(json, OrderCreated.class);
        OrderCreated order = event.payload();
        if (order == null || order.customerId() == null || order.items() == null || order.items().isEmpty()) {
            throw new PoisonMessageException("OrderCreated without customer or items", null);
        }
        Set<UUID> itemIds = new LinkedHashSet<>();
        for (OrderCreated.Item item : order.items()) {
            if (item == null || item.itemId() == null) {
                throw new PoisonMessageException("OrderCreated with an item without id", null);
            }
            itemIds.add(item.itemId());
        }
        if (processed.isProcessed(CONSUMER, event.eventId())) {
            return;
        }
        tx.executeWithoutResult(s -> {
            if (!processed.markProcessed(CONSUMER, event.eventId())) {
                return;   // another instance is handling this exact event
            }
            for (UUID itemId : itemIds) {
                store.recordOrder(order.customerId(), itemId, event.occurredAt());
            }
        });
        log.info("Order history updated orderId={} items={}", order.orderId(), itemIds.size());
    }
}
