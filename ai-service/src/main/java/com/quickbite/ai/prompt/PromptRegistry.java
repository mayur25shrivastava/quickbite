package com.quickbite.ai.prompt;

import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** Reads prompt versions from the {@code prompt_templates} table. A new version is an INSERT; no deployment needed. */
@Component
public class PromptRegistry {

    private final JdbcTemplate jdbc;

    public PromptRegistry(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** The version marked active for this name. */
    public PromptTemplate active(String name) {
        return find("SELECT name, version, system_text, user_text FROM prompt_templates WHERE name = ? AND active", name)
                .orElseThrow(() -> new IllegalStateException("No active prompt named '" + name + "'"));
    }

    public Optional<PromptTemplate> version(String name, int version) {
        return find("SELECT name, version, system_text, user_text FROM prompt_templates WHERE name = ? AND version = ?",
                name, version);
    }

    private Optional<PromptTemplate> find(String sql, Object... args) {
        List<PromptTemplate> rows = jdbc.query(sql,
                (rs, i) -> new PromptTemplate(rs.getString("name"), rs.getInt("version"),
                        rs.getString("system_text"), rs.getString("user_text")),
                args);
        return rows.stream().findFirst();
    }
}
