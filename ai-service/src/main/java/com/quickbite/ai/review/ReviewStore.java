package com.quickbite.ai.review;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** SQL of the review pipeline (reviews, review_analysis, restaurant_review_summary). */
@Repository
public class ReviewStore {

    private final JdbcTemplate jdbc;
    private final ObjectMapper json;

    public ReviewStore(JdbcTemplate jdbc, ObjectMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    /** Throws DuplicateKeyException when the order already has a review (unique order_id). */
    public void insertReview(UUID id, UUID orderId, UUID restaurantId, UUID userId, int rating, String text) {
        jdbc.update("INSERT INTO reviews (id, order_id, restaurant_id, user_id, rating, text) VALUES (?, ?, ?, ?, ?, ?)",
                id, orderId, restaurantId, userId, rating, text);
    }

    public boolean analysisExists(UUID reviewId) {
        Long n = jdbc.queryForObject("SELECT COUNT(*) FROM review_analysis WHERE review_id = ?", Long.class, reviewId);
        return n != null && n > 0;
    }

    /** True when a row was inserted; false when this review was analysed before (nothing changes, nothing is counted twice). */
    public boolean insertAnalysis(UUID reviewId, UUID restaurantId, int rating, ReviewAnalysis analysis, String source,
                                  Integer promptVersion, String model) {
        return jdbc.update("""
                INSERT INTO review_analysis (review_id, restaurant_id, rating, sentiment, aspects, summary, source, prompt_version, model)
                VALUES (?, ?, ?, ?, ?::jsonb, ?, ?, ?, ?)
                ON CONFLICT (review_id) DO NOTHING""",
                reviewId, restaurantId, rating, analysis.sentiment(), aspectsJson(analysis), analysis.summary(), source,
                promptVersion, model) == 1;
    }

    public void markAnalyzed(UUID reviewId) {
        jdbc.update("UPDATE reviews SET status = 'ANALYZED' WHERE id = ?", reviewId);
    }

    /**
     * Serialises the summary recomputation of one restaurant: the lock is held until the transaction ends, so two reviews of
     * the same restaurant analysed at the same moment cannot each compute from a state without the other.
     */
    public void lockRestaurant(UUID restaurantId) {
        jdbc.queryForList("SELECT pg_advisory_xact_lock(hashtextextended(?, 0))", restaurantId.toString());
    }

    public SummaryText.Stats loadStats(UUID restaurantId) {
        var base = jdbc.queryForObject("""
                SELECT COUNT(*) AS n,
                       COUNT(*) FILTER (WHERE sentiment = 'POSITIVE') AS pos,
                       COUNT(*) FILTER (WHERE sentiment = 'NEUTRAL') AS neu,
                       COUNT(*) FILTER (WHERE sentiment = 'NEGATIVE') AS neg
                FROM review_analysis WHERE restaurant_id = ?""",
                (rs, i) -> new int[] {rs.getInt("n"), rs.getInt("pos"), rs.getInt("neu"), rs.getInt("neg")}, restaurantId);
        BigDecimal avg = jdbc.queryForObject("SELECT COALESCE(AVG(rating), 0) FROM review_analysis WHERE restaurant_id = ?",
                BigDecimal.class, restaurantId);

        Map<String, int[]> counts = new LinkedHashMap<>();   // aspect -> {positive, neutral, negative}
        jdbc.query("""
                SELECT e->>'name' AS name, e->>'sentiment' AS sentiment, COUNT(*) AS n
                FROM review_analysis a, jsonb_array_elements(a.aspects) e
                WHERE a.restaurant_id = ? GROUP BY 1, 2""",
                rs -> {
                    int[] c = counts.computeIfAbsent(rs.getString("name"), k -> new int[3]);
                    int n = rs.getInt("n");
                    switch (rs.getString("sentiment")) {
                        case "POSITIVE" -> c[0] += n;
                        case "NEUTRAL" -> c[1] += n;
                        default -> c[2] += n;
                    }
                }, restaurantId);
        Map<String, SummaryText.AspectCounts> aspects = new LinkedHashMap<>();
        counts.forEach((name, c) -> aspects.put(name, new SummaryText.AspectCounts(c[0], c[1], c[2])));
        return new SummaryText.Stats(base[0], avg == null ? 0 : avg.doubleValue(), base[1], base[2], base[3], aspects);
    }

    public void upsertSummary(UUID restaurantId, SummaryText.Stats stats, String summary) {
        jdbc.update("""
                INSERT INTO restaurant_review_summary (restaurant_id, review_count, avg_rating, positive_count, neutral_count,
                                                       negative_count, aspects, summary, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?::jsonb, ?, now())
                ON CONFLICT (restaurant_id) DO UPDATE SET review_count = EXCLUDED.review_count, avg_rating = EXCLUDED.avg_rating,
                    positive_count = EXCLUDED.positive_count, neutral_count = EXCLUDED.neutral_count,
                    negative_count = EXCLUDED.negative_count, aspects = EXCLUDED.aspects, summary = EXCLUDED.summary,
                    updated_at = now()""",
                restaurantId, stats.reviewCount(), BigDecimal.valueOf(stats.avgRating()).setScale(2, java.math.RoundingMode.HALF_UP),
                stats.positive(), stats.neutral(), stats.negative(), write(stats.aspects()), summary);
    }

    public Optional<SummaryRow> findSummary(UUID restaurantId) {
        List<SummaryRow> rows = jdbc.query("""
                SELECT restaurant_id, review_count, avg_rating, positive_count, neutral_count, negative_count, aspects, summary, updated_at
                FROM restaurant_review_summary WHERE restaurant_id = ?""",
                (rs, i) -> new SummaryRow(rs.getObject("restaurant_id", UUID.class), rs.getInt("review_count"),
                        rs.getBigDecimal("avg_rating"), rs.getInt("positive_count"), rs.getInt("neutral_count"),
                        rs.getInt("negative_count"), readAspects(rs.getString("aspects")), rs.getString("summary"),
                        rs.getTimestamp("updated_at").toInstant()),
                restaurantId);
        return rows.stream().findFirst();
    }

    public record SummaryRow(UUID restaurantId, int reviewCount, BigDecimal avgRating, int positive, int neutral, int negative,
                             Map<String, SummaryText.AspectCounts> aspects, String summary, Instant updatedAt) {
    }

    private String aspectsJson(ReviewAnalysis analysis) {
        return write(analysis.aspects());
    }

    private String write(Object value) {
        try {
            return json.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Could not serialise to JSON", e);
        }
    }

    private Map<String, SummaryText.AspectCounts> readAspects(String text) {
        try {
            return json.readValue(text, new com.fasterxml.jackson.core.type.TypeReference<Map<String, SummaryText.AspectCounts>>() { });
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Corrupt aspects JSON in restaurant_review_summary", e);
        }
    }
}
