# Phase 2 notes: Catalog service, Redis cache-aside, inventory with distributed lock

## Read this first: verification status

Same situation as Phase 1: the sandbox cannot reach Maven Central and has no Docker, so **nothing was compiled and no
test was run**. Everything was written with extra care and checked statically. Run `mvn verify` locally and send me
any compile or test errors; I will fix them before Phase 3.

| Check | Result |
|---|---|
| All 122 Java files parse (JDK parser, `--release 21`) | Done, 0 errors |
| Every `com.quickbite` import resolves; package names match folders | Done, 0 problems |
| All `pom.xml` and `.yml` files well-formed | Done |
| `smoke-phase2.sh`, `smoke-phase1.sh`, `init-databases.sh` pass `bash -n` | Done |
| Test code re-read against the real signatures of the classes it calls | Done by hand |
| Compile with Spring / Hibernate / Mockito / RestAssured | **Not verified** |
| 55 catalog unit tests, 8 common-security tests, 59 catalog ITs, new gateway tests | **Not run** |
| Flyway `V1__init_catalog_schema.sql` applies; Hibernate `validate` accepts the entities | **Not verified** |
| Cache-aside, stampede, null cache against real Redis | **Not verified** |
| `InventoryConcurrencyIT` (100 threads, stock 10, exactly 10 win) | **Not run** |
| Gateway route, public-GET list, `/internal` not routed | **Not verified** |
| Dockerfiles (changed to `COPY . .`), `docker compose --profile apps`, `smoke-phase2.sh` | **Not verified** |

### Spots most likely to need a fix on the first build

1. **Mockito + `TransactionTemplate`** in `InventoryServiceTest`: I subclass `TransactionTemplate` instead of mocking it; if the compiler objects to the `execute` override, drop the `throws` or adjust generics.
2. **`CatalogExceptionHandler` ordering**: it must beat the catch-all in `common-web`. If a concurrent-edit test returns 500 instead of 409, check `@Order(HIGHEST_PRECEDENCE)` is honoured.
3. **Gateway `/internal/...` returning 401 instead of 404** (`GatewaySecurityIT.internalApisAreNotRoutedThroughTheGateway`). I expect 404 because global filters only run on matched routes; if your build shows 401, the security outcome is the same (not reachable) and the test just needs its expected status changed.
4. **Hibernate `validate`** on `Inventory`/`StockReservation`: if startup names a column type mismatch, compare against `V1__init_catalog_schema.sql`.
5. **`InventoryOptimisticLockIT`** uses a no-op lock bean via `@TestConfiguration`; it gets its own Spring context (slower, and starts after the shared containers).
6. **Docker 29+ vs Testcontainers**: same troubleshooting as Phase 1.

## What was built

- **common-security** (new shared module): JWT verification + servlet filter + 401/403 problem+json handlers, auto-configured. Catalog uses it; auth-service still has its own copy (see limitations).
- **catalog-service** (:8082)
  - Restaurant and menu CRUD. Public reads, writes only for the restaurant's owner or an ADMIN (404 if missing, 403 if not yours).
  - Pagination (`page`, `size` 1..50), filters (`cuisine`, `q`, `open`), sort (`name`, `rating`, `newest`, whitelisted).
  - Redis cache-aside for restaurant and menu reads, `X-Cache: HIT|MISS|BYPASS` header for debugging.
  - Internal inventory API under `/internal/inventory`: reserve (all-or-nothing, idempotent), release, commit, get stock.
- **Gateway**: route `/api/catalog/**`; public GETs for the list, one restaurant, one menu (strict UUID patterns, fails closed); no route to `/internal/**`.
- **Seed data**: `infra/seed/catalog-seed.sql` (idempotent). **Smoke test**: `scripts/smoke-phase2.sh`.

## How to run

```bash
cp .env.example .env     # set POSTGRES_PASSWORD, JWT_SECRET, INTERNAL_API_KEY
docker compose up -d postgres redis kafka
mvn clean install        # unit tests; use `mvn verify` to include the Docker-based ITs
set -a; source .env; set +a
mvn -pl auth-service spring-boot:run      # terminal 1
mvn -pl catalog-service spring-boot:run   # terminal 2
mvn -pl api-gateway spring-boot:run       # terminal 3
docker compose exec -T postgres psql -U quickbite -d catalog_db < infra/seed/catalog-seed.sql   # optional demo data
INTERNAL_API_KEY=$INTERNAL_API_KEY ./scripts/smoke-phase2.sh
```
Or everything in containers: `docker compose --profile apps up -d --build`.

