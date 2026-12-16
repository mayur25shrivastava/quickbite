# Phase 5 notes: Resilience (Resilience4j) and gateway protection

Phase 5 of the roadmap was split in two to stay reviewable:

- **Phase 5 (this one):** circuit breaker, retry, bulkhead on the order -> catalog call; circuit breaker + bulkhead on the payment provider call; gateway Redis rate limiting; gateway circuit breaker with fallback.
- **Phase 5b (next):** the saga orchestrator in order-service (this is also what fixes the known races from Phase 4).

## Read this first: verification status

Same situation as before: no Maven Central and no Docker in the sandbox, so **none of the new Spring code was compiled and no test was run**. Run `mvn verify` locally and send me any compile or test errors.

| Check | Result |
|---|---|
| All 275 Java files parse (JDK parser) | Done |
| All `pom.xml` / `.yml` well-formed; `smoke-phase5.sh` passes `bash -n` | Done |
| Compile against Resilience4j 2.2, Spring Cloud Gateway, Spring Data Redis Reactive | **Not verified** |
| 7 + 5 resilience unit tests, 6 filter unit tests, 5 Redis Lua tests, 2 fallback tests | **Not run** |
| Lua token-bucket script behaves correctly in real Redis | **Not verified** (covered by `RedisTokenBucketRateLimiterIT`) |
| `smoke-phase5.sh` against the running stack | **Not verified** |

### Spots most likely to need a fix on the first build

1. **Spring Cloud circuit-breaker class names** in `GatewayResilienceConfig` (`ReactiveResilience4JCircuitBreakerFactory`, `Resilience4JConfigBuilder`): if an import fails, the package differs in your Spring Cloud version.
2. **`RedisScript<List>` raw type** in `RedisTokenBucketRateLimiter` (the result of a Lua array comes back as a `List` of `Long`). Compiler warnings are expected, errors are not.
3. **`RedisTokenBucketRateLimiterIT`** builds the Lettuce connection by hand; if it hangs, check Docker is running.
4. **Gateway fallback IT**: relies on connection refused on port 1 triggering the fallback. If it returns a raw 5xx instead, look at how the `CircuitBreaker` filter is declared in `application.yml`.
5. Docker 29+ vs Testcontainers: see Phase 1 notes.

## What was built

### Order -> catalog (order-service)
`ResilientCatalogClient` (the `@Primary` bean) wraps `RestCatalogClient`:

```
Retry( CircuitBreaker( Bulkhead( HTTP call ) ) )
```

| Layer | Setting (defaults, `app.resilience.catalog.*`) | Why |
|---|---|---|
| Retry | 3 attempts, exponential backoff from 100 ms (x2) with 50% jitter; only `CatalogUnavailableException` | Smooths over one-off blips; jitter stops callers retrying in lockstep |
| Circuit breaker | window 10 calls, min 5, opens at 50% failures, 10 s open, 3 trial calls; only `CatalogUnavailableException` counts | A dead catalog is rejected instantly instead of costing 2 s per request |
| Bulkhead | 20 concurrent calls, no waiting | A slow catalog cannot use up all request threads |
| Time limiter | the HTTP read timeout (2 s) | The call is synchronous; Resilience4j's `TimeLimiter` is built for futures, so it adds nothing here |

An open breaker or full bulkhead is turned into the same `CatalogUnavailableException`, so clients always see **503**. A 404 is a business answer (`Optional.empty()`) and is never retried or counted as a failure. Metrics (`resilience4j_circuitbreaker_*`, `_bulkhead_*`, `_retry_*`) are bound to Micrometer.

### Payment provider (payment-service)
`ResilientPaymentGateway` (`@Primary`) wraps `MockPaymentGateway` with **CircuitBreaker( Bulkhead( call ) )**, no retry layer: the Kafka retry topics from Phase 4 already retry after 5 s and 30 s and survive a restart. While the breaker is open, messages fail fast (`GatewayException`) and wait in the retry topics instead of hammering the provider. Declines are normal answers and never count as failures.

