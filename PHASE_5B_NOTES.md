# Phase 5b notes: Saga orchestrator

Second half of the roadmap's Phase 5 (see PHASE_5_NOTES.md for Resilience4j and the gateway). The order flow can now run in
two styles, chosen by one setting, and both stay available so they can be compared in an interview:

| | choreography (default) | orchestration |
|---|---|---|
| Who decides the next step | every service reacts to events | the order service's orchestrator sends commands |
| Setting | `SAGA_MODE=choreography` | `SAGA_MODE=orchestration` (**same value in order, catalog and payment service**) |
| Where the flow lives | spread over 3 services | one state machine: `SagaOrchestrator` |
| Cancel while the saga runs | race (late stock/payment not undone) | handled: compensation |
| A service never answers | order stays PENDING | timeout, compensation, order CANCELLED |

## Read this first: verification status

Same situation as before: no Maven Central and no Docker in the sandbox, so **none of the Spring/Kafka/JDBC code was compiled and no test was run**. Run `mvn verify` locally and send me any compile or test errors.

| Check | Result |
|---|---|
| All 295 Java files parse (JDK parser) | Done |
| All `pom.xml` / `.yml` (incl. `docker-compose.yml`) well-formed; `smoke-phase5b.sh` passes `bash -n` | Done |
| The 4 new command payloads and the "nothing charged" `PaymentRefunded` survive a real JSON round trip (plain JDK + Jackson, compiled and run) | Done |
| Compile against Spring / Kafka / Mockito / Testcontainers / Flyway | **Not verified** |
| 18 orchestrator unit tests, 7 catalog, 11 payment, 5 `common-events` | **Not run** |
| `OrchestratorDatabaseIT` (5): Flyway `V2`, `FOR UPDATE`, `ON CONFLICT`, outbox rows | **Not run** |
| Kafka wiring of orchestration mode (the conditional listeners, retry topics, scheduler) | **Not verified** (no Spring Boot test runs in orchestration mode, see decisions) |
| `smoke-phase5b.sh` against the running stack | **Not verified** |

### Spots most likely to need a fix on the first build

1. **Listener wiring in orchestration mode.** Start the three services with `SAGA_MODE=orchestration` and look for startup errors like "no such bean" or two listeners with the same id. Listener ids are unique per class (`order-orchestrator-listener`, `order-delivery-listener`, `catalog-command-listener`, `payment-command-listener`).
2. **`SagaOrchestratorTest` mocks:** it uses the same `PassThroughTx` trick as the other tests; if `executeWithoutResult` misbehaves, look there first.
3. **`OrchestratorDatabaseIT`** starts its own PostgreSQL container and runs Flyway by hand (`classpath:db/migration`). If Flyway complains about the schema, check `V1` + `V2` apply to an empty database.
4. **Timestamps:** `JdbcSagaRepository` writes `java.sql.Timestamp` into `TIMESTAMPTZ` columns. If PostgreSQL rejects a `null` deadline, pass `java.sql.Types.TIMESTAMP` explicitly.
5. **Shared retry topics** (pre-existing design, now also for `order.saga.command.v1`): see decisions.
6. Docker 29+ vs Testcontainers: see Phase 1 notes.

## How the orchestrator works

State machine (table `saga_instances`, Flyway `V2`):

```
OrderCreated      -> send ReserveStock                         STOCK_PENDING
StockReserved     -> send ChargePayment                        PAYMENT_PENDING
StockRejected     -> order REJECTED                            REJECTED
PaymentCompleted  -> order CONFIRMED                           COMPLETED
PaymentFailed     -> order CANCELLED, send ReleaseStock        RELEASE_PENDING -> (StockReleased) CANCELLED

Compensation when a payment may exist (customer cancelled, or a step timed out), REVERSE order of the steps:
  send RefundPayment -> REFUND_PENDING -> (PaymentRefunded) -> send ReleaseStock -> RELEASE_PENDING -> (StockReleased) -> CANCELLED
```

- **Commands** (`ReserveStock`, `ChargePayment`, `ReleaseStock`, `RefundPayment`) go to `order.saga.command.v1`, keyed by order id, through the **transactional outbox**. Replies are the events the participants already produced in choreography (`StockReserved`, `PaymentCompleted`, ...), so the participants' business logic was reused, not rewritten.
- **Every handler is one transaction:** dedupe mark + saga row locked with `SELECT ... FOR UPDATE` + order change + outgoing commands. An exception rolls it all back and the retry topics try again (for example when a reply overtakes the `OrderCreated` that starts the saga: "No saga yet" is thrown on purpose).
- **Customer cancel:** the orchestrator does not listen for it. On every reply it looks at the order: no longer `PENDING` means the customer cancelled, so instead of moving forward it compensates. Cancel stays allowed only for `PENDING` orders (unchanged).
- **Timeouts:** each waiting state has a deadline (`app.saga.step-timeout`, default 60 s). `SagaTimeoutScheduler` scans every 5 s and handles each overdue saga in its own transaction (re-checking under the row lock). Forward step times out: compensate (we cannot know whether the other service did its work; the commands are safe to repeat). Compensation step times out: send the command again; after `max-compensation-attempts` (5) the saga is `STUCK` and an error is logged.
- **Late replies:** a `StockReserved` that arrives after the saga was cancelled is answered with another `ReleaseStock`; a late `PaymentCompleted` with another `RefundPayment`. Nothing stays reserved or charged.
- **Participants always answer compensation commands.** `ReleaseStock` always ends in `StockReleased` (its reason says "nothing was reserved" when so). `RefundPayment` always ends in `PaymentRefunded` (`paymentId = null`, amount 0 when nothing was charged, and the order is remembered as cancelled so a `ChargePayment` still on its way does not charge later). Otherwise the orchestrator would wait for an answer that never comes.

