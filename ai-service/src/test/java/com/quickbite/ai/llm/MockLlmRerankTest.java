package com.quickbite.ai.llm;

import static org.assertj.core.api.Assertions.assertThat;

import com.quickbite.ai.recommend.RerankParser;
import org.junit.jupiter.api.Test;

/** The mock model answers the rerank prompt with JSON that the strict parser accepts, and obeys the system prompt's ordering rule. */
class MockLlmRerankTest {

    private static final String USER = "Limit: 2\n<history>\n- Margherita | Italian | main\n</history>\n"
            + "<candidates>\n[1] Aloo Gobi | Indian | main | 7.00\n[2] Penne | Italian | main | 8.50\n[3] Brownie | American | dessert | 4.00\n</candidates>";

    private final MockLlmProvider mock = new MockLlmProvider();

    @Test
    void answersWithAParsableRanking() {
        var picks = RerankParser.parse(mock.complete(new LlmRequest("rank by similarity", USER, 300, 0)).text(), 3, 2);

        assertThat(picks).extracting(RerankParser.Pick::id).containsExactly(2, 1);
    }

    @Test
    void thePromptVersionChangesTheAnswer() {
        var picks = RerankParser.parse(mock.complete(new LlmRequest("rank in alphabetical order", USER, 300, 0)).text(), 3, 2);

        assertThat(picks).extracting(RerankParser.Pick::id).containsExactly(1, 3);
    }

    @Test
    void otherPromptsAreUnaffected() {
        assertThat(mock.complete(new LlmRequest("rules", "<ticket>\nWhere is my order?\n</ticket>", 300, 0)).text()).contains("ORDER_STATUS");
        assertThat(mock.complete(new LlmRequest("rules", "nothing", 100, 0)).text()).isEqualTo(MockLlmProvider.DONT_KNOW);
    }
}