package com.quickbite.ai.support;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.quickbite.ai.structured.InvalidOutputException;
import org.junit.jupiter.api.Test;

class TicketTriageParserTest {

    private static String json(String category, String priority, String confidence, String reply) {
        return "{\"category\":\"" + category + "\",\"priority\":\"" + priority + "\",\"confidence\":" + confidence
                + ",\"reply\":\"" + reply + "\"}";
    }

    @Test
    void validAnswerIsParsed() {
        TicketTriage t = TicketTriageParser.parse(json("ORDER_STATUS", "LOW", "0.9", "Track it in the app."), 400);

        assertThat(t).isEqualTo(new TicketTriage("ORDER_STATUS", "LOW", 0.9, "Track it in the app."));
    }

    @Test
    void codeFencesAndIntegerConfidenceAreAccepted() {
        TicketTriage t = TicketTriageParser.parse("```json\n" + json("OTHER", "LOW", "1", "Hi.") + "\n```", 400);

        assertThat(t.confidence()).isEqualTo(1.0);
    }

    @Test
    void invalidAnswersAreRejected() {
        String[] bad = {
                json("SHIPPING", "LOW", "0.9", "x"),                 // unknown category
                json("OTHER", "URGENT", "0.9", "x"),                 // unknown priority
                json("OTHER", "LOW", "1.2", "x"),                    // confidence out of range
                json("OTHER", "LOW", "-0.1", "x"),
                json("OTHER", "LOW", "\"high\"", "x"),               // confidence not a number
                json("OTHER", "LOW", "0.9", "   "),                  // empty reply
                json("OTHER", "LOW", "0.9", "x".repeat(401)),        // reply too long
                "{\"category\":\"OTHER\",\"priority\":\"LOW\",\"confidence\":0.9}",   // reply missing
                "not json", "", "[1,2]"};
        for (String answer : bad) {
            assertThatThrownBy(() -> TicketTriageParser.parse(answer, 400)).as(answer).isInstanceOf(InvalidOutputException.class);
        }
    }
}
