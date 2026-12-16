package com.quickbite.ai.llm;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

class MockEmbeddingProviderTest {

    private final MockEmbeddingProvider provider = new MockEmbeddingProvider(256);

    private float[] vector(String text) {
        return provider.embed(List.of(text)).vectors().get(0);
    }

    @Test
    void sameTextGivesTheSameUnitVector() {
        float[] a = vector("Margherita pizza, vegetarian");
        float[] b = vector("Margherita pizza, vegetarian");

        assertThat(a).hasSize(256).containsExactly(b);
        assertThat(Vectors.cosine(a, a)).isCloseTo(1.0, org.assertj.core.data.Offset.offset(1e-6));
    }

    @Test
    void sharedWordsMeanHigherSimilarityThanUnrelatedText() {
        float[] question = vector("is the margherita vegetarian?");
        float[] menuItem = vector("Margherita — Classic pizza with fresh basil, vegetarian. Restaurant: Napoli Corner. Price: 249.00.");
        float[] other = vector("Chicken tikka — Spicy grilled chicken with mint chutney. Restaurant: Delhi Darbar. Price: 320.00.");

        assertThat(Vectors.cosine(question, menuItem)).isGreaterThan(0.2);
        assertThat(Vectors.cosine(question, menuItem)).isGreaterThan(Vectors.cosine(question, other) + 0.15);
    }

    @Test
    void pluralAndCaseDoNotMatter() {
        assertThat(Vectors.cosine(vector("Pizzas"), vector("pizza"))).isGreaterThan(0.99);
    }

    @Test
    void textWithoutWordsGivesAZeroVectorNotAnError() {
        assertThat(vector("?!?")).containsOnly(0f);
    }

    @Test
    void reportsTokensAndOneVectorPerText() {
        EmbeddingResult result = provider.embed(List.of("one two", "three"));

        assertThat(result.vectors()).hasSize(2);
        assertThat(result.inputTokens()).isGreaterThan(0);
        assertThat(provider.model()).isEqualTo("mock-embedding");
    }
}
