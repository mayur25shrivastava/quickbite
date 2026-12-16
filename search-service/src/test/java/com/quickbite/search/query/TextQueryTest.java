package com.quickbite.search.query;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class TextQueryTest {

    @Test
    void wordsAreJoinedWithOrAndTheLastOneIsAPrefix() {
        assertThat(TextQuery.build("spicy chicken biry")).isEqualTo("spicy | chicken | biry:*");
    }

    @Test
    void veryShortLastWordIsNotAPrefix() {
        assertThat(TextQuery.build("pizza at")).isEqualTo("pizza | at");
    }

    @Test
    void operatorsAndQuotesCannotSurvive() {
        String built = TextQuery.build("pizza' & !(drop) | <-> \\ :* ; --");

        assertThat(built).doesNotContain("'", "&", "!", "(", ")", "<", ">", "\\", ";", "-");
        assertThat(built).isEqualTo("pizza | drop:*");
    }

    @Test
    void noWordsGivesAnEmptyQuery() {
        assertThat(TextQuery.build("  !!! ")).isEmpty();
        assertThat(TextQuery.build(null)).isEmpty();
    }
}
