package com.quickbite.ai.recommend;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.quickbite.ai.config.AiProperties;
import com.quickbite.ai.limits.ChatRateLimiter;
import com.quickbite.ai.llm.LlmException;
import com.quickbite.ai.recommend.dto.RecommendationResponse;
import com.quickbite.ai.structured.StructuredLlm;
import com.quickbite.ai.structured.StructuredResult;
import com.quickbite.common.web.ApiException;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

class RecommendationServiceTest {

    private final RecommendationStore store = mock(RecommendationStore.class);
    private final StructuredLlm structured = mock(StructuredLlm.class);
    private final ChatRateLimiter limiter = mock(ChatRateLimiter.class);
    private RecommendationService service;

    private final UUID userId = UUID.randomUUID();
    private final CatalogItem ordered = item("Margherita", "Italian");
    private final CatalogItem a = item("A Dish", "Italian");
    private final CatalogItem b = item("B Dish", "Thai");
    private final CatalogItem c = item("C Dish", "Indian");

    private static CatalogItem item(String name, String cuisine) {
        return new CatalogItem(UUID.randomUUID(), UUID.randomUUID(), "Restaurant", cuisine, name, "main", new BigDecimal("8.00"), 0);
    }

    @BeforeEach
    void setUp() {
        when(limiter.tryAcquire(eq("recommend"), any())).thenReturn(true);
        when(store.history(eq(userId), anyInt())).thenReturn(List.of(new HistoryItem(ordered.itemId(), "Margherita", "Italian", "main", 2)));
        when(store.availableItems(anyInt())).thenReturn(List.of(ordered, a, b, c));
        service = new RecommendationService(store, structured, limiter, new AiProperties());
    }

    @SuppressWarnings("unchecked")
    private void modelAnswers(String raw) {
        when(structured.call(anyString(), any(), anyString(), anyMap(), any())).thenAnswer(invocation -> {
            Function<String, List<RerankParser.Pick>> parser = invocation.getArgument(4);
            return new StructuredResult<>(parser.apply(raw), 1, "mock-llm");
        });
    }

    private static List<String> names(RecommendationResponse r) {
        return r.items().stream().map(i -> i.name()).toList();
    }

    @Test
    void theModelsOrderAndReasonsAreUsed() {
        modelAnswers("{\"ranking\":[{\"id\":2,\"reason\":\"Try something new.\"},{\"id\":1,\"reason\":\"Like your usual.\"}]}");

        RecommendationResponse r = service.recommend(userId, 2);

        assertThat(r.source()).isEqualTo("LLM");
        assertThat(names(r)).containsExactly("B Dish", "A Dish");   // the pool was [A, B, C]; the model said 2 then 1
        assertThat(r.items().get(0).reason()).isEqualTo("Try something new.");
        assertThat(r.items().get(1).reason()).isEqualTo("Like your usual.");
    }

    @Test
    void anInvalidAnswerFallsBackToTheDeterministicOrderWithItsOwnReasons() {
        modelAnswers("{\"ranking\":[{\"id\":99,\"reason\":\"A dish that does not exist\"}]}");

        RecommendationResponse r = service.recommend(userId, 2);

        assertThat(r.source()).isEqualTo("RULES");
        assertThat(names(r)).containsExactly("A Dish", "B Dish");
        assertThat(r.items().get(0).reason()).isEqualTo("Similar to your Italian orders");
    }

    @Test
    void aProviderOutageFallsBackToo() {
        when(structured.call(anyString(), any(), anyString(), anyMap(), any())).thenThrow(new LlmException("503", true));

        RecommendationResponse r = service.recommend(userId, 3);

        assertThat(r.source()).isEqualTo("RULES");
        assertThat(names(r)).containsExactly("A Dish", "B Dish", "C Dish");
    }

    @Test
    void aNewCustomerGetsPopularDishesWithoutAModelCall() {
        when(store.history(eq(userId), anyInt())).thenReturn(List.of());

        RecommendationResponse r = service.recommend(userId, 2);

        assertThat(r.source()).isEqualTo("POPULAR");
        assertThat(r.items()).hasSize(2);
        verify(structured, never()).call(anyString(), any(), anyString(), anyMap(), any());
    }

    @Test
    void anEmptyCatalogGivesAnEmptyList() {
        when(store.availableItems(anyInt())).thenReturn(List.of());

        assertThat(service.recommend(userId, null).items()).isEmpty();
    }

    @Test
    void aSingleCandidateIsReturnedWithoutAskingTheModel() {
        when(store.availableItems(anyInt())).thenReturn(List.of(ordered, a));

        RecommendationResponse r = service.recommend(userId, 5);

        assertThat(r.source()).isEqualTo("RULES");
        assertThat(names(r)).containsExactly("A Dish");
        verify(structured, never()).call(anyString(), any(), anyString(), anyMap(), any());
    }

    @Test
    void theLimitIsValidatedAndRateLimited() {
        assertThatThrownBy(() -> service.recommend(userId, 0)).satisfies(e -> assertThat(((ApiException) e).getStatus()).isEqualTo(HttpStatus.BAD_REQUEST));
        assertThatThrownBy(() -> service.recommend(userId, 11)).satisfies(e -> assertThat(((ApiException) e).getStatus()).isEqualTo(HttpStatus.BAD_REQUEST));
        when(limiter.tryAcquire(eq("recommend"), any())).thenReturn(false);
        assertThatThrownBy(() -> service.recommend(userId, 3)).satisfies(e -> assertThat(((ApiException) e).getStatus()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS));
        verify(store, never()).history(any(), anyInt());
    }
}
