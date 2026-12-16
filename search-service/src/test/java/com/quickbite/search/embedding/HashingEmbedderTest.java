package com.quickbite.search.embedding;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class HashingEmbedderTest {

    private final HashingEmbedder embedder = new HashingEmbedder(256);

    @Test
    void vectorsHaveTheConfiguredSizeAndUnitLength() {
        float[] v = embedder.embed("Paneer tikka. Grilled cottage cheese");

        assertThat(v).hasSize(256);
        assertThat(Vectors.cosine(v, v)).isCloseTo(1.0, org.assertj.core.data.Offset.offset(1e-5));
        double length = 0;
        for (float x : v) {
            length += x * x;
        }
        assertThat(Math.sqrt(length)).isCloseTo(1.0, org.assertj.core.data.Offset.offset(1e-5));
    }

    @Test
    void sameTextGivesTheSameVector() {
        assertThat(embedder.embed("garlic naan")).containsExactly(embedder.embed("garlic naan"));
    }

    @Test
    void textWithNoWordsGivesTheZeroVector() {
        assertThat(embedder.embed("the of and")).containsOnly(0f);
        assertThat(embedder.embed("")).containsOnly(0f);
    }

    @Test
    void sharedWordsMakeTextsSimilar() {
        double related = Vectors.cosine(embedder.embed("chicken biryani"), embedder.embed("spicy chicken biryani with raita"));
        double unrelated = Vectors.cosine(embedder.embed("chicken biryani"), embedder.embed("chocolate brownie sundae"));

        assertThat(related).isGreaterThan(0.5);
        assertThat(unrelated).isLessThan(0.2);
    }

    @Test
    void wordsOfOneConceptAreCloseEvenWithoutSharedWords() {
        double sameIdea = Vectors.cosine(embedder.embed("meatless"), embedder.embed("Palak paneer, vegetarian"));
        double otherIdea = Vectors.cosine(embedder.embed("meatless"), embedder.embed("Fried chicken wings"));

        assertThat(sameIdea).isGreaterThan(0.2);
        assertThat(otherIdea).isLessThan(0.2);
    }

    @Test
    void modelNameIsStable() {
        assertThat(embedder.model()).isEqualTo("hashing-concepts-v1");
        assertThat(embedder.dimensions()).isEqualTo(256);
    }

    @Test
    void pgVectorTextFormatIsLocaleIndependent() {
        assertThat(Vectors.toPgVector(new float[] {0.5f, -1f})).isEqualTo("[0.5000000,-1.0000000]");
    }

    @Test
    void conceptGroupsAreListed() {
        assertThat(ConceptMap.allConcepts()).contains("concept:vegetarian", "concept:spicy");
    }
}
