package com.quickbite.ai.support;

import static org.assertj.core.api.Assertions.assertThat;

import com.quickbite.ai.support.TriagePolicy.Decision;
import org.junit.jupiter.api.Test;

/** The decision table, one row per test. */
class TriagePolicyTest {

    private static final double THRESHOLD = 0.7;
    private static final String SAFE = "You can follow your order live on the order page of the app.";

    private static TicketTriage model(String category, String priority, double confidence, String reply) {
        return new TicketTriage(category, priority, confidence, reply);
    }

    private static Decision decide(String text, TicketTriage model) {
        return TriagePolicy.decide(text, model, THRESHOLD);
    }

    @Test
    void aLowRiskConfidentTicketIsAnsweredByTheAi() {
        Decision d = decide("Where is my order?", model("ORDER_STATUS", "LOW", 0.9, SAFE));

        assertThat(d.handoff()).isFalse();
        assertThat(d.handoffReason()).isNull();
        assertThat(d.autoReply()).isEqualTo(SAFE);
        assertThat(d.source()).isEqualTo("LLM");
    }

    @Test
    void sensitiveTextAlwaysGoesToAHumanEvenIfTheModelIsSureItIsHarmless() {
        Decision d = decide("Someone used my card, this is fraud", model("ORDER_STATUS", "LOW", 1.0, SAFE));

        assertThat(d.handoff()).isTrue();
        assertThat(d.handoffReason()).isEqualTo("SENSITIVE");
        assertThat(d.priority()).isEqualTo("HIGH");
        assertThat(d.autoReply()).isNull();
    }

    @Test
    void sensitiveWinsOverARequestForAPerson() {
        assertThat(decide("fraud! let me talk to a human", model("OTHER", "LOW", 1.0, SAFE)).handoffReason()).isEqualTo("SENSITIVE");
    }

    @Test
    void aCustomerWhoAsksForAPersonGetsOne() {
        Decision d = decide("I want to talk to a human", model("OTHER", "LOW", 0.95, SAFE));

        assertThat(d.handoff()).isTrue();
        assertThat(d.handoffReason()).isEqualTo("USER_REQUESTED");
    }

    @Test
    void withoutAUsableModelAnswerTheTicketGoesToAHumanWithAWordListLabel() {
        Decision d = decide("I was charged twice", null);

        assertThat(d.handoff()).isTrue();
        assertThat(d.handoffReason()).isEqualTo("MODEL_UNAVAILABLE");
        assertThat(d.category()).isEqualTo("PAYMENT_REFUND");
        assertThat(d.source()).isEqualTo("RULES");
        assertThat(d.autoReply()).isNull();
    }

    @Test
    void unavailableModelDoesNotHideSensitiveOrHumanRequests() {
        assertThat(decide("this is a scam", null).handoffReason()).isEqualTo("SENSITIVE");
        assertThat(decide("get me a manager", null).handoffReason()).isEqualTo("USER_REQUESTED");
    }

    @Test
    void lowConfidenceGoesToAHumanAndTheThresholdItselfIsEnough() {
        assertThat(decide("Where is my order?", model("ORDER_STATUS", "LOW", 0.69, SAFE)).handoffReason()).isEqualTo("LOW_CONFIDENCE");
        assertThat(decide("Where is my order?", model("ORDER_STATUS", "LOW", 0.70, SAFE)).handoff()).isFalse();
    }

    @Test
    void deliveryFoodAndPaymentTopicsAreNeverAnsweredAutomatically() {
        for (String category : new String[] {"DELIVERY_ISSUE", "FOOD_QUALITY", "PAYMENT_REFUND"}) {
            Decision d = decide("something happened", model(category, "LOW", 0.99, SAFE));
            assertThat(d.handoffReason()).as(category).isEqualTo("HIGH_RISK_CATEGORY");
        }
    }

    @Test
    void aTicketThatIsNotLowPriorityGoesToAHuman() {
        Decision d = decide("Where is my order?", model("ORDER_STATUS", "MEDIUM", 0.9, SAFE));

        assertThat(d.handoffReason()).isEqualTo("HIGH_PRIORITY");
        assertThat(d.priority()).isEqualTo("MEDIUM");
    }

    @Test
    void aReplyThatPromisesMoneyOrCarriesLinksIsNeverSent() {
        for (String reply : new String[] {"We will refund you", "Open https://x.example", "Mail me at a@b.com", "Call 555 123 4567"}) {
            Decision d = decide("Where is my order?", model("ORDER_STATUS", "LOW", 0.95, reply));
            assertThat(d.handoffReason()).as(reply).isEqualTo("UNSAFE_REPLY");
            assertThat(d.autoReply()).isNull();
        }
    }

    @Test
    void accountAndOtherQuestionsAreAnsweredWhenConfident() {
        assertThat(decide("I forgot my password", model("ACCOUNT", "LOW", 0.8, SAFE)).handoff()).isFalse();
        assertThat(decide("Do you deliver on Sundays?", model("OTHER", "LOW", 0.8, SAFE)).handoff()).isFalse();
    }
}
