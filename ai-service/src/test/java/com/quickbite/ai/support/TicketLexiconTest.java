package com.quickbite.ai.support;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

class TicketLexiconTest {

    @Test
    void categoriesAreChosenByKeyword() {
        assertThat(TicketLexicon.classify("Where is my order? I want to track it").category()).isEqualTo("ORDER_STATUS");
        assertThat(TicketLexicon.classify("I was charged twice").category()).isEqualTo("PAYMENT_REFUND");
        assertThat(TicketLexicon.classify("The pizza was cold and soggy").category()).isEqualTo("FOOD_QUALITY");
        assertThat(TicketLexicon.classify("My order is late").category()).isEqualTo("DELIVERY_ISSUE");
        assertThat(TicketLexicon.classify("I forgot my password").category()).isEqualTo("ACCOUNT");
        assertThat(TicketLexicon.classify("hello there").category()).isEqualTo("OTHER");
    }

    @Test
    void paymentWinsWhenSeveralTopicsAppear() {
        assertThat(TicketLexicon.classify("I want a refund for the cold pizza").category()).isEqualTo("PAYMENT_REFUND");
    }

    @Test
    void confidenceIsLowWhenNothingIsRecognised() {
        assertThat(TicketLexicon.classify("hello there").confidence()).isLessThan(0.7);
        assertThat(TicketLexicon.classify("Where is my order?").confidence()).isGreaterThanOrEqualTo(0.7);
    }

    @Test
    void priorityFollowsRiskAndSensitivity() {
        assertThat(TicketLexicon.classify("Where is my order?").priority()).isEqualTo("LOW");
        assertThat(TicketLexicon.classify("My order is late").priority()).isEqualTo("MEDIUM");
        assertThat(TicketLexicon.classify("This is fraud, I was charged").priority()).isEqualTo("HIGH");
    }

    @Test
    void everyReplyIsSafeAndShortEnough() {
        for (String text : List.of("Where is my order?", "I was charged twice", "The pizza was cold", "My order is late",
                "I forgot my password", "hello there")) {
            String reply = TicketLexicon.classify(text).reply();
            assertThat(TicketRules.isUnsafeReply(reply)).as(reply).isFalse();
            assertThat(reply.length()).isBetween(1, 400);
        }
    }
}
