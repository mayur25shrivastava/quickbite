package com.quickbite.payment.gateway;

import io.github.resilience4j.bulkhead.Bulkhead;
import io.github.resilience4j.bulkhead.BulkheadFullException;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import java.math.BigDecimal;
import java.util.function.Supplier;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;

/**
 * Protects calls to the payment provider with a circuit breaker and a bulkhead:
 *
 * <pre>
 *   CircuitBreaker( Bulkhead( provider call ) )
 * </pre>
 *
 * There is no retry layer: when the provider is down the exception reaches the Kafka listener, whose retry topics
 * (5 s, 30 s, then dead letter) do the waiting. While the breaker is open, messages fail fast and go to those retry
 * topics without hammering a provider that is already struggling. An open breaker or full bulkhead is reported as
 * {@link GatewayException}, i.e. "temporary", so the message is retried later rather than lost.
 */
@Primary
@Component
public class ResilientPaymentGateway implements PaymentGateway {

    private final PaymentGateway delegate;
    private final CircuitBreaker breaker;
    private final Bulkhead bulkhead;

    public ResilientPaymentGateway(MockPaymentGateway delegate, CircuitBreaker gatewayCircuitBreaker,
                                   Bulkhead gatewayBulkhead) {
        this.delegate = delegate;
        this.breaker = gatewayCircuitBreaker;
        this.bulkhead = gatewayBulkhead;
    }

    @Override
    public ChargeResult charge(String idempotencyKey, BigDecimal amount, String currency, String method) {
        return protect(() -> delegate.charge(idempotencyKey, amount, currency, method));
    }

    @Override
    public void refund(String idempotencyKey, BigDecimal amount, String currency) {
        protect(() -> {
            delegate.refund(idempotencyKey, amount, currency);
            return null;
        });
    }

    private <T> T protect(Supplier<T> call) {
        Supplier<T> decorated = CircuitBreaker.decorateSupplier(breaker, Bulkhead.decorateSupplier(bulkhead, call));
        try {
            return decorated.get();
        } catch (CallNotPermittedException e) {
            throw new GatewayException("Payment provider circuit breaker is open");
        } catch (BulkheadFullException e) {
            throw new GatewayException("Too many concurrent payment provider calls");
        }
    }
}
