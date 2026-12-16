# Phase 4 notes: Order saga (choreography), payment service, retry topics and DLQ

Scope note: the roadmap's Phase 4 also contains the delivery service. To keep the phase reviewable it is **split**:
this zip is Phase 4 (stock, payment, order saga steps, retry topics, DLQ). The delivery service (courier assignment,
pickup/delivery endpoints, order states ASSIGNED/PICKED_UP/DELIVERED) comes next as **Phase 4b**.

## Read this first: verification status

Same situation as before: no Maven Central and no Docker in the sandbox, so **none of the Spring code was compiled and
no test was run**. Run `mvn verify` locally and send me any compile or test errors.

| Check | Result |
|---|---|
| New event payloads (`StockReserved/Rejected`, `PaymentCompleted`, ... and `OrderCreated.paymentMethod`) compiled with plain JDK + Jackson and round-tripped (also: an old event without `paymentMethod` still parses) | Done, passes |
| All 235 Java files parse (JDK parser) | Done, 0 errors |
| Every `com.quickbite` import resolves; package names match folders; no class used without its import (for the moved messaging classes) | Done, 0 problems |
| All `pom.xml` / `.yml` files well-formed; `docker-compose.yml` parses; all scripts pass `bash -n` | Done |
| Compile with Spring / Kafka / Mockito / Testcontainers | **Not verified** |
| 3 common-messaging + 15 catalog + 24 payment + 13 order-service tests added in this phase | **Not run** |
| `@RetryableTopic` really creates `.retry-5000`, `.retry-30000`, `.dlq` and the DLQ test passes | **Not verified** |
| Flyway `V2` (catalog) and `V1` (payment) apply | **Not verified** |
| Full saga across three running services (`smoke-phase4.sh`) | **Not verified** |

The roadmap names `SagaHappyPathIT`, `SagaPaymentFailureCompensationIT`, `SagaStockRejectedIT`. A single-service
integration test cannot run three services, so each service tests **its own saga step** against real Kafka and
PostgreSQL (`StockSagaIT`, `PaymentSagaIT`, `OrderSagaIT`, `DlqIT`), and the cross-service flow is covered by
`scripts/smoke-phase4.sh` against the running stack. A true multi-service test belongs in the final phase (compose-based).

### Spots most likely to need a fix on the first build

1. **Order-service now uses `common-messaging`**: its own outbox classes were deleted and imports rewritten. If a test still references an old class, change the import to `com.quickbite.common.messaging`.
2. **`@RetryableTopic` + `@KafkaListener` attributes** (`retryTopicSuffix`, `TopicSuffixingStrategy.SUFFIX_WITH_DELAY_VALUE`, `@Backoff` from spring-retry). If the compiler rejects an attribute for your Spring Kafka version, check the annotation in `RetrySettings` javadoc.
3. **Auto-configuration of `common-messaging`**: needs `TransactionTemplate`, `JdbcTemplate`, `KafkaTemplate<String,String>` and `MeterRegistry` beans. A "no bean of type" error at startup points here.
4. **`OutboxIT` / `KafkaOutboxIT` in order-service** now use the shared `OutboxPublisher`; the `@Primary` sender override should still win over the auto-configured one.
5. **`DlqIT`** waits up to 60 s for a poison message to reach `order.order.created.v1.dlq`.
6. **Catalog ITs now start a Kafka container too** (one more container per test JVM, slower start).
7. **`PaymentSagaIT.stockReservedArrivingFirst...`** takes about 5 to 10 s on purpose (first retry topic delay).
8. Docker 29+ vs Testcontainers: see Phase 1 notes.

## What was built

- **common-events**: `OrderRejected`, `StockReserved/Rejected/Released`, `PaymentCompleted/Failed/Refunded`; `OrderCreated` has a new `paymentMethod` (a TOKEN, never a card number).
- **common-messaging** (new shared module, auto-configured): transactional outbox (writer, poller, Kafka sender), `ProcessedEvents` (consumer dedup), `EventParsing` + `PoisonMessageException`, `DeadLetterRecorder` (log + `dlq.messages` metric), `RetrySettings` (one retry policy for all consumers).
- **catalog-service**: consumes `OrderCreated` (reserve stock, answer `StockReserved` or `StockRejected`) and `OrderCancelled` (release stock, answer `StockReleased`). `InsufficientStockException` lets the saga tell "no stock" (reject) from "being updated concurrently" (retry).
- **payment-service** (:8084, no REST API, own database `payment_db`): remembers the amount from `OrderCreated`, charges on `StockReserved` through a **mock gateway**, answers `PaymentCompleted` / `PaymentFailed`, refunds on `OrderCancelled`.
- **order-service**: `PlaceOrderRequest.paymentMethod` (optional token). Reacts to `StockRejected` (REJECTED), `PaymentFailed` (CANCELLED, which triggers stock release), `PaymentCompleted` (CONFIRMED, with an ETA of now+30 min). New event `OrderRejected` projected into the read model.
- **Retry topics + DLQ** on every listener: attempt 1, retry after 5 s, retry after 30 s, then `<topic>.dlq`. Unparseable messages skip the retries.
- `docker-compose.yml` (payment-service; catalog now gets Kafka), `payment-service/Dockerfile`, `scripts/smoke-phase4.sh`, `scripts/dlq-inspect.sh`.

