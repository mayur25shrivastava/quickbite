package com.quickbite.orders.config;

import com.quickbite.orders.infrastructure.catalog.CatalogUnavailableException;
import io.github.resilience4j.bulkhead.Bulkhead;
import io.github.resilience4j.bulkhead.BulkheadConfig;
import io.github.resilience4j.bulkhead.BulkheadRegistry;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.github.resilience4j.core.IntervalFunction;
import io.github.resilience4j.micrometer.tagged.TaggedBulkheadMetrics;
import io.github.resilience4j.micrometer.tagged.TaggedCircuitBreakerMetrics;
import io.github.resilience4j.micrometer.tagged.TaggedRetryMetrics;
import io.github.resilience4j.retry.Retry;
import io.github.resilience4j.retry.RetryConfig;
import io.github.resilience4j.retry.RetryRegistry;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Builds the three Resilience4j objects used around the catalog call. Done in plain Java (no annotations, no AOP) so
 * the order of the layers is visible in one place: see ResilientCatalogClient.
 */
@Configuration
public class ResilienceConfig {

    private static final Logger log = LoggerFactory.getLogger(ResilienceConfig.class);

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
    public RetryRegistry retryRegistry(MeterRegistry meters) {
        RetryRegistry registry = RetryRegistry.ofDefaults();
        TaggedRetryMetrics.ofRetryRegistry(registry).bindTo(meters);
        return registry;
    }

    @Bean
    public CircuitBreaker catalogCircuitBreaker(CircuitBreakerRegistry registry, ResilienceProperties p) {
        CircuitBreakerConfig config = CircuitBreakerConfig.custom()
                .slidingWindowType(CircuitBreakerConfig.SlidingWindowType.COUNT_BASED)
                .slidingWindowSize(p.windowSize())
                .minimumNumberOfCalls(p.minimumCalls())
                .failureRateThreshold(p.failureRateThreshold())
                .waitDurationInOpenState(p.openDuration())
                .permittedNumberOfCallsInHalfOpenState(p.halfOpenCalls())
                .automaticTransitionFromOpenToHalfOpenEnabled(false)
                // Only "catalog is broken" counts. A 404 comes back as Optional.empty(), not an exception.
                .recordExceptions(CatalogUnavailableException.class)
                .build();
        CircuitBreaker breaker = registry.circuitBreaker("catalog", config);
        breaker.getEventPublisher().onStateTransition(e ->
                log.warn("Circuit breaker '{}' changed state: {}", e.getCircuitBreakerName(), e.getStateTransition()));
        return breaker;
    }

    @Bean
    public Retry catalogRetry(RetryRegistry registry, ResilienceProperties p) {
        RetryConfig config = RetryConfig.custom()
                .maxAttempts(p.retryAttempts())
                // exponential backoff (x2) with +-50% random jitter, so many callers do not retry in lockstep
                .intervalFunction(IntervalFunction.ofExponentialRandomBackoff(p.retryInitialBackoff(), 2.0, 0.5))
                .retryExceptions(CatalogUnavailableException.class)
                .build();
        return registry.retry("catalog", config);
    }

    @Bean
    public Bulkhead catalogBulkhead(BulkheadRegistry registry, ResilienceProperties p) {
        BulkheadConfig config = BulkheadConfig.custom()
                .maxConcurrentCalls(p.maxConcurrentCalls())
                .maxWaitDuration(java.time.Duration.ZERO)   // full: fail fast instead of queueing
                .build();
        return registry.bulkhead("catalog", config);
    }
}
