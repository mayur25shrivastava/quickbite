package com.quickbite.ai.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.hasItems;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.empty;

import com.quickbite.ai.support.AbstractAiIT;
import com.quickbite.ai.support.TestTokens;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * The evaluation harness with the mock model. The point is that the harness tells prompt versions apart: the same four rerank
 * cases score 1.0 with the shipped prompt and 0.25 with a deliberately bad version that asks for alphabetical order.
 */
class EvalIT extends AbstractAiIT {

    private final String admin = TestTokens.forUser(UUID.randomUUID(), "ADMIN");

    private io.restassured.specification.RequestSpecification given() {
        return io.restassured.RestAssured.given().port(port);
    }

    private io.restassured.response.Response run(String suite, Integer version) {
        Map<String, Object> body = version == null ? Map.of("suite", suite) : Map.of("suite", suite, "promptVersion", version);
        return as(admin).body(body).post("/api/ai/admin/evals/run");
    }

    private void insertBadRerankVersion() {
        jdbc.update("""
                INSERT INTO prompt_templates (name, version, system_text, user_text, active)
                SELECT name, 2, system_text || ' Rank the dishes in alphabetical order of their names.', user_text, FALSE
                  FROM prompt_templates WHERE name = 'recommend-rerank' AND version = 1
                ON CONFLICT DO NOTHING""");
    }

    @Test
    void aWorsePromptVersionScoresLower() {
        insertBadRerankVersion();

        run("rerank", null).then().statusCode(200).body("promptName", equalTo("recommend-rerank")).body("promptVersion", equalTo(1))
                .body("provider", equalTo("mock")).body("total", equalTo(4)).body("passed", equalTo(4)).body("score", equalTo(1.0f))
                .body("failures", empty());
        run("rerank", 2).then().statusCode(200).body("promptVersion", equalTo(2)).body("passed", equalTo(1)).body("score", equalTo(0.25f))
                .body("failures", hasSize(3)).body("failures[0].detail", containsString("first, got"));

        as(admin).get("/api/ai/admin/evals?suite=rerank").then().statusCode(200).body("promptVersion", hasItems(1, 2)).body("suite", hasItems("rerank"));
        assertThat(count("SELECT COUNT(*) FROM eval_runs WHERE suite = 'rerank' AND prompt_version = 2 AND score = 0.25")).isPositive();
        assertThat(count("SELECT COUNT(*) FROM llm_calls WHERE purpose = 'eval' AND prompt_name = 'recommend-rerank' AND prompt_version = 2"))
                .isGreaterThanOrEqualTo(4L);
    }

    @Test
    void triageIsMeasuredThroughThePolicy() {
        run("triage", null).then().statusCode(200).body("promptName", equalTo("ticket-triage")).body("total", equalTo(8))
                .body("passed", equalTo(7)).body("score", equalTo(0.875f))
                .body("failures", hasSize(1)).body("failures[0].name", equalTo("08 general question"));
    }

    @Test
    void ragCasesPassWithTheMockModel() {
        run("rag", null).then().statusCode(200).body("promptName", equalTo("rag-answer")).body("total", equalTo(4))
                .body("score", equalTo(1.0f));
    }

    @Test
    void badRequestsAreRejected() {
        run("nope", null).then().statusCode(400);
        run("rerank", 99).then().statusCode(404);
        as(admin).body(Map.of("promptVersion", 1)).post("/api/ai/admin/evals/run").then().statusCode(400);
        as(admin).body(Map.of("suite", "rag", "promptVersion", 0)).post("/api/ai/admin/evals/run").then().statusCode(400);
    }

    @Test
    void onlyAdminsCanRunOrReadEvaluations() {
        String customer = TestTokens.forUser(UUID.randomUUID(), "CUSTOMER");

        as(customer).body(Map.of("suite", "rag")).post("/api/ai/admin/evals/run").then().statusCode(403);
        as(customer).get("/api/ai/admin/evals").then().statusCode(403);
        given().get("/api/ai/admin/evals").then().statusCode(401);
    }

    @Test
    void theSeededCasesAreInTheDatabase() {
        assertThat(count("SELECT COUNT(*) FROM eval_cases WHERE suite = 'rag'")).isEqualTo(4L);
        assertThat(count("SELECT COUNT(*) FROM eval_cases WHERE suite = 'triage'")).isEqualTo(8L);
        assertThat(count("SELECT COUNT(*) FROM eval_cases WHERE suite = 'rerank'")).isEqualTo(4L);
    }
}
