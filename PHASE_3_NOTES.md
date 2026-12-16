# Phase 3 notes: Order service, transactional outbox, idempotency, CQRS

## Read this first: verification status

Same situation as Phases 1 and 2: the sandbox cannot reach Maven Central and has no Docker, so **the order-service was
never compiled and none of its tests were run**. Only `common-events` was really compiled and tested (plain JDK with
the Jackson jars). Run `mvn verify` locally and send me any compile or test errors; I will fix them before Phase 4.

| Check | Result |
|---|---|
| `common-events` (EventJson + `EventJsonTest`, 12 tests) compiled and run with plain JDK + Jackson | Done, passes |
| All 192 Java files parse (JDK parser) | Done, 0 errors |
| Every `com.quickbite` import resolves; package names match folders | Done (the checker flags 5 imports of *nested* types such as `FakeCatalogServer.Item`; verified by hand they exist) |
| All `pom.xml` and `.yml` well-formed; all scripts pass `bash -n` | Done |
| Compile with Spring / Hibernate / Kafka / Mockito / RestAssured | **Not verified** |
| 99 order-service tests (unit + IT, counted by annotation) | **Not run** |
| Flyway `V1__init_orders_schema.sql` applies; Hibernate `validate` accepts the entities | **Not verified** |
| Outbox against real Postgres and real Kafka, incl. Kafka pause/unpause | **Not verified** |
| Gateway route `/api/orders/**`, new gateway tests | **Not verified** |
| Dockerfile, `docker compose --profile apps`, `smoke-phase3.sh` | **Not verified** |

### Spots most likely to need a fix on the first build

1. **Hibernate `validate` with `@ElementCollection`** (`order_items`, `order_status_history`): a column type or name mismatch against the migration would show at startup.
2. **Testcontainers Kafka**: I use `org.testcontainers.kafka.KafkaContainer("apache/kafka:3.8.1")`. If your Testcontainers version lacks that class, switch to `org.testcontainers.containers.KafkaContainer` with a Confluent image.
3. **`KafkaOutboxIT` pause/unpause** uses docker-java (`pauseContainerCmd`). If the API differs in your version, adjust or temporarily `@Disabled` that one test.
4. **Mockito generics** (ArgumentCaptor on generic types) and the `PassThroughTx` subclass of `TransactionTemplate` in `OrderServiceTest`.
5. **Gateway**: unrouted paths may answer 401 vs 404 (same as Phase 2 note); the new order tests expect routed behaviour.
6. **`OutboxIT`** starts its own Postgres and disables the poller/listener; if the context fails, check the `@TestConfiguration` `@Primary` sender bean.
7. **Docker 29+ vs Testcontainers**: see Phase 1 notes.

## What was built

- **common-events**: `OrderCreated`, `OrderConfirmed`, `OrderCancelled` payloads, `EventTypes`, and `EventJson` (one ObjectMapper for envelope <-> JSON).
- **order-service** (:8083, `com.quickbite.orders`)
  - `POST /api/orders` (CUSTOMER, `Idempotency-Key` required): prices the order from the catalog, stores it PENDING, writes an `OrderCreated` outbox row, all in one DB transaction.
  - `POST /api/orders/{id}/cancel`: owner may cancel only PENDING; writes `OrderCancelled`. Cancelling twice is harmless.
  - `GET /api/orders/{id}` and `GET /api/orders` (mine, paged): served from the **read model** (`order_view`).
  - Outbox publisher: polls unpublished rows, sends to Kafka, waits for the ack, marks published.
  - Projector: Kafka listener updates `order_view`, de-duplicated by `processed_events`.
- Gateway route `order-service`, docker-compose entry, Dockerfile, `scripts/smoke-phase3.sh`.

## How to run

```bash
docker compose up -d postgres redis kafka
set -a; source .env; set +a
mvn clean install
mvn -pl auth-service spring-boot:run      # each in its own terminal
mvn -pl catalog-service spring-boot:run
mvn -pl order-service spring-boot:run
mvn -pl api-gateway spring-boot:run
./scripts/smoke-phase3.sh
```

Tests: `mvn test` (unit, no Docker) and `mvn verify` (adds ITs; needs Docker).

## Design decisions

| Decision | Why | Trade-off |
|---|---|---|
| Transactional outbox instead of sending to Kafka inside the request | DB write and event cannot disagree (no dual-write) | Events are delayed by up to the poll interval (500 ms) |
| Poller uses `FOR UPDATE SKIP LOCKED`, marks published in the same tx | Several instances can run without double-sending | Strict ordering across instances is not guaranteed; at-least-once means consumers must de-duplicate |
| Idempotency key claimed with `INSERT ... ON CONFLICT DO NOTHING` inside the order transaction | Concurrent identical requests produce one order; losers wait, then replay | Key rows need a cleanup job (hourly, 48 h retention) |
| SHA-256 fingerprint of the request | Same key with a different body gives 422 instead of silently returning the wrong order | |
| Catalog call happens **before** the DB transaction | No DB connection is held while waiting on HTTP | Price is a snapshot; stock reservation arrives in Phase 4 |
| CQRS read model fed by Kafka | Demonstrates eventual consistency honestly | A GET right after POST may 404 for a moment |
| JSON stored as TEXT | Simple and portable | No JSON querying in SQL |
| Only HTTP timeouts now, no Resilience4j yet | Keeps this phase small | The roadmap says "Resilience4j timeout"; circuit breaker/retry/bulkhead come in the resilience phase |

## Interview talking points

- **Dual-write problem**: why "save to DB then publish" loses events on a crash, and how the outbox fixes it.
- **At-least-once + idempotent consumer** = effectively once. Show `processed_events`.
- **Idempotency keys**: race handling via the unique index, fingerprinting, replay of the stored response.
- **CQRS without overengineering**: same service, two tables, Kafka in between; what "eventually consistent" means for the API.
- **Why not hold a transaction open during an HTTP call.**
- **SKIP LOCKED** for multi-instance polling and what it costs in ordering.
- Producer settings: `acks=all`, idempotence, bounded timeouts so an outage fails fast instead of hanging requests.

## Known limitations

- A poison outbox row blocks the head of the queue; `attempts` and `last_error` make it visible. Handling comes later.
- Kafka's default error handler retries then skips a poison message; retry topics and a DLQ arrive in Phase 4.
- Only cancel changes order status so far; CONFIRMED/PICKED_UP/DELIVERED come with the saga in Phase 4+.
- An idempotent replay returns the response as it was at creation time (status PENDING), not the current status.
- auth-service still has its own JWT code (not yet moved to `common-security`).
- The optimistic-lock 409 handler is duplicated in catalog and order services.