### Race closed, with an example (the demo in `smoke-phase5b.sh`)
payment-service is down while an order is placed. Choreography: the order stays `PENDING` forever. Orchestration: after the timeout the order is `CANCELLED`, `RefundPayment` and the (still queued) `ChargePayment` wait in Kafka. When payment-service starts, it consumes them in order (same partition key): charges, refunds, replies; then the stock is released. Net effect: no money taken, no stock held.

## What changed in existing code
- `common-events`: 4 command payloads, 4 `EventTypes` constants.
- `catalog-service`: `StockSagaService` handles `ReserveStock` / `ReleaseStock` (the reserve logic was extracted into one private method used by both styles). `StockSagaListener` is now active only in choreography mode; `StockCommandListener` (orchestration) listens to the command topic and still to `OrderDelivered` for the stock commit.
- `payment-service`: `PaymentSagaService` handles `ChargePayment` / `RefundPayment` (the charge logic was extracted into `chargeAndAnswer`). `PaymentSagaListener` is choreography-only; `PaymentCommandListener` is the orchestration twin.
- `order-service`: new package `saga/orchestration` (state machine, JDBC repository, listeners, scheduler), `V2__saga_instances.sql`, `SagaProperties`, topic `order.saga.command.v1`. `OrderSagaListener` is choreography-only; `DeliveryEventListener` keeps the delivery events working in orchestration mode.
- `docker-compose.yml`: `SAGA_MODE` (all three services) and `SAGA_STEP_TIMEOUT` (order-service). `.env.example` documents both.

## How to run
```
mvn verify

# choreography (default)
docker compose --profile apps up -d --build
./scripts/smoke-phase4.sh

# orchestration (quick demo: 15 s step timeout)
SAGA_MODE=orchestration SAGA_STEP_TIMEOUT=PT15S docker compose --profile apps up -d --build
SAGA_MODE=orchestration SAGA_STEP_TIMEOUT=PT15S INTERNAL_API_KEY=<from .env> ./scripts/smoke-phase5b.sh
docker compose exec postgres psql -U quickbite -d orders_db -c "select order_id, state, attempts, deadline from saga_instances order by created_at desc limit 5"
```
Switch modes only when no order is in flight: orders started in one style and finished in the other are not handled.

## Tests
- `SagaOrchestratorTest` (18, no Spring, in-memory saga store, fake clock): start and duplicate start, happy path, charge command content, stock rejected, payment failed (release only, no refund), customer cancel during the stock step and during the payment step (**refund before release**), cancel then stock rejected, both timeouts, "not due" sagas untouched, compensation retried then `STUCK`, late `StockReserved` / `PaymentCompleted` re-compensated, replies in the wrong state ignored, redelivered event skipped, reply for an unknown saga throws.
- `OrchestratorDatabaseIT` (5, real PostgreSQL, no Spring context): migration, insert-once and field round trip, update, timed-out query, and the happy path through the real saga table and outbox.
- `StockSagaCommandsTest` (7) and `PaymentSagaCommandsTest` (11): the participants' command handling, including the "always answer" cases and the late-charge guard.
- `CommandEventsTest` (5, `common-events`).

## Decisions and trade-offs
- **Both modes kept, chosen by one property:** the default does not change, so everything from Phases 4/4b keeps working. Cost: listeners are duplicated per mode and the setting must match in three services (a mismatch means nobody reacts to anything; the symptom is orders staying `PENDING`).
- **Replies reuse the old events:** no second event vocabulary, participants changed little. Trade-off: in orchestration mode the participants still publish events that only the orchestrator reads.
- **The orchestrator starts from `OrderCreated` (its own event) instead of inside the order transaction:** `OrderService` and its tests stay untouched. Trade-off: the start is asynchronous (tiny delay), and the saga row is created by a consumer, not atomically with the order.
- **Order status is the source of truth for "customer cancelled":** no extra event handling, no `cancel_requested` flag that could drift.
- **State in a plain table with `FOR UPDATE`, not an event-sourced or framework saga:** easy to read and to query. A workflow engine (Temporal, Camunda) would add durable timers and visibility but is a big dependency.
- **Timeouts by polling a deadline column:** simple and restart-safe, accuracy is the poll interval (5 s).
- **Fire-and-resend, not exactly-once:** commands and replies are at-least-once; every handler is idempotent (dedupe table plus idempotent participants).
- **Shared retry topics:** `@RetryableTopic` names retry topics after the main topic, so catalog and payment share `order.saga.command.v1.retry-*`. Each ignores the other's command types and the dedupe table makes repeats harmless. A DLQ entry may be recorded under the other service's name (this already existed for `order.order.created.v1`).
- **No Spring Boot integration test in orchestration mode:** the other ITs share one database and one Kafka for the whole test run; a second context in orchestration mode would consume their orders and time them out. The wiring is covered by the smoke script instead. That is a known gap, listed above.

## Interview talking points
- Choreography vs orchestration: coupling, visibility, where the business flow lives, how failure and timeouts are handled, why you can still debug with `select * from saga_instances`.
- Compensation in reverse order and why every compensation must be idempotent and always answer.
- "Unknown whether the other side did it" after a timeout: compensate, and be ready for the late reply (re-compensate).
- Why a row lock on the saga and a dedupe table together give effectively-once effects from at-least-once delivery.
- The transactional outbox is what makes "update state and send command" atomic.
- What an orchestrator costs: a single point of logic (not of failure: it is stateless, state is in PostgreSQL), and more commands.

## Not done (planned)
- Delivery as part of the saga (it stays event-driven); cancel after `CONFIRMED`.
- An alert on `STUCK` sagas (observability phase), and a small admin endpoint to list sagas.
