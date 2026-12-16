package com.quickbite.payment.gateway;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.quickbite.payment.config.GatewayResilienceConfig;
import com.quickbite.payment.config.GatewayResilienceProperties;
import com.quickbite.payment.config.MockGatewayProperties;
import io.github.resilience4j.bulkhead.Bulkhead;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.math.BigDecimal;
import java.time.Duration;
import org.junit.jupiter.api.Test;

/** Uses the real MockPaymentGateway (tok_timeout always fails) and real Resilience4j objects. No Spring. */
class ResilientPaymentGatewayTest {

    private static final BigDecimal AMOUNT = new BigDecimal("10.00");

    private CircuitBreaker breaker;

    private ResilientPaymentGateway gateway(int window, int minCalls, Duration open) {
        GatewayResilienceProperties p = new GatewayResilienceProperties(50, window, minCalls, open, 2, 10);
        GatewayResilienceConfig config = new GatewayResilienceConfig();
        SimpleMeterRegistry meters = new SimpleMeterRegistry();
        breaker = config.gatewayCircuitBreaker(config.circuitBreakerRegistry(meters), p);
        Bulkhead bulkhead = config.gatewayBulkhead(config.bulkheadRegistry(meters), p);
        return new ResilientPaymentGateway(new MockPaymentGateway(new MockGatewayProperties(Duration.ofMillis(1))),
                breaker, bulkhead);
    }

    @Test
    void passesApprovalsAndDeclinesThrough() {
        ResilientPaymentGateway gateway = gateway(10, 5, Duration.ofSeconds(30));

        assertThat(gateway.charge("o1", AMOUNT, "INR", "tok_success").approved()).isTrue();
        ChargeResult declined = gateway.charge("o2", AMOUNT, "INR", "tok_declined");
        assertThat(declined.approved()).isFalse();
        assertThat(declined.reason()).isEqualTo("CARD_DECLINED");
    }

    @Test
    void declinesAreNotCountedAsFailures() {
        ResilientPaymentGateway gateway = gateway(4, 4, Duration.ofSeconds(30));

        for (int i = 0; i < 10; i++) {
            gateway.charge("d" + i, AMOUNT, "INR", "tok_declined");
        }

        assertThat(breaker.getState()).isEqualTo(CircuitBreaker.State.CLOSED);
        assertThat(breaker.getMetrics().getNumberOfFailedCalls()).isZero();
    }

    @Test
    void breakerOpensAfterProviderFailuresAndThenFailsFastAsGatewayException() {
        ResilientPaymentGateway gateway = gateway(4, 4, Duration.ofSeconds(30));
        for (int i = 0; i < 4; i++) {
            String key = "t" + i;
            assertThatThrownBy(() -> gateway.charge(key, AMOUNT, "INR", "tok_timeout"))
                    .isInstanceOf(GatewayException.class);
        }
        assertThat(breaker.getState()).isEqualTo(CircuitBreaker.State.OPEN);

        // Even a perfectly good payment is now refused quickly (as a temporary error), without calling the provider.
        assertThatThrownBy(() -> gateway.charge("good", AMOUNT, "INR", "tok_success"))
                .isInstanceOf(GatewayException.class)
                .hasMessageContaining("circuit breaker");
    }

    @Test
    void breakerClosesAgainOnceTheProviderAnswersInHalfOpen() throws Exception {
        ResilientPaymentGateway gateway = gateway(4, 4, Duration.ofMillis(100));
        for (int i = 0; i < 4; i++) {
            String key = "t" + i;
            assertThatThrownBy(() -> gateway.charge(key, AMOUNT, "INR", "tok_timeout"))
                    .isInstanceOf(GatewayException.class);
        }
        Thread.sleep(200);

        assertThat(gateway.charge("a", AMOUNT, "INR", "tok_success").approved()).isTrue();
        assertThat(gateway.charge("b", AMOUNT, "INR", "tok_success").approved()).isTrue();
        assertThat(breaker.getState()).isEqualTo(CircuitBreaker.State.CLOSED);
    }

    @Test
    void refundIsProtectedToo() {
        ResilientPaymentGateway gateway = gateway(10, 5, Duration.ofSeconds(30));
        gateway.refund("o1", AMOUNT, "INR");   // must not throw
    }
}
