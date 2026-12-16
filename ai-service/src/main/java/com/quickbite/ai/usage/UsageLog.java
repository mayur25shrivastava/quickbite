package com.quickbite.ai.usage;

import com.quickbite.ai.cost.CostCalculator;
import java.math.BigDecimal;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** The ledger of model calls ({@code llm_calls}): who, which prompt version, tokens, dollars, latency, cache hit or not. */
@Component
public class UsageLog {

    private static final Logger log = LoggerFactory.getLogger(UsageLog.class);

    private final JdbcTemplate jdbc;
    private final CostCalculator costs;

    public UsageLog(JdbcTemplate jdbc, CostCalculator costs) {
        this.jdbc = jdbc;
        this.costs = costs;
    }

    public record Call(UUID userId, String purpose, String provider, String model, String promptName, Integer promptVersion,
                       int inputTokens, int outputTokens, long latencyMs, boolean cacheHit, String status, String error) {
    }

    /** Never throws: losing a ledger row must not turn a good answer into an error. */
    public void record(Call call) {
        try {
            BigDecimal cost = call.cacheHit() ? BigDecimal.ZERO : costs.costUsd(call.model(), call.inputTokens(), call.outputTokens());
            jdbc.update("""
                    INSERT INTO llm_calls (user_id, purpose, provider, model, prompt_name, prompt_version, input_tokens,
                                           output_tokens, cost_usd, latency_ms, cache_hit, status, error)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""",
                    call.userId(), call.purpose(), call.provider(), call.model(), call.promptName(), call.promptVersion(),
                    call.cacheHit() ? 0 : call.inputTokens(), call.cacheHit() ? 0 : call.outputTokens(), cost,
                    (int) Math.min(call.latencyMs(), Integer.MAX_VALUE), call.cacheHit(), call.status(), truncate(call.error()));
        } catch (RuntimeException e) {
            log.warn("Could not write the llm_calls row ({}): {}", call.status(), e.getMessage());
        }
    }

    /** Totals of one user, for GET /api/ai/usage/me. */
    public Totals totalsFor(UUID userId) {
        return jdbc.queryForObject("""
                SELECT COUNT(*) AS calls, COALESCE(SUM(input_tokens), 0) AS input_tokens,
                       COALESCE(SUM(output_tokens), 0) AS output_tokens, COALESCE(SUM(cost_usd), 0) AS cost_usd,
                       COUNT(*) FILTER (WHERE cache_hit) AS cache_hits
                FROM llm_calls WHERE user_id = ? AND purpose = 'chat'""",
                (rs, i) -> new Totals(rs.getLong("calls"), rs.getLong("input_tokens"), rs.getLong("output_tokens"),
                        rs.getBigDecimal("cost_usd"), rs.getLong("cache_hits")),
                userId);
    }

    public record Totals(long calls, long inputTokens, long outputTokens, BigDecimal costUsd, long cacheHits) {
    }

    private static String truncate(String text) {
        return text == null ? null : text.substring(0, Math.min(text.length(), 300));
    }
}
