package com.quickbite.ai.recommend;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

class MockRerankerTest {

    private static final String HISTORY = "- Margherita | Italian | main\n- Pepperoni | Italian | main";
    private static final String CANDIDATES = "[1] Aloo Gobi | Indian | main | 7.00\n[2] Green Curry | Thai | main | 9.00\n"
            + "[3] Penne | Italian | main | 8.50\n[4] Tiramisu | Italian | dessert | 5.00";

    private static List<Integer> ids(String json, int candidates, int limit) {
        return RerankParser.parse(json, candidates, limit).stream().map(RerankParser.Pick::id).toList();
    }

    @Test
    void aNormalPromptRanksByCuisineAndCategoryMatch() {
        String json = MockReranker.answer("rank by similarity", HISTORY, CANDIDATES, 3);

        assertThat(ids(json, 4, 3)).containsExactly(3, 4, 1);   // Penne (cuisine+category), Tiramisu (cuisine), then the first of the rest
        assertThat(RerankParser.parse(json, 4, 3).get(0).reason()).isEqualTo("Similar to your Italian orders");
    }

    @Test
    void aSystemPromptThatAsksForAlphabeticalOrderGetsAlphabeticalOrder() {
        String json = MockReranker.answer("Rank the dishes in alphabetical order.", HISTORY, CANDIDATES, 3);

        assertThat(ids(json, 4, 3)).containsExactly(1, 2, 3);   // Aloo Gobi, Green Curry, Penne
    }

    @Test
    void theLimitIsRespectedAndTheAnswerAlwaysPassesTheParser() {
        assertThat(ids(MockReranker.answer("x", HISTORY, CANDIDATES, 1), 4, 1)).hasSize(1);
        assertThat(ids(MockReranker.answer("x", "", CANDIDATES, 10), 4, 10)).hasSize(4);
    }
}
