package com.quickbite.search.index;

import com.quickbite.common.events.MenuChanged;
import com.quickbite.search.embedding.Vectors;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Writes the search index (PostgreSQL). Plain SQL: the vector type does not fit JPA well. */
@Repository
public class IndexStore {

    private final JdbcTemplate jdbc;

    public IndexStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Newest event time already applied to this dish (null when the dish is not indexed yet). */
    public Instant versionAt(UUID itemId) {
        List<Instant> rows = jdbc.query("SELECT source_version_at FROM search_documents WHERE doc_type = 'DISH' AND ref_id = ?",
                (rs, i) -> rs.getTimestamp(1).toInstant(), itemId);
        return rows.isEmpty() ? null : rows.get(0);
    }

    /** Insert or replace the dish; a row written by a NEWER event is never overwritten (guard in the WHERE clause). */
    public void upsert(MenuChanged m, float[] embedding, String embeddingModel, Instant versionAt) {
        jdbc.update("""
                INSERT INTO search_documents (doc_type, ref_id, restaurant_id, restaurant_name, cuisine, title, body, category,
                                              price, available, embedding, embedding_model, source_version_at, updated_at)
                VALUES ('DISH', ?, ?, ?, ?, ?, ?, ?, ?, ?, ?::vector, ?, ?, now())
                ON CONFLICT (doc_type, ref_id) DO UPDATE SET
                    restaurant_id = EXCLUDED.restaurant_id, restaurant_name = EXCLUDED.restaurant_name,
                    cuisine = EXCLUDED.cuisine, title = EXCLUDED.title, body = EXCLUDED.body, category = EXCLUDED.category,
                    price = EXCLUDED.price, available = EXCLUDED.available, embedding = EXCLUDED.embedding,
                    embedding_model = EXCLUDED.embedding_model, source_version_at = EXCLUDED.source_version_at,
                    updated_at = now()
                WHERE search_documents.source_version_at <= EXCLUDED.source_version_at""",
                m.itemId(), m.restaurantId(), m.restaurantName(), m.cuisine(), m.itemName(),
                m.description() == null ? "" : m.description(), m.category(), m.price(), m.available(),
                Vectors.toPgVector(embedding), embeddingModel, Timestamp.from(versionAt));
    }

    public long count() {
        Long n = jdbc.queryForObject("SELECT COUNT(*) FROM search_documents", Long.class);
        return n == null ? 0 : n;
    }
}
