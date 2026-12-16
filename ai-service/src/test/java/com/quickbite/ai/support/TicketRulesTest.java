package com.quickbite.ai.support;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class TicketRulesTest {

    @Test
    void sensitiveWordsAreRecognised() {
        for (String text : new String[] {"This is fraud", "Someone made an unauthorized charge", "I think I got food poisoning",
                "I will call my lawyer", "I had an allergic reaction", "The rider threatened me", "my account was HACKED",
                "I am going to the police", "that is a scam", "the food made me sick"}) {
            assertThat(TicketRules.isSensitive(text)).as(text).isTrue();
        }
    }

    @Test
    void ordinaryTextIsNotSensitive() {
        for (String text : new String[] {"Where is my order?", "I forgot my password", "The pizza was cold", "my order is late",
                "Thanks, the delivery was quick"}) {
            assertThat(TicketRules.isSensitive(text)).as(text).isFalse();
        }
    }

    @Test
    void requestsForAPersonAreRecognised() {
        for (String text : new String[] {"I want to talk to a human", "let me speak to someone", "get me a manager",
                "Can I talk to a person?", "I need a real person", "Connect me to a representative"}) {
            assertThat(TicketRules.wantsHuman(text)).as(text).isTrue();
        }
        assertThat(TicketRules.wantsHuman("Where is my order?")).isFalse();
    }

    @Test
    void unsafeRepliesAreRecognised() {
        for (String reply : new String[] {"We will refund you in full", "You get a discount on the next order", "Compensation is on its way",
                "Visit https://example.com/help", "Open www.example.com", "Write to help@example.com", "Call 555 123 4567",
                "We will credit your account", "Here is a voucher"}) {
            assertThat(TicketRules.isUnsafeReply(reply)).as(reply).isTrue();
        }
    }

    @Test
    void safeRepliesAreNotFlagged() {
        assertThat(TicketRules.isUnsafeReply("You can follow your order live on the order page of the app.")).isFalse();
        assertThat(TicketRules.isUnsafeReply("Your order 42 should arrive in 20 minutes.")).isFalse();
    }
}
