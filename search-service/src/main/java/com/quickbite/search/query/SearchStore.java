package com.quickbite.search.query;

import com.quickbite.search.embedding.Vectors;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

/** The two searches, each as one SQL statement. */
@Repository
public class SearchStore {

    private static final String COLUMNS =
            "ref_id, restaurant_id, restaurant_name, cuisine, title, body, category, price, available";

    private final JdbcTemplate jdbc;

    public SearchStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Full-text search. {@code tsQuery} is in to_tsquery syntax (built by {@link TextQuery}), words joined by OR. Postgres
     * stems both sides ("pizzas" matches "pizza"). Ranked by ts_rank_cd, which rewards matches in the title (weight A).
     */
    public List<DishRow> text(String tsQuery, Filters filters, int limit) {
        if (tsQuery.isBlank()) {
            return List.of();
        }
        List<Object> args = new ArrayList<>();
        args.add(tsQuery);
        String sql = "SELECT " + COLUMNS + ", ts_rank_cd(tsv, q) AS score FROM search_documents, "
                + "to_tsquery('english', ?) q WHERE tsv @@ q" + filters.sql(args)
                + " ORDER BY score DESC, title LIMIT ?";
        args.add(limit);
        return jdbc.query(sql, MAPPER, args.toArray());
    }

    /**
     * Nearest neighbours by cosine distance (HNSW index), keeping only dishes at least {@code minSimilarity} similar:
     * the nearest neighbour of a nonsense query is still "nearest", so without a floor every search would return something.
     * Only vectors of the same model are compared.
     */
    public List<DishRow> semantic(float[] query, String embeddingModel, double minSimilarity, Filters filters, int limit) {
        String vector = Vectors.toPgVector(query);
        List<Object> args = new ArrayList<>();
        args.add(vector);
        args.add(embeddingModel);
        String where = filters.sql(args);
        args.add(vector);
        args.add(limit);
        String sql = "SELECT " + COLUMNS + ", 1 - (embedding <=> ?::vector) AS score FROM search_documents "
                + "WHERE embedding_model = ?" + where + " ORDER BY embedding <=> ?::vector LIMIT ?";
        List<DishRow> rows = jdbc.query(sql, MAPPER, args.toArray());
        return rows.stream().filter(r -> r.score() >= minSimilarity).toList();
    }

    private static final RowMapper<DishRow> MAPPER = (rs, i) -> new DishRow(
            rs.getObject("ref_id", UUID.class), rs.getObject("restaurant_id", UUID.class), rs.getString("restaurant_name"),
            rs.getString("cuisine"), rs.getString("title"), rs.getString("body"), rs.getString("category"),
            rs.getBigDecimal("price"), rs.getBoolean("available"), rs.getDouble("score"));
}
