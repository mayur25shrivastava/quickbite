package com.quickbite.orders.infrastructure.catalog;

import io.github.resilience4j.bulkhead.Bulkhead;
import io.github.resilience4j.bulkhead.BulkheadFullException;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.retry.Retry;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;

/**
 * Wraps the real catalog call with protection. Layers, outside to inside:
 *
 * <pre>
 *   Retry( CircuitBreaker( Bulkhead( HTTP call ) ) )
 * </pre>
 *
 * <ul>
 *   <li><b>Retry</b> is outermost: every attempt passes the breaker, so an open breaker stops the retries.</li>
 *   <li><b>CircuitBreaker</b>: after too many failures it rejects calls at once (no waiting on a dead service).</li>
 *   <li><b>Bulkhead</b>: caps simultaneous calls so a slow catalog cannot use up all request threads.</li>
 *   <li>The "time limiter" is the HTTP read timeout in CatalogClientConfig (the call is synchronous).</li>
 * </ul>
 *
 * Whatever goes wrong (open breaker, full bulkhead, retries used up) the caller sees one exception,
 * {@link CatalogUnavailableException}, which becomes HTTP 503. Business answers (404) are never failures here.
 */
@Primary
@Component
public class ResilientCatalogClient implements CatalogClient {

    private final CatalogClient delegate;
    private final Retry retry;
    private final CircuitBreaker breaker;
    private final Bulkhead bulkhead;

    public ResilientCatalogClient(RestCatalogClient delegate, Retry catalogRetry,
                                  CircuitBreaker catalogCircuitBreaker, Bulkhead catalogBulkhead) {
        this.delegate = delegate;
        this.retry = catalogRetry;
        this.breaker = catalogCircuitBreaker;
        this.bulkhead = catalogBulkhead;
    }

    @Override
    public Optional<RestaurantInfo> findRestaurant(UUID restaurantId) {
        return protect(() -> delegate.findRestaurant(restaurantId));
    }

    @Override
    public Optional<List<MenuItemInfo>> findMenu(UUID restaurantId) {
        return protect(() -> delegate.findMenu(restaurantId));
    }

    private <T> T protect(Supplier<T> call) {
        Supplier<T> decorated = Retry.decorateSupplier(retry,
                CircuitBreaker.decorateSupplier(breaker,
                        Bulkhead.decorateSupplier(bulkhead, call)));
        try {
            return decorated.get();
        } catch (CallNotPermittedException | BulkheadFullException e) {
            throw new CatalogUnavailableException(e);
        }
    }
}
