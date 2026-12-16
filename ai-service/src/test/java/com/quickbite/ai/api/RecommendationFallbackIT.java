package com.quickbite.ai.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.equalTo;

import com.quickbite.ai.llm.LlmException;
import com.quickbite.ai.llm.LlmProvider;
import com.quickbite.ai.llm.LlmRequest;
import com.quickbite.ai.llm.LlmResponse;
import com.quickbite.ai.recommend.RecommendationStore;
import com.quickbite.ai.support.AbstractAiIT;
import com.quickbite.common.events.MenuChanged;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;

/**
 * A model that invents dishes, rambles or is down must never put anything but real, available dishes in front of the customer:
 * the answer is rejected and the deterministic order is returned instead. Data is written through the store (no Kafka), and the
 * other listeners that call a model are switched off in this context.
 */
@Import(RecommendationFallbackIT.ScriptedModelConfig.class)
@org.springframework.test.context.TestPropertySource(properties = {"ai.review.listener.enabled=false", "ai.ticket.listener.enabled=false"})
class RecommendationFallbackIT extends AbstractAiIT {

    static class ScriptedModel implements LlmProvider {
        final Deque<String> script = new ArrayDeque<>();
        final AtomicInteger calls = new AtomicInteger();

        @Override
        public String name() {
            return "scripted";
        }

        @Override
        public synchronized LlmResponse complete(LlmRequest request) {
            calls.incrementAndGet();
            String next = script.isEmpty() ? "" : script.poll();
            if (next.startsWith("!")) {
                throw new LlmException(next.substring(1), true);
            }
            return new LlmResponse(next, 50, 20, "scripted-model");
        }
    }

    @TestConfiguration
    static class ScriptedModelConfig {
        @Bean
        @Primary
        ScriptedModel scriptedModel() {
            return new ScriptedModel();
        }
    }

    @Autowired ScriptedModel model;
    @Autowired RecommendationStore store;

    private final String cuisine = "cuisine-" + UUID.randomUUID();

    @BeforeEach
    void setUp() {
        model.script.clear();
        model.calls.set(0);
        UUID usual = addDish("Usual Pizza", "main");
        addDish("Same Pasta", "main");
        addDish("Sweet Tiramisu", "dessert");
        store.recordOrder(userId, usual, Instant.now());
    }

    private UUID addDish(String name, String category) {
        UUID id = UUID.randomUUID();
        store.upsertMenu(new MenuChanged(UUID.randomUUID(), "Test Kitchen", cuisine, id, name, "desc", new BigDecimal("8.00"), category, true),
                Instant.now());
        return id;
    }

    @Test
    void aValidRankingIsUsedWithTheModelsReasons() {
        model.script.add("{\"ranking\":[{\"id\":2,\"reason\":\"Model reason\"},{\"id\":1,\"reason\":\"Second\"}]}");

        as(userToken).get("/api/ai/recommendations?limit=2").then().statusCode(200)
                .body("source", equalTo("LLM")).body("items[0].name", equalTo("Sweet Tiramisu")).body("items[0].reason", equalTo("Model reason"))
                .body("items[1].name", equalTo("Same Pasta"));
    }

    @Test
    void aDishThatIsNotInTheListIsRejectedAndTheDeterministicOrderIsReturned() {
        String invented = "{\"ranking\":[{\"id\":42,\"reason\":\"Secret off-menu special\"}]}";
        model.script.addAll(List.of(invented, invented, invented));

        var response = as(userToken).get("/api/ai/recommendations?limit=2");

        response.then().statusCode(200).body("source", equalTo("RULES")).body("items[0].name", equalTo("Same Pasta"))
                .body("items[1].name", equalTo("Sweet Tiramisu")).body("items[0].reason", equalTo("Similar to your " + cuisine + " orders"));
        assertThat(model.calls.get()).isEqualTo(3);
        assertThat(count("SELECT COUNT(*) FROM llm_calls WHERE purpose = 'recommend' AND status = 'INVALID' AND user_id = ?", userId)).isEqualTo(3L);
    }

    @Test
    void garbageIsRejected() {
        model.script.addAll(List.of("here are my favourites!", "{\"ranking\":\"Same Pasta\"}", "{}"));

        as(userToken).get("/api/ai/recommendations?limit=2").then().statusCode(200).body("source", equalTo("RULES"));
    }

    @Test
    void aProviderOutageStillGivesRecommendations() {
        model.script.addAll(List.of("!timeout", "!timeout", "!timeout"));

        as(userToken).get("/api/ai/recommendations?limit=2").then().statusCode(200)
                .body("source", equalTo("RULES")).body("items.size()", equalTo(2));
        assertThat(count("SELECT COUNT(*) FROM llm_calls WHERE purpose = 'recommend' AND status = 'ERROR' AND user_id = ?", userId)).isEqualTo(3L);
    }
}
