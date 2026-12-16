package com.quickbite.ai.rag;

import com.quickbite.ai.config.AiProperties;
import com.quickbite.ai.llm.EmbeddingProvider;
import com.quickbite.ai.llm.EmbeddingResult;
import com.quickbite.ai.llm.LlmException;
import com.quickbite.ai.usage.UsageLog;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Component;

/** Finds the knowledge-base chunks that are closest in meaning to a question. */
@Component
public class Retriever {

    private final EmbeddingProvider embeddings;
    private final KbStore store;
    private final UsageLog usage;
    private final AiProperties.Chat settings;

    public Retriever(EmbeddingProvider embeddings, KbStore store, UsageLog usage, AiProperties properties) {
        this.embeddings = embeddings;
        this.store = store;
        this.usage = usage;
        this.settings = properties.getChat();
    }

    /** Top-k chunks with a similarity of at least min-score, best first. Throws LlmException if embedding fails. */
    public List<RetrievedChunk> retrieve(UUID userId, String question) {
        long started = System.nanoTime();
        EmbeddingResult result = embeddings.embed(List.of(question));
        if (result.vectors().size() != 1) {
            throw new LlmException("embedding provider returned " + result.vectors().size() + " vectors for one text", false);
        }
        usage.record(new UsageLog.Call(userId, "embedding", embeddings.name(), embeddings.model(), null, null,
                result.inputTokens(), 0, (System.nanoTime() - started) / 1_000_000, false, "OK", null));
        return store.nearest(result.vectors().get(0), embeddings.model(), settings.getTopK()).stream()
                .filter(chunk -> chunk.score() >= settings.getMinScore())
                .toList();
    }
}
