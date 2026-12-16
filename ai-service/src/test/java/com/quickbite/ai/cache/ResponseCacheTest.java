package com.quickbite.ai.cache;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

class ResponseCacheTest {

    private static final List<String> FACTS = List.of("hash-a", "hash-b");

    @Test
    void sameQuestionWrittenDifferentlyGivesTheSameKey() {
        String a = ResponseCache.key("rag-answer", 1, "Is it vegan?", FACTS);
        String b = ResponseCache.key("rag-answer", 1, "  is   IT vegan ", FACTS);

        assertThat(a).isEqualTo(b);
    }

    @Test
    void promptVersionIsPartOfTheKey() {
        assertThat(ResponseCache.key("rag-answer", 1, "q", FACTS)).isNotEqualTo(ResponseCache.key("rag-answer", 2, "q", FACTS));
    }

    @Test
    void promptNameIsPartOfTheKey() {
        assertThat(ResponseCache.key("rag-answer", 1, "q", FACTS)).isNotEqualTo(ResponseCache.key("triage", 1, "q", FACTS));
    }

    @Test
    void changedFactsGiveAnotherKeySoStaleAnswersAreNotServed() {
        assertThat(ResponseCache.key("rag-answer", 1, "q", List.of("hash-a", "hash-b")))
                .isNotEqualTo(ResponseCache.key("rag-answer", 1, "q", List.of("hash-a", "hash-CHANGED")));
    }

    @Test
    void differentQuestionsGiveDifferentKeys() {
        assertThat(ResponseCache.key("rag-answer", 1, "is it vegan", FACTS)).isNotEqualTo(ResponseCache.key("rag-answer", 1, "is it spicy", FACTS));
    }

    @Test
    void keyHasThePrefixAndNoRawQuestion() {
        String key = ResponseCache.key("rag-answer", 3, "my secret question", FACTS);

        assertThat(key).startsWith("ai:answer:rag-answer:v3:").doesNotContain("secret");
    }

    @Test
    @SuppressWarnings("unchecked")
    void storesAndReadsAnswers() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        ValueOperations<String, String> ops = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(ops);
        ResponseCache cache = new ResponseCache(redis, new ObjectMapper());

        cache.put("k", new CachedAnswer("yes [1]", List.of(1)), Duration.ofHours(1));
        verify(ops).set(eq("k"), anyString(), eq(Duration.ofHours(1)));

        when(ops.get("k")).thenReturn("{\"answer\":\"yes [1]\",\"citedFacts\":[1]}");
        assertThat(cache.get("k")).contains(new CachedAnswer("yes [1]", List.of(1)));
    }

    @Test
    @SuppressWarnings("unchecked")
    void redisFailuresAreMissesNotErrors() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        ValueOperations<String, String> ops = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(ops);
        when(ops.get(any())).thenThrow(new IllegalStateException("redis down"));
        ResponseCache cache = new ResponseCache(redis, new ObjectMapper());

        assertThat(cache.get("k")).isEmpty();
        cache.put("k", new CachedAnswer("a", List.of()), Duration.ofMinutes(1)); // must not throw either
    }
}
