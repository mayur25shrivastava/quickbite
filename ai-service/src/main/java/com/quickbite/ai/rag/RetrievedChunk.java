package com.quickbite.ai.rag;

import java.util.UUID;

/** A chunk returned by a similarity search, with its cosine similarity (1 = same direction, 0 = unrelated). */
public record RetrievedChunk(UUID id, String sourceType, String sourceId, String title, String content,
                             String contentHash, double score) {
}
