package com.quickbite.ai.review;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.quickbite.ai.structured.InvalidOutputException;
import org.junit.jupiter.api.Test;

class ReviewAnalysisParserTest {

    private static String json(String sentiment, String aspects, String summary) {
        return "{\"sentiment\":\"" + sentiment + "\",\"aspects\":" + aspects + ",\"summary\":\"" + summary + "\"}";
    }

    @Test
    void validAnswerIsParsed() {
        var a = ReviewAnalysisParser.parse(json("POSITIVE", "[{\"name\":\"food\",\"sentiment\":\"POSITIVE\"}]", "Loved it."), 5);

        assertThat(a.sentiment()).isEqualTo("POSITIVE");
        assertThat(a.aspects()).containsExactly(new ReviewAnalysis.Aspect("food", "POSITIVE"));
        assertThat(a.summary()).isEqualTo("Loved it.");
    }

    @Test
    void codeFenceAndPoliteSentenceAroundTheJsonAreTolerated() {
        String wrapped = "Sure! Here you go:\n```json\n" + json("NEUTRAL", "[]", "Fine.") + "\n```\nHope that helps.";

        assertThat(ReviewAnalysisParser.parse(wrapped, 3).sentiment()).isEqualTo("NEUTRAL");
    }

    @Test
    void summaryWhitespaceIsNormalised() {
        assertThat(ReviewAnalysisParser.parse(json("NEUTRAL", "[]", "  Two   spaces  "), 3).summary()).isEqualTo("Two spaces");
    }

    @Test
    void invalidAnswersAreRejected() {
        String[] invalid = {
            "",
            "no json here",
            "{\"sentiment\":\"GREAT\",\"aspects\":[],\"summary\":\"x\"}",
            json("positive", "[]", "lower case is not in the allowed set"),
            json("POSITIVE", "[{\"name\":\"weather\",\"sentiment\":\"POSITIVE\"}]", "x"),
            json("POSITIVE", "[{\"name\":\"food\",\"sentiment\":\"AMAZING\"}]", "x"),
            json("POSITIVE", "[{\"name\":\"food\",\"sentiment\":\"POSITIVE\"},{\"name\":\"food\",\"sentiment\":\"NEGATIVE\"}]", "x"),
            json("POSITIVE", "[]", "x".repeat(201)),
            "{\"sentiment\":\"POSITIVE\",\"aspects\":\"none\",\"summary\":\"x\"}",
            json("POSITIVE", "[]", "   "),
            "{\"sentiment\":\"POSITIVE\",\"aspects\":[]}",
            "{\"sentiment\":\"POSITIVE\",\"aspects\":[\"food\"],\"summary\":\"x\"}",
            "{\"sentiment\":\"POSITIVE\",\"aspects\":[,,}",
            "[1,2,3]",
            json("POSITIVE", "[{\"name\":\"food\",\"sentiment\":\"POSITIVE\"},{\"name\":\"delivery\",\"sentiment\":\"POSITIVE\"},"
                    + "{\"name\":\"price\",\"sentiment\":\"POSITIVE\"},{\"name\":\"service\",\"sentiment\":\"POSITIVE\"},"
                    + "{\"name\":\"portion\",\"sentiment\":\"POSITIVE\"},{\"name\":\"hygiene\",\"sentiment\":\"POSITIVE\"}]", "six aspects")
        };
        for (String text : invalid) {
            assertThatThrownBy(() -> ReviewAnalysisParser.parse(text, 3))
                    .as("should be rejected: %s", text)
                    .isInstanceOf(InvalidOutputException.class);
        }
    }

    @Test
    void sentimentThatContradictsTheRatingIsRejected() {
        assertThatThrownBy(() -> ReviewAnalysisParser.parse(json("POSITIVE", "[]", "Great!"), 1))
                .isInstanceOf(InvalidOutputException.class).hasMessageContaining("contradicts");
        assertThatThrownBy(() -> ReviewAnalysisParser.parse(json("NEGATIVE", "[]", "Awful!"), 5))
                .isInstanceOf(InvalidOutputException.class);
        assertThat(ReviewAnalysisParser.parse(json("NEUTRAL", "[]", "Mixed."), 1).sentiment()).isEqualTo("NEUTRAL");
    }
}
