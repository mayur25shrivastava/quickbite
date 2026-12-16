package com.quickbite.payment.config;

import com.quickbite.payment.gateway.GatewayException;
import io.github.resilience4j.bulkhead.Bulkhead;
import io.github.resilience4j.bulkhead.BulkheadConfig;
import io.github.resilience4j.bulkhead.BulkheadRegistry;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.github.resilience4j.micrometer.tagged.TaggedBulkheadMetrics;
import io.github.resilience4j.micrometer.tagged.TaggedCircuitBreakerMetrics;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Circuit breaker and bulkhead for the payment provider. Plain Java, no annotations (see ResilientPaymentGateway). */
@Configuration
public class GatewayResilienceConfig {

    private static final Logger log = LoggerFactory.getLogger(GatewayResilienceConfig.class);

    @Bean
    public CircuitBreakerRegistry circuitBreakerRegistry(MeterRegistry meters) {
        CircuitBreakerRegistry registry = CircuitBreakerRegistry.ofDefaults();
        TaggedCircuitBreakerMetrics.ofCircuitBreakerRegistry(registry).bindTo(meters);
        return registry;
    }

    @Bean
    public BulkheadRegistry bulkheadRegistry(MeterRegistry meters) {
        BulkheadRegistry registry = BulkheadRegistry.ofDefaults();
        TaggedBulkheadMetrics.ofBulkheadRegistry(registry).bindTo(meters);
        return registry;
    }

    @Bean
    public CircuitBreaker gatewayCircuitBreaker(CircuitBreakerRegistry registry, GatewayResilienceProperties p) {
        CircuitBreakerConfig config = CircuitBreakerConfig.custom()
                .slidingWindowType(CircuitBreakerConfig.SlidingWindowType.COUNT_BASED)
                .slidingWindowSize(p.windowSize())
                .minimumNumberOfCalls(p.minimumCalls())
                .failureRateThreshold(p.failureRateThreshold())
                .waitDurationInOpenState(p.openDuration())
                .permittedNumberOfCallsInHalfOpenState(p.halfOpenCalls())
                .automaticTransitionFromOpenToHalfOpenEnabled(false)
                // A decline is a normal answer (ChargeResult), only "provider unreachable" counts as a failure.
                .recordExceptions(GatewayException.class)
                .build();
        CircuitBreaker breaker = registry.circuitBreaker("payment-gateway", config);
        breaker.getEventPublisher().onStateTransition(e ->
                log.warn("Circuit breaker '{}' changed state: {}", e.getCircuitBreakerName(), e.getStateTransition()));
        return breaker;
    }

    @Bean
    public Bulkhead gatewayBulkhead(BulkheadRegistry registry, GatewayResilienceProperties p) {
        BulkheadConfig config = BulkheadConfig.custom()
                .maxConcurrentCalls(p.maxConcurrentCalls())
                .maxWaitDuration(Duration.ZERO)
                .build();
        return registry.bulkhead("payment-gateway", config);
    }
}
