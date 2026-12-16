package com.quickbite.ai.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.startsWith;

import com.quickbite.ai.llm.LlmException;
import com.quickbite.ai.llm.LlmProvider;
import com.quickbite.ai.llm.LlmRequest;
import com.quickbite.ai.llm.LlmResponse;
import com.quickbite.ai.rag.ChatService;
import com.quickbite.ai.support.AbstractAiIT;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;

/** A model provider that always fails: the customer still gets an answer (the best fact), flagged as degraded, never a 500. */
@Import(ProviderFallbackIT.FailingProviderConfig.class)
@org.springframework.test.context.TestPropertySource(properties = {"ai.review.listener.enabled=false", "ai.ticket.listener.enabled=false"})   // never analyse other tests' reviews with a broken model
class ProviderFallbackIT extends AbstractAiIT {

    static class AlwaysFailingProvider implements LlmProvider {
        final AtomicInteger calls = new AtomicInteger();

        @Override
        public String name() {
            return "failing";
        }

        @Override
        public LlmResponse complete(LlmRequest request) {
            calls.incrementAndGet();
            throw new LlmException("provider is down", true);
        }
    }

    @TestConfiguration
    static class FailingProviderConfig {
        @Bean
        @Primary
        AlwaysFailingProvider failingProvider() {
            return new AlwaysFailingProvider();
        }
    }

    @Autowired AlwaysFailingProvider provider;

    @Test
    void providerFailureGivesADegradedAnswerFromTheKnowledgeBase() {
        UUID itemId = UUID.randomUUID();
        publishMenuItem(itemId, "Fallback Kitchen", "Snorfleburger", "Snorfleburger with pickles, contains gluten", true);
        int callsBefore = provider.calls.get();

        ask(userToken, "Does the snorfleburger contain gluten?").then()
                .statusCode(200)
                .body("degraded", equalTo(true))
                .body("answer", startsWith(ChatService.DEGRADED_PREFIX))
                .body("answer", containsString("gluten"))
                .body("citations", hasSize(1))
                .body("citations[0].sourceId", equalTo(itemId.toString()));

        assertThat(provider.calls.get() - callsBefore).isEqualTo(2);   // 1 try + 1 retry
        assertThat(count("SELECT COUNT(*) FROM llm_calls WHERE user_id = ? AND status = 'FALLBACK'", userId)).isEqualTo(1L);
    }

    @Test
    void aDegradedAnswerIsNeverCached() {
        publishMenuItem(UUID.randomUUID(), "Fallback Kitchen", "Wibblewrap", "Wibblewrap with hummus", true);

        ask(userToken, "What is in the wibblewrap?").then().statusCode(200).body("degraded", equalTo(true));
        ask(userToken, "What is in the wibblewrap?").then().statusCode(200).body("degraded", equalTo(true)).body("cached", equalTo(false));

        assertThat(count("SELECT COUNT(*) FROM llm_calls WHERE user_id = ? AND cache_hit", userId)).isZero();
    }
}
