package com.quickbite.ai.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.hasSize;

import com.quickbite.ai.support.AbstractAiIT;
import io.restassured.response.Response;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * The RAG pipeline end to end with real PostgreSQL (pgvector), Kafka and Redis and the mock model: a MenuChanged event goes
 * in through Kafka, is chunked, embedded and stored; a question retrieves it by vector similarity and the answer cites it.
 * Every test uses its own unique words, because the containers (and so the knowledge base) are shared between tests.
 */
class RagChatIT extends AbstractAiIT {

    @Test
    void menuEventBecomesAnswerWithACitation() {
        UUID itemId = UUID.randomUUID();
        publishMenuItem(itemId, "Napoli Corner", "Zorbaquattro pizza",
                "Classic zorbaquattro pizza with fresh basil, vegetarian", true);

        ask(userToken, "Is the zorbaquattro vegetarian?").then()
                .statusCode(200)
                .body("answer", containsString("vegetarian"))
                .body("citations", hasSize(1))
                .body("citations[0].sourceType", equalTo("menu"))
                .body("citations[0].sourceId", equalTo(itemId.toString()))
                .body("citations[0].title", equalTo("Zorbaquattro pizza at Napoli Corner"))
                .body("degraded", equalTo(false));
    }

    @Test
    void aMenuUpdateChangesWhatTheChatbotKnows() {
        UUID itemId = UUID.randomUUID();
        publishMenuItem(itemId, "Green Fork", "Quibblesoup", "Quibblesoup with carrots and a hint of ginger", true);
        ask(userToken, "What is in the quibblesoup?").then().statusCode(200).body("answer", containsString("ginger"));
        long chunksBefore = count("SELECT COUNT(*) FROM kb_chunks WHERE source_id = ?", itemId.toString());

        publishMenuItem(itemId, "Green Fork", "Quibblesoup", "Quibblesoup with pumpkin and a hint of cardamom", true);

        ask(userToken, "What is in the quibblesoup?").then().statusCode(200)
                .body("answer", containsString("cardamom"))
                .body("answer", org.hamcrest.Matchers.not(containsString("ginger")))
                .body("cached", equalTo(false));        // the facts changed, so the old cached answer is not used
        assertThat(count("SELECT COUNT(*) FROM kb_chunks WHERE source_id = ?", itemId.toString())).isEqualTo(chunksBefore);
    }

    @Test
    void anOlderEventNeverOverwritesANewerOne() {
        UUID itemId = UUID.randomUUID();
        publishMenuItem(itemId, "Time Cafe", "Wobblecake", "Wobblecake made with lemon", true);
        String stored = jdbc.queryForObject("SELECT content FROM kb_chunks WHERE source_id = ?", String.class, itemId.toString());
        assertThat(stored).contains("lemon");

        // an event that happened BEFORE the stored one (retry topics can deliver out of order)
        var old = new com.quickbite.common.events.EventEnvelope<>(UUID.randomUUID(), com.quickbite.common.events.EventTypes.MENU_CHANGED, 1,
                java.time.Instant.parse("2020-01-01T00:00:00Z"), "it", null, itemId.toString(), "catalog-service",
                new com.quickbite.common.events.MenuChanged(UUID.randomUUID(), "Time Cafe", "Cafe", itemId, "Wobblecake",
                        "Wobblecake made with stale almond", new java.math.BigDecimal("10.00"), "dessert", true));
        kafka.send(com.quickbite.common.events.Topics.MENU_CHANGED, itemId.toString(), com.quickbite.common.events.EventJson.toJson(old));
        org.awaitility.Awaitility.await().atMost(java.time.Duration.ofSeconds(60)).untilAsserted(() ->
                assertThat(count("SELECT COUNT(*) FROM processed_events WHERE event_id = ?", old.eventId())).isEqualTo(1L));

        assertThat(jdbc.queryForObject("SELECT content FROM kb_chunks WHERE source_id = ?", String.class, itemId.toString()))
                .contains("lemon").doesNotContain("almond");
    }

    @Test
    void policyDocumentsAreIndexedAtStartupAndCited() {
        ask(userToken, "How long do refunds take to arrive?").then()
                .statusCode(200)
                .body("answer", containsString("five to seven working days"))
                .body("citations[0].sourceType", equalTo("policy"))
                .body("citations[0].title", equalTo("Refunds and cancellations"));
    }

