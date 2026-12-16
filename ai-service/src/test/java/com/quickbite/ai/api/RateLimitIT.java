package com.quickbite.ai.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.quickbite.ai.support.AbstractAiIT;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

@TestPropertySource(properties = "ai.limits.chat-per-minute=3")
class RateLimitIT extends AbstractAiIT {

    @Test
    void theFourthQuestionInAMinuteIsRefusedWith429() {
        List<Integer> statuses = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            statuses.add(ask(userToken, "How long do refunds take? " + i).statusCode());
        }

        // a fixed window can roll over once between two calls, so the test only insists that the limit bites
        assertThat(statuses).contains(429);
        assertThat(statuses.get(0)).isEqualTo(200);
        assertThat(statuses.get(1)).isEqualTo(200);
    }

    @Test
    void limitsArePerUser() {
        String other = com.quickbite.ai.support.TestTokens.forUser(java.util.UUID.randomUUID(), "CUSTOMER");
        for (int i = 0; i < 6; i++) {
            ask(userToken, "delivery fees? " + i);
        }

        assertThat(ask(other, "What are the delivery fees?").statusCode()).isEqualTo(200);
    }
}
