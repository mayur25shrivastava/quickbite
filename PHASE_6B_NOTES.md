# Phase 6b notes: live order tracking (SSE)

Goal: the customer watches the courier move on the way to the restaurant and then to the home, live, and sees status changes (assigned, picked up, delivered). Phase 6c (React frontend) will draw this on a map.

## Read this first: verification status

Same situation as before: no Maven Central and no Docker in the sandbox, so **none of the new Spring/Kafka/JDBC code was compiled and no test was run**. Run `mvn verify` locally and send me any compile or test errors.

| Check | Result |
|---|---|
| All 343 Java files parse (JDK parser); every event type / topic constant used exists | Done |
| All `pom.xml` / `.yml` (incl. `docker-compose.yml`, gateway routes) well-formed; `smoke-phase6b.sh` passes `bash -n` | Done |
| Compile against Spring / Kafka / Mockito / Testcontainers | **Not verified** |
| Unit tests: `RoutePlannerTest` (8), `LocationSimulatorTest` (7), `TrackingServiceTest` (5), `TrackingEventListenerTest` (6), `LocationUpdatedTest` (1) | **Not run** |
| `SseTrackingIT` (9: auth, ownership, snapshot, full stream life, delivered order, two watchers, leg limit, retention) | **Not run** |
| 2 new gateway tests for `/api/tracking/**` | **Not run** |
| `smoke-phase6b.sh` against the running stack (SSE through the gateway) | **Not verified** |

### Spots most likely to need a fix on the first build
1. **Security on the async dispatch of the stream.** An `SseEmitter` finishes with a second ("async") dispatch of the request; our JWT filter runs once per request, so that dispatch would look anonymous and Spring Security would try to answer 401 on an already-committed response. `SecurityConfig` therefore has `.dispatcherTypeMatchers(DispatcherType.ASYNC).permitAll()`. If a stream ends with `Unable to handle the Spring Security Exception because the response is already committed` in the log, look there.
2. **Random consumer group via SpEL:** `groupId = "tracking-#{T(java.util.UUID).randomUUID()}"` plus `properties = "auto.offset.reset=latest"` on `@KafkaListener`. If the context fails to start on this, replace the SpEL with a bean returning a UUID string.
3. **`SseTrackingIT` timing.** It waits for the tracking listener to get its partitions before it sends anything (the listener starts at the newest offset, so earlier events would be missed). If the test hangs there, check that `registry.getListenerContainer("tracking-listener")` is found.
4. **JSON of `Instant` in SSE data** relies on Spring Boot's default `ObjectMapper` (ISO strings). The tests only check plain substrings such as `"status":"ASSIGNED"`.

## What was built

```
LocationSimulator (every 3 s, per active delivery)
   -> location_pings row + outbox event LocationUpdated  (same transaction)
   -> Kafka delivery.location.updated.v1
Kafka (location, courier assigned, picked up, delivered)
   -> TrackingEventListener (random consumer group = every instance gets every event)
   -> TrackingHub (open SSE streams by order id) -> customer's browser
GET /api/tracking/orders/{id}           snapshot (JSON)
GET /api/tracking/orders/{id}/stream    SSE: "snapshot", then "location" / "status"; ends after DELIVERED
```

- **Shared contract:** `LocationUpdated(orderId, courierId, stage, lat, lng, progress, recordedAt)` in `common-events`, `EventTypes.LOCATION_UPDATED`; the topic constant already existed.
- **Courier simulator:** there is no courier app, so `LocationSimulator` plays the courier phone. Positions come from `RoutePlanner`, which derives courier start, restaurant and customer deterministically from the order id around a city centre (Indore, configurable). A courier needs `steps-per-leg` (10) pings to the restaurant, waits for `pickup`, needs 10 more to the customer, waits for `deliver`. A finished leg is not pinged again, so the table stays small. `SKIP LOCKED` on the active deliveries means several instances never move the same delivery in the same tick.
- **`location_pings` (Flyway V2):** last position for the snapshot and the per-leg counter. A scheduled cleanup (every 10 minutes) deletes rows older than `retention` (24 h).
- **SSE endpoint:** only the customer of the order may open it; for everyone else (other customer, courier, unknown order) the answer is 404, so order ids cannot be probed. The first event is always `snapshot`, so a client that reconnects is correct immediately. The stream is registered before the snapshot is read, so no update is lost between the two. A `keepalive` comment every 15 s keeps proxies from closing idle streams and removes dead connections. Streams time out after 30 min; the client reconnects.
- **Auth for the stream:** normal `Authorization: Bearer` header. The browser `EventSource` cannot send headers, so the frontend (6c) will use `fetch` streaming (e.g. `@microsoft/fetch-event-source`). Tokens in the URL were rejected because URLs end up in logs.
- **Gateway:** new route `/api/tracking/**` to delivery-service **without** the circuit-breaker filter, because the Phase 5 time limiter (10 s) would cut a stream meant to stay open for minutes. Token required (same global filter), rate limit applies at connect time.
- **Config:** `app.tracking.*` in `application.yml`; `TRACKING_SIMULATOR_ENABLED` (compose and `.env.example`); tests switch the simulator off and call `pingActiveDeliveries()` themselves.

## How to run
```
mvn verify
docker compose --profile apps up -d --build
./scripts/smoke-phase6b.sh
# by hand: curl -N -H "Authorization: Bearer $TOKEN" http://localhost:8080/api/tracking/orders/<orderId>/stream
```

## Decisions and trade-offs
- **SSE instead of WebSocket:** the traffic is one-way (server to browser), SSE is plain HTTP (works with the existing auth, gateway and load balancers), reconnects by itself and needs no extra protocol. A WebSocket would only pay off if the client had to send a lot back (chat). Cost: one connection per watcher, and no custom headers with `EventSource` (hence `fetch` streaming).
- **Every instance listens to Kafka itself (random group id)** instead of routing events to "the instance that holds the connection". Any instance can serve any customer without sticky sessions or a pub/sub layer. Cost: every instance reads all location events (fine here; at large scale partition by region or use Redis pub/sub per order).
- **Through Kafka even though the simulator is in the same service:** the same event would come from a real courier-location service, and other consumers (ETA, analytics) can use it. Cost: a small outbox/Kafka delay (about half a second).
- **No retry topics or DLQ for the tracking listener:** a lost location update is replaced by the next one and the snapshot repairs a reconnecting client. Unreadable messages are logged and skipped.
- **A position per ping in Postgres + outbox** is the simplest consistent design (ping and event commit together) but it is write-heavy for real traffic; a real system would keep only the latest position in Redis and sample the history.
- **404 before the delivery exists:** a stream opened right after the order was confirmed but before delivery-service has processed `OrderConfirmed` gets 404; the client retries. The frontend should treat 404 as "not yet".

## Interview talking points
- SSE vs WebSocket vs long polling, and why an `EventSource` cannot carry a JWT.
- Fan-out of events to many app instances (broadcast consumer group) vs sticky sessions.
- Why a long-lived stream must not go through a circuit breaker with a time limiter.
- Reconnect-safe streaming: snapshot first, then deltas; register before reading to avoid a gap.
- Keep-alives, idle timeouts and detecting dead connections.
- Bounded storage for high-volume telemetry (stop at arrival, retention job).

## Not done (planned)
- Real courier app posting positions (replace the simulator behind the same event).
- Nearest-courier assignment using the stored positions.
- Map rendering: Phase 6c. Streams per user limit (a malicious client could open many streams; the gateway rate limit only covers connects).