    @Test
    void aPolicyQuestionThatMentionsMyOrderIsNotAnOrderLookup() {
        int callsBefore = ORDERS.seenAuthorizations().size();

        ask(userToken, "Can I cancel my order for free?").then().statusCode(200)
                .body("answer", containsString("cancel"));

        assertThat(ORDERS.seenAuthorizations()).hasSize(callsBefore);   // the order service was not asked
    }

    @Test
    void aQuestionTheKnowledgeBaseCannotAnswerGetsNoModelCall() {
        long before = count("SELECT COUNT(*) FROM llm_calls WHERE user_id = ? AND purpose = 'chat'", userId);

        ask(userToken, "qqqzzzx wwwvvvy xxxuuuz").then().statusCode(200)
                .body("answer", containsString("don't have information"))
                .body("citations", hasSize(0));

        assertThat(count("SELECT COUNT(*) FROM llm_calls WHERE user_id = ? AND purpose = 'chat'", userId)).isEqualTo(before);
    }

    @Test
    void theSecondIdenticalQuestionComesFromTheCacheAtNoCost() {
        publishMenuItem(UUID.randomUUID(), "Cache Kitchen", "Plimbofritter", "Plimbofritter fried in sunflower oil", true);
        String question = "What oil is the plimbofritter fried in?";

        Response first = ask(userToken, question);
        Response second = ask(userToken, question.toUpperCase());   // normalised: same cache entry

        first.then().statusCode(200).body("cached", equalTo(false));
        second.then().statusCode(200).body("cached", equalTo(true)).body("answer", equalTo(first.jsonPath().getString("answer")));
        assertThat(count("SELECT COUNT(*) FROM llm_calls WHERE user_id = ? AND purpose = 'chat' AND cache_hit "
                + "AND input_tokens = 0 AND output_tokens = 0 AND cost_usd = 0", userId)).isEqualTo(1L);

        as(userToken).get("/api/ai/usage/me").then().statusCode(200)
                .body("calls", equalTo(2))
                .body("cacheHits", equalTo(1));
        assertThat(count("SELECT COUNT(*) FROM llm_calls WHERE user_id = ? AND purpose = 'chat' AND NOT cache_hit AND cost_usd > 0", userId))
                .isEqualTo(1L);   // the first call has a price (mock model, fake prices)
    }

    @Test
    void promptVersionInTheLedgerFollowsTheActiveVersion() {
        publishMenuItem(UUID.randomUUID(), "Version Bistro", "Frobnicator burger", "Frobnicator burger with smoked cheddar", true);

        ask(userToken, "What cheese is on the frobnicator burger?").then().statusCode(200).body("promptVersion", equalTo(1));
        assertThat(count("SELECT COUNT(*) FROM llm_calls WHERE user_id = ? AND prompt_name = 'rag-answer' AND prompt_version = 1", userId))
                .isGreaterThanOrEqualTo(1L);
    }

    @Test
    void promptsAreStoredWithVersions() {
        assertThat(count("SELECT COUNT(*) FROM prompt_templates WHERE name = 'rag-answer' AND active")).isEqualTo(1L);
        assertThat(jdbc.queryForObject("SELECT system_text FROM prompt_templates WHERE name = 'rag-answer' AND version = 1", String.class))
                .contains("ONLY the numbered facts").contains("DATA");
    }

    @Test
    void embeddingsAreStoredWithTheirModelAndTheRightSize() {
        publishMenuItem(UUID.randomUUID(), "Vector Villa", "Gloopernoodle", "Gloopernoodle with sesame", true);

        assertThat(jdbc.queryForObject("SELECT embedding_model FROM kb_chunks WHERE title LIKE 'Gloopernoodle%'", String.class))
                .isEqualTo("mock-embedding");
        assertThat(count("SELECT vector_dims(embedding) FROM kb_chunks WHERE title LIKE 'Gloopernoodle%'")).isEqualTo(256L);
    }

    @Test
    void chatNeedsASignedInUser() {
        io.restassured.RestAssured.given().port(port).contentType(io.restassured.http.ContentType.JSON)
                .body(Map.of("message", "hello")).post("/api/ai/chat").then().statusCode(401);
    }

    @Test
    void blankAndTooLongMessagesAreRejected() {
        ask(userToken, "   ").then().statusCode(400);
        ask(userToken, "x".repeat(501)).then().statusCode(400);
    }

    @Test
    void healthAndPrometheusAreOpen() {
        io.restassured.RestAssured.given().port(port).get("/actuator/health").then().statusCode(200);
        io.restassured.RestAssured.given().port(port).get("/actuator/prometheus").then().statusCode(200)
                .body(containsString("application=\"ai-service\""));
    }
}
