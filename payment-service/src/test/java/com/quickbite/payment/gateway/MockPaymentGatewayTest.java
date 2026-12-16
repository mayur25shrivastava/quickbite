package com.quickbite.payment.gateway;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.quickbite.payment.config.MockGatewayProperties;
import java.math.BigDecimal;
import java.time.Duration;
import org.junit.jupiter.api.Test;

class MockPaymentGatewayTest {

    private final MockPaymentGateway gateway = new MockPaymentGateway(new MockGatewayProperties(Duration.ofMillis(50)));
    private static final BigDecimal AMOUNT = new BigDecimal("100.00");

    private ChargeResult charge(String key, String token) {
        return gateway.charge(key, AMOUNT, "INR", token);
    }

    @Test
    void successTokenAndMissingTokenAreApproved() {
        assertThat(charge("k1", "tok_success").approved()).isTrue();
        assertThat(charge("k2", null).approved()).isTrue();
    }

    @Test
    void declineTokensAreDeclinedWithAReason() {
        assertThat(charge("k1", "tok_declined").reason()).isEqualTo("CARD_DECLINED");
        assertThat(charge("k2", "tok_insufficient").reason()).isEqualTo("INSUFFICIENT_FUNDS");
        assertThat(charge("k3", "tok_what").reason()).isEqualTo("UNKNOWN_PAYMENT_METHOD");
    }

    @Test
    void slowTokenIsApprovedAfterTheDelay() {
        long start = System.nanoTime();

        ChargeResult result = charge("k1", "tok_slow");

        assertThat(result.approved()).isTrue();
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isGreaterThanOrEqualTo(Duration.ofMillis(40));
    }

    @Test
    void flakyTokenFailsOnceThenSucceeds() {
        assertThatThrownBy(() -> charge("k1", "tok_flaky")).isInstanceOf(GatewayException.class);
        assertThat(charge("k1", "tok_flaky").approved()).isTrue();
    }

    @Test
    void timeoutTokenAlwaysFails() {
        assertThatThrownBy(() -> charge("k1", "tok_timeout")).isInstanceOf(GatewayException.class);
        assertThatThrownBy(() -> charge("k1", "tok_timeout")).isInstanceOf(GatewayException.class);
    }

    @Test
    void theSameKeyAlwaysGetsTheSameAnswer() {
        ChargeResult first = charge("k1", "tok_declined");

        // even if a different token is sent later, the provider remembers its first answer for the key
        assertThat(charge("k1", "tok_success")).isEqualTo(first);
    }
}
