# Phase 6 notes: notification-service

Phase 6 of the roadmap has three big parts, so it is split to stay reviewable:

- **Phase 6 (this one):** notification-service (pure event consumer, templates, simulated email and push, dedup, retry/DLQ, history endpoint) and its gateway route.
- **Phase 6b (next):** live tracking: courier location simulator, `delivery.location.updated` events, SSE endpoint with auth.
- **Phase 6c:** React frontend (login, browse, cart, checkout with idempotency key, order status with live tracking, history).

## Read this first: verification status

Same situation as before: no Maven Central and no Docker in the sandbox, so **none of the new Spring/Kafka/JDBC code was compiled and no test was run**. Run `mvn verify` locally and send me any compile or test errors.

| Check | Result |
|---|---|
| All 322 Java files parse (JDK parser); the new module's event/topic constants all exist | Done |
| All `pom.xml` / `.yml` (incl. `docker-compose.yml`, gateway routes) well-formed; `smoke-phase6.sh` passes `bash -n` | Done |
| Compile against Spring / Kafka / Mockito / Testcontainers | **Not verified** |
| 6 template tests, 10 service tests, 5 dispatcher tests (Mockito, no Spring) | **Not run** |
| `NotificationConsumerIT` (3, incl. duplicate delivery and retry topic), `NotificationApiIT` (6) | **Not run** |
| 2 new gateway tests for the `/api/notifications` route | **Not run** |
| `smoke-phase6.sh` against the running stack | **Not verified** |

### Spots most likely to need a fix on the first build
1. **`@Validated` on `NotificationController` with `@Min/@Max` request params:** expected to produce 400 through the existing `ConstraintViolationException` handler in `common-web`. If `size=51` returns 500 or 200, look there first (`NotificationApiIT.tooLargePageSizeIsRejected`).
2. **Outbox beans in a service that never publishes:** `common-messaging` still creates an `OutboxPublisher`; `app.outbox.enabled=false` keeps it idle and the service has no `outbox_events` table on purpose. If startup complains about that table, copy the table from another service's `V1` migration.
3. **Retry topic test timing:** `anEventThatArrivesBeforeOrderCreatedIsDeliveredAgainViaTheRetryTopic` waits up to 60 s for the 5 s retry topic.
4. Docker 29+ vs Testcontainers: see Phase 1 notes.

## What was built

`notification-service` (:8086, database `notification_db`, JDBC like payment/delivery):

```
Kafka (10 topics) -> NotificationListener -> NotificationService -> notifications (PENDING)
                                                                      |
                                       NotificationDispatcher (every second) -> EMAIL / PUSH channel -> SENT
GET /api/notifications  <- history of the signed-in user (via the gateway)
```

| Event | Message | Channels |
|---|---|---|
| OrderCreated | Order placed (also stores who the order belongs to) | push |
| OrderConfirmed | Order confirmed, with ETA | email, push |
| OrderRejected | Order could not be placed | email, push |
| OrderCancelled | Order cancelled, with reason | email, push |
| PaymentCompleted | Payment received | email |
| PaymentFailed | Payment failed | email, push |
| PaymentRefunded | Refund issued (not for "nothing was charged" refunds) | email |
| CourierAssigned | Courier assigned | push |
| OrderPickedUp | On the way | push |
| OrderDelivered | Delivered | email, push |

- **Pure consumer:** publishes nothing and calls no other service. The other events only carry an order id, so OrderCreated is used to remember who the order belongs to (`order_recipients`). If another event arrives first, the handler throws and the retry topic redelivers it 5 s later.
- **Exactly once, two layers:** (1) the event id goes into `processed_events` in the same transaction as the notifications, so a redelivered event does nothing; (2) each notification has a business key `orderId:KIND` that is unique per channel, so a *different* event saying the same thing (choreography can emit two `OrderCancelled`) does not message the customer twice.
- **Store first, send afterwards:** the listener only writes `PENDING` rows. `NotificationDispatcher` sends them (with `FOR UPDATE SKIP LOCKED`, so two instances never send the same row). A failing channel keeps the row `PENDING` until `max-attempts` (5), then `FAILED`. A crash between storing and sending loses nothing.
- **Channels are simulated** (`SimulatedEmailChannel`, `SimulatedPushChannel` write to the log). `NotificationChannel` is the interface a real provider would implement.
- **History endpoint:** `GET /api/notifications?page=0&size=20` (size 1..50), newest first, only the caller's own rows, `FAILED` rows hidden. Any signed-in role. Gateway route `/api/notifications/**` needs a token and has the circuit breaker + fallback from Phase 5.
- Same retry/DLQ setup as every consumer: retry topics 5 s and 30 s, then `.dlq`, poison messages go straight to the DLQ.

## How to run
```
mvn verify
docker compose --profile apps up -d --build
./scripts/smoke-phase6.sh
docker compose logs -f notification-service     # the simulated [EMAIL] / [PUSH] lines
```

## Decisions and trade-offs
- **Dispatcher instead of sending inside the listener:** sending is a side effect that cannot be rolled back. Doing it in the listener would repeat emails after a retry; doing it after commit risks losing them. Store-then-send is the same idea as the outbox, applied to a different "output". Cost: up to one dispatch interval (1 s) of delay.
- **Two dedupe layers:** the event-id table protects against redelivery; the business key protects against duplicate *meaning*. The business key means a customer never gets, say, two "Order confirmed" messages per channel for one order, which is the right product behaviour, but it also means a genuinely repeated kind is never re-sent (nothing in the current flow needs that).
- **Recipient learned from OrderCreated:** keeps the service decoupled (no call to order-service or auth). Trade-off: orders created before this service existed have no recipient, so their events are retried and end up in the DLQ.
- **No email address yet:** the system only knows user ids, so the simulated email logs the user id. A real email channel needs an address (a later change: carry it in `user.user.registered`).
- **At-least-once to the channel:** a crash right after a successful send but before `SENT` is written sends again. Real providers need an idempotency key for this.
- **No `UserRegistered` welcome message:** auth-service does not publish that event yet; the roadmap lists it for a later phase.
- **No Spring test for the dead-letter path in this module:** the listener uses the same `@RetryableTopic`/`@DltHandler` setup that `DlqIT` already covers in catalog-service.

## Interview talking points
- Why a notification service should be a pure consumer (loose coupling, can be down without affecting orders) and what it costs (it must keep its own copy of "who is this order for").
- Exactly-once *effects* from at-least-once delivery: dedupe table + business key + transaction.
- Why side effects are separated from event handling (store, then dispatch), and the remaining at-least-once gap.
- Fan-out: one event, several channels; per-channel status and retries.
- Out-of-order events across topics and why the retry topic is a good answer.

## Not done (planned)
- Live tracking and SSE: Phase 6b. Frontend: Phase 6c.
- Real email/push providers, user preferences (opt-out per channel), templates in files or a database.