### Gateway
- **Rate limiting:** `RateLimitFilter` (order -190, right after JWT) with a **token bucket in Redis** (`redis/token-bucket.lua`, runs atomically in Redis, uses Redis' clock). Key = user id if logged in, else client IP; `/api/auth/**` has a stricter bucket per IP (burst 20, then 1/s) against password guessing; normal API: burst 20, 10/s. Denied: **429** + `Retry-After` + problem body. Allowed responses carry `X-RateLimit-Remaining`. `/actuator/**` and CORS preflights are exempt.
- **Fail open:** if Redis is down or slower than 300 ms the request is allowed and a warning is logged. The Redis health indicator is switched off for the same reason.
- **Circuit breaker:** each service route has a `CircuitBreaker` filter (10 s time limit, window 20, opens at 50%, 15 s open) with `fallbackUri: forward:/fallback/<name>`, answered by `FallbackController` with a 503 problem body and `Retry-After: 5`. It trips on connection errors and timeouts, not on a service's own 4xx/5xx answers.
- `RATE_LIMIT_ENABLED=false` turns the limiter off (docker-compose passes it through).

## How to run
```
mvn verify
docker compose --profile apps up -d --build
./scripts/smoke-phase5.sh
```
By hand: `docker compose stop catalog-service`, then place orders (503, then the breaker opens; look for `Circuit breaker 'catalog' changed state` in the order-service log) and `GET /api/catalog/restaurants` (503 from the gateway fallback). Start it again and it recovers after the open period.

## Tests
- `ResilientCatalogClientTest` (7): retry then success, retries used up, 404 not retried/counted, breaker opens and rejects without calling the catalog, half-open recovery, full bulkhead rejects instantly, registries.
- `ResilientPaymentGatewayTest` (5): approvals/declines pass through, declines not failures, breaker opens and fails fast as `GatewayException`, half-open recovery, refund.
- `RateLimitFilterTest` (6): key per user / per IP / auth, 429 body and header, exempt paths, filter order.
- `RedisTokenBucketRateLimiterIT` (5, real Redis): burst then deny, remaining counts down, refill over time, separate keys, fail open.
- `GatewayFallbackIT` (2): unreachable catalog gives the 503 fallback, with the correlation id.
- Existing ITs: `AbstractOrderIT` / `AbstractPaymentIT` set a huge breaker window so tests that make the fake service fail on purpose do not leave the breaker open for the next test; `GatewaySecurityIT` sets `app.rate-limit.enabled=false`.

## Decisions and trade-offs
- **Programmatic Resilience4j, no annotations/AOP:** the order of the layers is visible in one class and unit-testable without Spring.
- **Retry outside the breaker:** every attempt passes the breaker, so once it opens the retries stop immediately.
- **Retry only for the catalog, not for payments:** the payment side already has durable, delayed retries (Kafka topics); stacking in-memory retries on top would multiply load on a struggling provider.
- **Custom Lua token bucket instead of Spring's `RedisRateLimiter`:** shows how it works, handles `Retry-After`, uses Redis time, and lets me key by user/IP with different limits per path. Spring's built-in limiter would be fewer lines.
- **Rate limit after JWT:** users are limited by id (fair across shared IPs), but unauthenticated floods are only limited on public paths. Rejected tokens never reach the limiter. Trade-off: invalid-token floods are cheap rejections, not limited.
- **Client IP is the TCP peer, `X-Forwarded-For` ignored:** it can be forged. Behind a real load balancer, configure it to preserve the client address.
- **Fail open on Redis errors:** availability over strictness for a public API.
- **Known gap:** the `/fallback/**` endpoint is reachable directly (it only answers 503, harmless).

## Interview talking points
- Three different failure modes, three tools: slow/dead dependency -> circuit breaker; too many concurrent calls -> bulkhead; transient blip -> retry with exponential backoff and jitter (explain the thundering herd).
- Why the breaker records only infrastructure failures, not 404s or card declines.
- Why a decorator order matters (Retry outside CircuitBreaker outside Bulkhead).
- Why Redis + Lua: token bucket state must be atomic across gateway instances; Redis `TIME` avoids clock skew; fail-open vs fail-closed.
- Token bucket vs fixed window vs sliding window (bursts allowed up to capacity, smooth steady rate).
- Retries at two levels (in-process vs Kafka retry topics) and why they are not stacked.

## Not done (planned)
- Saga orchestrator and the race fixes: Phase 5b.
- Per-route custom limits and `X-Forwarded-For` support behind a trusted proxy.
