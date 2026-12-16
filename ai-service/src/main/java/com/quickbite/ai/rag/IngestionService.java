package com.quickbite.ai.rag;

import com.quickbite.ai.config.AiProperties;
import com.quickbite.ai.llm.EmbeddingProvider;
import com.quickbite.ai.llm.EmbeddingResult;
import com.quickbite.ai.usage.UsageLog;
import com.quickbite.common.events.EventEnvelope;
import com.quickbite.common.events.MenuChanged;
import com.quickbite.common.messaging.EventParsing;
import com.quickbite.common.messaging.ProcessedEvents;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Keeps the knowledge base in step with the world: text goes in, is cut into chunks, embedded, and stored.
 * Embedding is a network call, so it happens BEFORE the database transaction (a transaction must not hold a connection
 * while waiting for a provider). Chunks whose text did not change are not embedded again (the content hash).
 */
@Service
public class IngestionService {

    public static final String CONSUMER = "ai-service-ingestion";
    public static final String MENU = "menu";
    public static final String POLICY = "policy";

    private static final Logger log = LoggerFactory.getLogger(IngestionService.class);

    private final KbStore store;
    private final EmbeddingProvider embeddings;
    private final ProcessedEvents processed;
    private final TransactionTemplate tx;
    private final UsageLog usage;
    private final Chunker chunker;

    public IngestionService(KbStore store, EmbeddingProvider embeddings, ProcessedEvents processed, TransactionTemplate tx,
                            UsageLog usage, AiProperties properties) {
        this.store = store;
        this.embeddings = embeddings;
        this.processed = processed;
        this.tx = tx;
        this.usage = usage;
        this.chunker = new Chunker(properties.getIngestion().getChunkMaxChars(), properties.getIngestion().getChunkOverlapChars());
    }

    /** One raw Kafka message from {@code catalog.menu.changed.v1}. */
    public void onMenuChanged(String json) {
        EventEnvelope<MenuChanged> event = EventParsing.parse(json, MenuChanged.class);
        MenuChanged menu = event.payload();
        if (menu == null || menu.itemId() == null || menu.itemName() == null || menu.restaurantName() == null) {
            throw new com.quickbite.common.messaging.PoisonMessageException("MenuChanged without item or restaurant", null);
        }
        if (processed.isProcessed(CONSUMER, event.eventId())) {
            return; // redelivery: nothing to do
        }
        String sourceId = menu.itemId().toString();
        Instant version = event.occurredAt();
        Instant known = store.versionAt(MENU, sourceId);
        if (known != null && known.isAfter(version)) {
            // an older event arrived after a newer one (retry topics reorder): the newer text is already stored
            tx.executeWithoutResult(s -> processed.markProcessed(CONSUMER, event.eventId()));
            return;
        }
        write(MENU, sourceId, menu.restaurantId(), MenuChunkText.title(menu), MenuChunkText.text(menu), version, event.eventId());
        log.info("Menu item indexed itemId={} restaurant={}", sourceId, menu.restaurantName());
    }

    /** A policy document (re-run at every start; unchanged documents cost nothing). */
    public void ingestDocument(String sourceId, String title, String text) {
        write(POLICY, sourceId, null, title, text, Instant.now(), null);
    }

    private void write(String type, String sourceId, UUID restaurantId, String title, String text, Instant version, UUID eventId) {
        List<String> chunks = chunker.split(text);
        Map<Integer, String> stored = store.hashes(type, sourceId);

        List<Integer> changed = new ArrayList<>();
        List<String> hashes = new ArrayList<>();
        for (int i = 0; i < chunks.size(); i++) {
            String hash = sha256(chunks.get(i) + "|" + title);
            hashes.add(hash);
            if (!hash.equals(stored.get(i))) {
                changed.add(i);
            }
        }

        EmbeddingResult result = null;
        long started = System.nanoTime();
        if (!changed.isEmpty()) {
            result = embeddings.embed(changed.stream().map(chunks::get).toList());
            usage.record(new UsageLog.Call(null, "embedding", embeddings.name(), embeddings.model(), null, null,
                    result.inputTokens(), 0, (System.nanoTime() - started) / 1_000_000, false, "OK", null));
        }

        EmbeddingResult finalResult = result;
        tx.executeWithoutResult(status -> {
            if (eventId != null && !processed.markProcessed(CONSUMER, eventId)) {
                return; // another instance handled this event while we were embedding
            }
            for (int n = 0; n < changed.size(); n++) {
                int index = changed.get(n);
                store.upsert(type, sourceId, index, restaurantId, title, chunks.get(index), hashes.get(index),
                        finalResult.vectors().get(n), embeddings.model(), version);
            }
            store.deleteFrom(type, sourceId, chunks.size());
        });
    }

    private static String sha256(String text) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
