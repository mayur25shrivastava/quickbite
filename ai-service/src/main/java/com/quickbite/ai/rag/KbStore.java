package com.quickbite.ai.rag;

import com.quickbite.ai.llm.Vectors;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** The knowledge base in PostgreSQL (pgvector). Plain SQL: the vector type and operators do not fit JPA well. */
@Repository
public class KbStore {

    private final JdbcTemplate jdbc;

    public KbStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** content_hash of every stored chunk of one source, by chunk index, so unchanged chunks are not embedded again. */
    public Map<Integer, String> hashes(String sourceType, String sourceId) {
        Map<Integer, String> out = new HashMap<>();
        jdbc.query("SELECT chunk_index, content_hash FROM kb_chunks WHERE source_type = ? AND source_id = ?",
                rs -> {
                    out.put(rs.getInt("chunk_index"), rs.getString("content_hash"));
                },
                sourceType, sourceId);
        return out;
    }

    /** Newest event time already applied to this source (null when unknown). */
    public Instant versionAt(String sourceType, String sourceId) {
        List<Instant> rows = jdbc.query(
                "SELECT MAX(source_version_at) AS v FROM kb_chunks WHERE source_type = ? AND source_id = ?",
                (rs, i) -> rs.getTimestamp("v") == null ? null : rs.getTimestamp("v").toInstant(),
                sourceType, sourceId);
        return rows.isEmpty() ? null : rows.get(0);
    }

    public void upsert(String sourceType, String sourceId, int chunkIndex, UUID restaurantId, String title, String content,
                       String contentHash, float[] embedding, String embeddingModel, Instant versionAt) {
        jdbc.update("""
                INSERT INTO kb_chunks (source_type, source_id, chunk_index, restaurant_id, title, content, content_hash,
                                       embedding, embedding_model, source_version_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?::vector, ?, ?, now())
                ON CONFLICT (source_type, source_id, chunk_index) DO UPDATE SET
                    restaurant_id = EXCLUDED.restaurant_id, title = EXCLUDED.title, content = EXCLUDED.content,
                    content_hash = EXCLUDED.content_hash, embedding = EXCLUDED.embedding,
                    embedding_model = EXCLUDED.embedding_model, source_version_at = EXCLUDED.source_version_at,
                    updated_at = now()
                WHERE kb_chunks.source_version_at <= EXCLUDED.source_version_at""",
                sourceType, sourceId, chunkIndex, restaurantId, title, content, contentHash,
                Vectors.toPgVector(embedding), embeddingModel, java.sql.Timestamp.from(versionAt));
    }

    /** After a text got shorter: remove the chunks beyond the new count. */
    public void deleteFrom(String sourceType, String sourceId, int firstIndexToDelete) {
        jdbc.update("DELETE FROM kb_chunks WHERE source_type = ? AND source_id = ? AND chunk_index >= ?",
                sourceType, sourceId, firstIndexToDelete);
    }

    /** The {@code limit} chunks closest to the query vector, best first. Only vectors of the same model are compared. */
    public List<RetrievedChunk> nearest(float[] query, String embeddingModel, int limit) {
        String vector = Vectors.toPgVector(query);
        return jdbc.query("""
                SELECT id, source_type, source_id, title, content, content_hash,
                       1 - (embedding <=> ?::vector) AS score
                FROM kb_chunks
                WHERE embedding_model = ?
                ORDER BY embedding <=> ?::vector
                LIMIT ?""",
                (rs, i) -> new RetrievedChunk(rs.getObject("id", UUID.class), rs.getString("source_type"),
                        rs.getString("source_id"), rs.getString("title"), rs.getString("content"),
                        rs.getString("content_hash"), rs.getDouble("score")),
                vector, embeddingModel, vector, limit);
    }

    public long count() {
        Long n = jdbc.queryForObject("SELECT COUNT(*) FROM kb_chunks", Long.class);
        return n == null ? 0 : n;
    }
}
