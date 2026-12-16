package com.quickbite.search.index;

import com.quickbite.common.events.EventEnvelope;
import com.quickbite.common.events.MenuChanged;
import com.quickbite.common.messaging.EventParsing;
import com.quickbite.common.messaging.PoisonMessageException;
import com.quickbite.common.messaging.ProcessedEvents;
import com.quickbite.search.embedding.Embedder;
import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Keeps the search index in step with the catalog: one {@code MenuChanged} event = the whole current state of one dish,
 * so the index row is simply replaced. Safe to repeat (processed_events) and safe against reordering (version guard).
 */
@Service
public class SearchIndexer {

    public static final String CONSUMER = "search-service-indexer";

    private static final Logger log = LoggerFactory.getLogger(SearchIndexer.class);

    private final IndexStore store;
    private final Embedder embedder;
    private final ProcessedEvents processed;
    private final TransactionTemplate tx;

    public SearchIndexer(IndexStore store, Embedder embedder, ProcessedEvents processed, TransactionTemplate tx) {
        this.store = store;
        this.embedder = embedder;
        this.processed = processed;
        this.tx = tx;
    }

    /** One raw Kafka message from {@code catalog.menu.changed.v1}. */
    public void onMenuChanged(String json) {
        EventEnvelope<MenuChanged> event = EventParsing.parse(json, MenuChanged.class);
        MenuChanged menu = event.payload();
        if (menu == null || menu.itemId() == null || menu.restaurantId() == null
                || menu.itemName() == null || menu.restaurantName() == null) {
            throw new PoisonMessageException("MenuChanged without item or restaurant", null);
        }
        if (processed.isProcessed(CONSUMER, event.eventId())) {
            return; // redelivery
        }
        Instant version = event.occurredAt();
        Instant known = store.versionAt(menu.itemId());
        if (known != null && known.isAfter(version)) {
            // an older event arrived after a newer one (retry topics reorder): the newer state is already indexed
            tx.executeWithoutResult(s -> processed.markProcessed(CONSUMER, event.eventId()));
            return;
        }
        float[] vector = embedder.embed(DishText.forEmbedding(menu));
        tx.executeWithoutResult(s -> {
            if (processed.markProcessed(CONSUMER, event.eventId())) {
                store.upsert(menu, vector, embedder.model(), version);
            }
        });
        log.info("Dish indexed itemId={} name={} available={}", menu.itemId(), menu.itemName(), menu.available());
    }
}
