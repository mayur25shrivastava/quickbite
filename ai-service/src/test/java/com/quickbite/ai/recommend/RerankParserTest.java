package com.quickbite.ai.recommend;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.quickbite.ai.structured.InvalidOutputException;
import org.junit.jupiter.api.Test;

class RerankParserTest {

    @Test
    void validRankingIsParsedInOrder() {
        var picks = RerankParser.parse("```json\n{\"ranking\":[{\"id\":3,\"reason\":\"Best match.\"},{\"id\":1,\"reason\":\"Also good\"}]}\n```", 4, 3);

        assertThat(picks).containsExactly(new RerankParser.Pick(3, "Best match."), new RerankParser.Pick(1, "Also good"));
    }

    @Test
    void invalidAnswersAreRejected() {
        String[] bad = {
                "{\"ranking\":[]}",                                                             // empty
                "{\"ranking\":[{\"id\":1,\"reason\":\"a\"},{\"id\":2,\"reason\":\"b\"},{\"id\":3,\"reason\":\"c\"},{\"id\":4,\"reason\":\"d\"}]}",   // more than the limit (3)
                "{\"ranking\":[{\"id\":0,\"reason\":\"a\"}]}",                                  // below range
                "{\"ranking\":[{\"id\":5,\"reason\":\"a\"}]}",                                  // above range (4 candidates)
                "{\"ranking\":[{\"id\":1,\"reason\":\"a\"},{\"id\":1,\"reason\":\"b\"}]}",      // duplicate
                "{\"ranking\":[{\"id\":\"1\",\"reason\":\"a\"}]}",                              // id as string
                "{\"ranking\":[{\"id\":1.5,\"reason\":\"a\"}]}",                                // id not an integer
                "{\"ranking\":[{\"id\":1}]}",                                                   // no reason
                "{\"ranking\":[{\"id\":1,\"reason\":\"  \"}]}",                                 // blank reason
                "{\"ranking\":[{\"id\":1,\"reason\":\"" + "x".repeat(101) + "\"}]}",            // reason too long
                "{\"ranking\":[1,2]}",                                                          // entries are not objects
                "{\"ranking\":\"1,2,3\"}",                                                      // not an array
                "{\"result\":[]}", "not json", ""};
        for (String answer : bad) {
            assertThatThrownBy(() -> RerankParser.parse(answer, 4, 3)).as(answer).isInstanceOf(InvalidOutputException.class);
        }
    }

    @Test
    void reasonsAreCleanedOfControlCharacters() {
        var picks = RerankParser.parse("{\"ranking\":[{\"id\":1,\"reason\":\"line one\\nline\\ttwo\"}]}", 2, 2);

        assertThat(picks.get(0).reason()).isEqualTo("line one line two");
    }
}