### The saga

```
POST /api/orders  --> order PENDING  --OrderCreated-->
   catalog:  reserve stock  --StockReserved-->  payment: charge  --PaymentCompleted--> order CONFIRMED (--OrderConfirmed-->)
   catalog:  no stock       --StockRejected-->  order REJECTED   (--OrderRejected-->)
   payment:  declined       --PaymentFailed-->  order CANCELLED  --OrderCancelled--> catalog releases stock (--StockReleased-->)
   customer cancels a PENDING order --OrderCancelled--> catalog releases stock, payment refunds if already paid
```

Mock gateway test tokens (`paymentMethod` in the order request): `tok_success` (default), `tok_declined`,
`tok_insufficient`, `tok_slow` (delay), `tok_flaky` (fails once with a temporary error, then works: shows retry topics),
`tok_timeout` (always a temporary error: shows retries ending in the DLQ).

## How to run

```bash
docker compose up -d postgres redis kafka
set -a; source .env; set +a
mvn clean install
# one terminal each: auth-service, catalog-service, order-service, payment-service, api-gateway
mvn -pl payment-service spring-boot:run
INTERNAL_API_KEY=<from .env> ./scripts/smoke-phase4.sh
./scripts/dlq-inspect.sh            # after placing an order with "paymentMethod":"tok_timeout" and waiting ~40 s
```

Everything in containers: `docker compose --profile apps up -d --build`. Tests: `mvn test`, `mvn verify` (needs Docker).

## Design decisions

| Decision | Why | Trade-off |
|---|---|---|
| Choreography, no coordinator | Each service only knows its own events; simple, decoupled | The flow is spread over 4 services; races (below) are hard to reason about. Phase 5 moves to orchestration to compare |
| Shared `common-messaging` module | Outbox and dedup would otherwise be copied three times | A shared library couples services' release cycle; it contains plumbing only, no domain code |
| Payment learns the amount from `OrderCreated`, charges on `StockReserved` | `StockReserved` stays catalog-only data | The two events can arrive in either order, so a too-early `StockReserved` throws and is retried after 5 s |
| Gateway call outside the DB transaction, idempotent per order id | No connection held during a slow call; a crash only repeats an idempotent call | The mock keeps answers in memory (a real provider does it server side) |
| Dedup mark + business change + outbox event in ONE transaction | Redelivery never produces a second effect | A "read-only already processed?" pre-check exists only as a shortcut |
| Non-blocking retry topics (`@RetryableTopic`) | A failing message does not stall its partition | Per-order ordering is not kept for retried messages (the handlers are state-checking, so this is tolerated) |
| Poison messages bypass retries | Retrying garbage is pointless | Parsing errors are the only "fatal" class; every other failure is retried |
| Payment token, not card number, in the order request and events | Card data must never travel through events/logs | Test tokens are a mock-only convention |
| Mock gateway token `tok_timeout` | Reproducible DLQ demo | An order stays PENDING after dead-lettering (see limitations) |

## Interview talking points

- **Saga vs distributed transaction**: no 2PC across services; local transactions plus compensating actions (release stock, refund).
- **Choreography trade-offs** and why Phase 5 adds orchestration.
- **At-least-once + idempotent consumers**: three layers: dedup table, state checks ("only PENDING orders change"), idempotent downstream operations (reservation per order, payment per order id).
- **Non-blocking retries and DLQ**: why in-place retries stall a partition; retry topic delays; what ends up in the DLQ and how to inspect it.
- **Out-of-order events across topics** (StockReserved before OrderCreated) handled with retry instead of ordering assumptions.
- **Compensation design**: `OrderCancelled` is the single "undo" signal for both user cancels and payment failures.
- **Why not call the payment gateway inside a DB transaction.**

## Known limitations (deliberate, mostly fixed by orchestration in Phase 5)

- **Race: cancel vs in-flight saga.** If the customer cancels while stock/payment events are in flight: a payment that completes afterwards is refunded (order service re-announces the cancellation); a *stock reservation that arrives after the cancellation* is NOT released (leak until reservation expiry or Phase 5).
- **Dead-lettered messages leave the order stuck** (for example PENDING after `tok_timeout`). There is no automatic recovery or alert rule yet, only the `dlq.messages` metric and the inspect script.
- A second `OrderCancelled` (re-announcement) makes the catalog emit `StockReleased` again (harmless duplicate event).
- No timeout for a saga that never completes (Phase 5).
- The mock gateway remembers answers in memory only.
- Delivery is not part of this zip (Phase 4b). The order never leaves CONFIRMED yet.
- Order-service still stores JSON as TEXT; auth-service still has its own JWT code (not on `common-security`); the optimistic-lock 409 handler is duplicated in catalog and order service.
- DLQ inspection is a script, not a REST endpoint.
