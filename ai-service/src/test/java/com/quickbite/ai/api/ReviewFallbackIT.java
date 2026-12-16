package com.quickbite.ai.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.quickbite.ai.llm.LlmException;
import com.quickbite.ai.llm.LlmProvider;
import com.quickbite.ai.llm.LlmRequest;
import com.quickbite.ai.llm.LlmResponse;
import com.quickbite.ai.review.ReviewAnalysisService;
import com.quickbite.ai.support.AbstractAiIT;
import com.quickbite.common.events.EventEnvelope;
import com.quickbite.common.events.EventJson;
import com.quickbite.common.events.EventTypes;
import com.quickbite.common.events.ReviewSubmitted;
import java.util.ArrayDeque;
import java.util.Deque;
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
 * A model that answers with garbage, or not at all: malformed output is NEVER stored. It is asked again; when it stays
 * invalid the rule-based analysis is stored instead, marked source=RULES.
 *
 * <p>The review listener is switched off in this context and the analysis service is called directly: all Spring contexts of
 * the test JVM share one Kafka, and another context's listener (with the normal mock model) must not take the event.
 */
@Import(ReviewFallbackIT.ScriptedModelConfig.class)
@org.springframework.test.context.TestPropertySource(properties = {"ai.review.listener.enabled=false", "ai.ticket.listener.enabled=false"})
class ReviewFallbackIT extends AbstractAiIT {

    static final String VALID = "{\"sentiment\":\"POSITIVE\",\"aspects\":[{\"name\":\"food\",\"sentiment\":\"POSITIVE\"}],\"summary\":\"Scripted model.\"}";

    /** Plays back a script: each entry is the next answer, or an exception to throw when it starts with "!". */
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
    @Autowired ReviewAnalysisService analysis;

    private final UUID restaurantId = UUID.randomUUID();

    @BeforeEach
    void reset() {
        model.script.clear();
        model.calls.set(0);
    }

    private UUID submit(String text, int rating) {
        UUID reviewId = UUID.randomUUID();
        var event = EventEnvelope.of(EventTypes.REVIEW_SUBMITTED, reviewId.toString(), "ai-service", null, null,
                new ReviewSubmitted(reviewId, UUID.randomUUID(), restaurantId, userId, rating, text));
        analysis.onReviewSubmitted(EventJson.toJson(event));
        assertThat(count("SELECT COUNT(*) FROM review_analysis WHERE review_id = ?", reviewId)).isEqualTo(1L);
        return reviewId;
    }

    @Test
    void invalidJsonIsAskedAgainAndTheValidAnswerIsStored() {
        model.script.addAll(java.util.List.of("this is not json", "{\"sentiment\":\"MAYBE\",\"aspects\":[],\"summary\":\"x\"}", VALID));

        UUID reviewId = submit("Delicious food", 5);

        assertThat(model.calls.get()).isEqualTo(3);
        assertThat(jdbc.queryForObject("SELECT source FROM review_analysis WHERE review_id = ?", String.class, reviewId)).isEqualTo("LLM");
        assertThat(jdbc.queryForObject("SELECT summary FROM review_analysis WHERE review_id = ?", String.class, reviewId)).isEqualTo("Scripted model.");
        assertThat(count("SELECT COUNT(*) FROM llm_calls WHERE purpose = 'review' AND status = 'INVALID' AND user_id = ?", userId)).isEqualTo(2L);
    }

    @Test
    void persistentlyInvalidOutputFallsBackToRulesAndIsNeverStored() {
        model.script.addAll(java.util.List.of("garbage", "{\"sentiment\":\"POSITIVE\"}", "{\"aspects\":[]}"));

        UUID reviewId = submit("Delicious food and fast delivery", 5);

        var row = jdbc.queryForMap("SELECT sentiment, source, prompt_version, model, summary FROM review_analysis WHERE review_id = ?", reviewId);
        assertThat(row.get("source")).isEqualTo("RULES");
        assertThat(row.get("prompt_version")).isNull();
        assertThat(row.get("model")).isEqualTo("rules");
        assertThat(row.get("sentiment")).isEqualTo("POSITIVE");
        assertThat(row.get("summary")).isNotEqualTo("garbage");
        assertThat(count("SELECT COUNT(*) FROM review_analysis WHERE summary = 'garbage' OR sentiment NOT IN ('POSITIVE','NEUTRAL','NEGATIVE')")).isZero();
    }

    @Test
    void aProviderOutageStillProducesAnAnalysis() {
        model.script.addAll(java.util.List.of("!timeout", "!timeout", "!timeout"));

        UUID reviewId = submit("Terrible, cold and late", 1);

        assertThat(jdbc.queryForObject("SELECT source FROM review_analysis WHERE review_id = ?", String.class, reviewId)).isEqualTo("RULES");
        assertThat(jdbc.queryForObject("SELECT sentiment FROM review_analysis WHERE review_id = ?", String.class, reviewId)).isEqualTo("NEGATIVE");
        assertThat(count("SELECT COUNT(*) FROM llm_calls WHERE purpose = 'review' AND status = 'ERROR' AND user_id = ?", userId)).isEqualTo(3L);
    }

    @Test
    void anAnswerThatContradictsTheStarsIsRejectedAsInvalid() {
        String contradicting = "{\"sentiment\":\"POSITIVE\",\"aspects\":[],\"summary\":\"Great!\"}";
        model.script.addAll(java.util.List.of(contradicting, contradicting, contradicting));

        UUID reviewId = submit("Awful, never again", 1);

        assertThat(jdbc.queryForObject("SELECT source FROM review_analysis WHERE review_id = ?", String.class, reviewId)).isEqualTo("RULES");
        assertThat(jdbc.queryForObject("SELECT sentiment FROM review_analysis WHERE review_id = ?", String.class, reviewId)).isEqualTo("NEGATIVE");
    }
}
