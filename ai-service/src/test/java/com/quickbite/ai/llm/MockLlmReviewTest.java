package com.quickbite.ai.llm;

import static org.assertj.core.api.Assertions.assertThat;

import com.quickbite.ai.review.ReviewAnalysisParser;
import org.junit.jupiter.api.Test;

/** The mock model's answer to the review-analysis prompt is valid JSON that the strict parser accepts. */
class MockLlmReviewTest {

    private final MockLlmProvider mock = new MockLlmProvider();

    private LlmResponse ask(int rating, String text) {
        return mock.complete(new LlmRequest("rules", "<review>\nRating: " + rating + "/5\n" + text + "\n</review>", 300, 0));
    }

    @Test
    void answersWithJsonThatPassesTheParser() {
        var response = ask(5, "The pizza was delicious. Delivery was fast!");

        var analysis = ReviewAnalysisParser.parse(response.text(), 5);

        assertThat(analysis.sentiment()).isEqualTo("POSITIVE");
        assertThat(analysis.aspects()).extracting(a -> a.name()).containsExactly("food", "delivery");
        assertThat(response.model()).isEqualTo("mock-llm");
        assertThat(response.inputTokens()).isPositive();
    }

    @Test
    void quotesAndBackslashesInTheReviewDoNotBreakTheJson() {
        var response = ask(2, "He said \"cold\" \\ and late.");

        assertThat(ReviewAnalysisParser.parse(response.text(), 2).summary()).contains("\"cold\"");
    }

    @Test
    void ragPromptsAreStillAnsweredAsBefore() {
        var response = mock.complete(new LlmRequest("rules",
                "<context>\n[1] Margherita - Classic pizza, vegetarian.\n</context>\n<user_question>is the margherita vegetarian</user_question>", 100, 0));

        assertThat(response.text()).contains("vegetarian").contains("[1]");
    }
}
