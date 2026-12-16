package com.quickbite.ai.eval;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.core.type.TypeReference;
import com.quickbite.ai.eval.dto.EvalRunResponse;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

/** SQL of the evaluation harness: the test cases and the history of runs. */
@Repository
public class EvalStore {

    private final JdbcTemplate jdbc;
    private final ObjectMapper json;

    public EvalStore(JdbcTemplate jdbc, ObjectMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    public List<EvalCase> cases(String suite) {
        return jdbc.query("SELECT name, input::text AS input, expected::text AS expected FROM eval_cases WHERE suite = ? ORDER BY name",
                (rs, i) -> {
                    try {
                        return new EvalCase(rs.getString("name"), json.readTree(rs.getString("input")), json.readTree(rs.getString("expected")));
                    } catch (JsonProcessingException e) {
                        throw new IllegalStateException("eval case " + rs.getString("name") + " has invalid JSON", e);
                    }
                }, suite);
    }

    public EvalRunResponse insertRun(String suite, String promptName, int promptVersion, String provider, int total, int passed,
                                     BigDecimal score, List<EvalRunResponse.Failure> failures) {
        UUID id = UUID.randomUUID();
        try {
            jdbc.update("""
                    INSERT INTO eval_runs (id, suite, prompt_name, prompt_version, provider, total, passed, score, failures)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb)""",
                    id, suite, promptName, promptVersion, provider, total, passed, score, json.writeValueAsString(failures));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
        return jdbc.queryForObject("SELECT * FROM eval_runs WHERE id = ?", mapper(), id);
    }

    public List<EvalRunResponse> runs(String suite, int limit) {
        if (suite == null) {
            return jdbc.query("SELECT * FROM eval_runs ORDER BY created_at DESC LIMIT ?", mapper(), limit);
        }
        return jdbc.query("SELECT * FROM eval_runs WHERE suite = ? ORDER BY created_at DESC LIMIT ?", mapper(), suite, limit);
    }

    private RowMapper<EvalRunResponse> mapper() {
        return (rs, i) -> {
            try {
                List<EvalRunResponse.Failure> failures = json.readValue(rs.getString("failures"), new TypeReference<>() { });
                return new EvalRunResponse(rs.getObject("id", UUID.class), rs.getString("suite"), rs.getString("prompt_name"),
                        rs.getInt("prompt_version"), rs.getString("provider"), rs.getInt("total"), rs.getInt("passed"),
                        rs.getBigDecimal("score"), failures, rs.getTimestamp("created_at").toInstant());
            } catch (JsonProcessingException e) {
                throw new IllegalStateException("eval run " + rs.getObject("id") + " has invalid failures JSON", e);
            }
        };
    }
}