## How to test

- `mvn test`: unit tests, no Docker (CacheService, InventoryService with a fake lock, Inventory domain, API-key filter, LIKE escaping, JWT verifier, PublicEndpoints).
- `mvn verify`: adds integration tests with real PostgreSQL and Redis (Testcontainers):
  `RedisDistributedLockIT`, `CatalogApiIT` (authorization matrix, validation, filters, paging), `CatalogCacheIT`,
  `InternalInventoryIT`, `InventoryConcurrencyIT`, `InventoryOptimisticLockIT`, and the gateway IT.

## Design decisions (and why)

| Decision | Why |
|---|---|
| Cache-aside, evict **after commit** | Evicting before commit lets a concurrent reader re-cache the old row. After commit, the stale window is only the few ms between commit and eviction. |
| Per-key load lock ("single flight") + double check | One DB load per hot key instead of hundreds after expiry (cache stampede). Waiters poll the cache; if the winner is slow they load for themselves, so no request blocks long. |
| Null marker with short TTL | Repeated lookups of non-existent ids (cache penetration) stop hitting the DB. Short TTL so a newly created id appears quickly. |
| TTL jitter ±10% | Entries created together do not expire together. |
| Redis down means BYPASS, not an error | The cache is an optimisation. Reads fall back to the DB. |
| Menu cache has **no stock** | Stock changes on every order; caching it would make the cache constantly wrong. Stock lives only behind the inventory API. |
| Lists are **not cached** | Too many key variations (filters, pages); invalidating them correctly is hard. Indexed DB queries are enough for now. |
| Lock **outside** the transaction (`TransactionTemplate`, service not `@Transactional`) | Lock must be released after commit. Otherwise a waiter can read old stock. No DB connection is held while waiting. |
| Sorted lock order (`lockAll`) | Two orders with items {A,B} in opposite order cannot deadlock. |
| Redis lock is only an optimisation; **optimistic locking (`@Version`) + CHECK constraints** guarantee correctness | A lease can expire while the holder is paused. `InventoryOptimisticLockIT` proves invariants hold with no lock at all. |
| Unique (order_id, item_id) | Reservation retries are idempotent; a concurrent duplicate is caught by the constraint and answered on retry. |
| `/internal/**` not routed + `X-Internal-Api-Key` (constant-time compare, fail closed) | Two independent layers; an empty key rejects everything. |
| Specifications for optional filters | Avoids PostgreSQL null-parameter typing problems in `(:p is null or ...)` queries. LIKE wildcards in user text are escaped. |
| Gateway public list is strict | A trailing slash or odd path is protected by default. |

## Interview talking points

- **"How do you stop overselling?"** Three layers: Redis lock per item (reduces contention), optimistic locking with retry (guarantees correctness), DB CHECK constraints (last line). Be ready to explain why a lock alone is not enough (lease expiry, GC pauses) and why Redlock does not change that.
- **Cache stampede vs penetration vs avalanche**: single-flight lock, null marker, TTL jitter. Each is one small piece of `CacheService`.
- **Cache invalidation**: why after-commit, and the remaining tiny stale window (accepted, bounded by TTL).
- **Idempotency**: reserve/release/commit can all be retried safely; that is what makes the later saga (Phase 3/4) safe.
- **Why the lock wraps the transaction, not the other way round.**
- **Testing concurrency**: `InventoryConcurrencyIT` (100 threads, exactly 10 succeed) and the no-lock variant that asserts invariants rather than exact counts.
- **Security layering**: gateway verifies JWT, service verifies again (defence in depth), internal API invisible from outside.

## Known limitations

- `auth-service` still has its own copy of the JWT code; migrating it to `common-security` is a small follow-up (left alone to avoid touching verified Phase 1 code blind).
- Single-node Redis lock: not safe across Redis failover. Acceptable because correctness does not depend on it.
- Small stale-cache window (between commit and eviction, and if Redis is down during eviction until TTL).
- Restaurant `ratingAvg` is stored but nothing updates it yet (review summarization / ratings come later).
- No stock-reservation expiry yet: an order that never completes keeps its stock until released. The saga timeout in Phase 4 will call `release`.
- Menu items cannot be deleted yet (only marked unavailable).
