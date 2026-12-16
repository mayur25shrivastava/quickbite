package com.quickbite.search.index;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.quickbite.common.events.EventEnvelope;
import com.quickbite.common.events.EventJson;
import com.quickbite.common.events.EventTypes;
import com.quickbite.common.events.MenuChanged;
import com.quickbite.common.messaging.PoisonMessageException;
import com.quickbite.common.messaging.ProcessedEvents;
import com.quickbite.search.embedding.HashingEmbedder;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import java.util.function.Consumer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

class SearchIndexerTest {

    private final IndexStore store = mock(IndexStore.class);
    private final ProcessedEvents processed = mock(ProcessedEvents.class);
    private final TransactionTemplate tx = mock(TransactionTemplate.class);
    private SearchIndexer indexer;

    private final UUID itemId = UUID.randomUUID();

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        doAnswer(invocation -> {
            ((Consumer<TransactionStatus>) invocation.getArgument(0)).accept(null);
            return null;
        }).when(tx).executeWithoutResult(any());
        when(processed.markProcessed(anyString(), any())).thenReturn(true);
        indexer = new SearchIndexer(store, new HashingEmbedder(256), processed, tx);
    }

    private EventEnvelope<MenuChanged> event(Instant at, String name) {
        MenuChanged m = new MenuChanged(UUID.randomUUID(), "Napoli Corner", "Italian", itemId, name, "Classic pizza",
                new BigDecimal("249.00"), "main", true);
        return new EventEnvelope<>(UUID.randomUUID(), EventTypes.MENU_CHANGED, 1, at, null, null, itemId.toString(),
                "catalog-service", m);
    }

    @Test
    void newDishIsEmbeddedAndStored() {
        var e = event(Instant.parse("2026-01-01T10:00:00Z"), "Margherita");

        indexer.onMenuChanged(EventJson.toJson(e));

        verify(store).upsert(any(MenuChanged.class), any(float[].class), eq("hashing-concepts-v1"), eq(e.occurredAt()));
        verify(processed).markProcessed(SearchIndexer.CONSUMER, e.eventId());
    }

    @Test
    void redeliveredEventIsIgnored() {
        var e = event(Instant.parse("2026-01-01T10:00:00Z"), "Margherita");
        when(processed.isProcessed(SearchIndexer.CONSUMER, e.eventId())).thenReturn(true);

        indexer.onMenuChanged(EventJson.toJson(e));

        verify(store, never()).upsert(any(), any(), anyString(), any());
    }

    @Test
    void olderEventDoesNotOverwriteANewerOne() {
        var e = event(Instant.parse("2026-01-01T10:00:00Z"), "Old name");
        when(store.versionAt(itemId)).thenReturn(Instant.parse("2026-01-01T11:00:00Z"));

        indexer.onMenuChanged(EventJson.toJson(e));

        verify(store, never()).upsert(any(), any(), anyString(), any());
        verify(processed).markProcessed(SearchIndexer.CONSUMER, e.eventId());   // remembered, so a redelivery is skipped too
    }

    @Test
    void anotherInstanceWinningTheRaceMeansNoWrite() {
        var e = event(Instant.parse("2026-01-01T10:00:00Z"), "Margherita");
        when(processed.markProcessed(SearchIndexer.CONSUMER, e.eventId())).thenReturn(false);

        indexer.onMenuChanged(EventJson.toJson(e));

        verify(store, never()).upsert(any(), any(), anyString(), any());
    }

    @Test
    void eventWithoutADishNameIsPoison() {
        MenuChanged broken = new MenuChanged(UUID.randomUUID(), "Napoli Corner", "Italian", itemId, null, null, null, null, true);
        var e = new EventEnvelope<>(UUID.randomUUID(), EventTypes.MENU_CHANGED, 1, Instant.now(), null, null,
                itemId.toString(), "catalog-service", broken);

        assertThatThrownBy(() -> indexer.onMenuChanged(EventJson.toJson(e))).isInstanceOf(PoisonMessageException.class);
    }

    @Test
    void garbageIsPoison() {
        assertThatThrownBy(() -> indexer.onMenuChanged("not json")).isInstanceOf(PoisonMessageException.class);
        assertThat(true).isTrue();
    }
}
