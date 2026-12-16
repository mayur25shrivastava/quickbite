package com.quickbite.ai.llm;

import static org.assertj.core.api.Assertions.assertThat;

import com.quickbite.ai.support.TicketTriageParser;
import org.junit.jupiter.api.Test;

/** The mock model's answer to the ticket-triage prompt is valid JSON that the strict parser accepts. */
class MockLlmTicketTest {

    private final MockLlmProvider mock = new MockLlmProvider();

    private LlmResponse ask(String text) {
        return mock.complete(new LlmRequest("rules", "<ticket>\n" + text + "\n</ticket>", 300, 0));
    }

    @Test
    void answersWithJsonThatPassesTheParser() {
        var triage = TicketTriageParser.parse(ask("Where is my order?").text(), 400);

        assertThat(triage.category()).isEqualTo("ORDER_STATUS");
        assertThat(triage.priority()).isEqualTo("LOW");
        assertThat(triage.confidence()).isGreaterThanOrEqualTo(0.7);
    }

    @Test
    void quotesInTheTicketDoNotBreakTheJson() {
        var triage = TicketTriageParser.parse(ask("The \"pizza\" was cold \\ again").text(), 400);

        assertThat(triage.category()).isEqualTo("FOOD_QUALITY");
    }

    @Test
    void reviewAndRagPromptsAreUnaffected() {
        assertThat(mock.complete(new LlmRequest("rules", "<review>\nRating: 5/5\nDelicious\n</review>", 300, 0)).text())
                .contains("\"sentiment\"");
        assertThat(mock.complete(new LlmRequest("rules", "no context here", 100, 0)).text()).isEqualTo(MockLlmProvider.DONT_KNOW);
    }
}
