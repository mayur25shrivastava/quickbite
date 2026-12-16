# ROADMAP: AI-Powered Food Delivery / Quick-Commerce Platform

Event-driven microservices portfolio project. Target: SDE interviews at product-based companies.
Working name: **QuickBite**.

---

## 0. How this roadmap is organised

1. Architecture (diagram, services, event catalog, data models)
2. Cross-cutting conventions
3. Verification strategy (what I can and cannot test in the build environment)
4. Phased plan (10 phases)
5. Trade-offs and decisions (interview material)
6. Open questions needing your confirmation

---

## 1. Final architecture

### 1.1 Service diagram

```mermaid
flowchart LR
    subgraph Client
        FE[React + Vite + TS<br/>React Query, Tailwind]
    end

    FE -->|HTTPS / SSE| GW[API Gateway<br/>Spring Cloud Gateway<br/>JWT check, token-bucket rate limit,<br/>circuit breaker]

    GW --> AUTH[Auth/User Service]
    GW --> CAT[Catalog/Restaurant Service]
    GW --> ORD[Order Service<br/>CQRS: command + query]
    GW --> DEL[Delivery/Tracking Service<br/>SSE / WebSocket]
    GW --> SRCH[Search Service]
    GW --> AI[AI Service<br/>isolated API]

    AUTH --- PGA[(Postgres: auth)]
    CAT --- PGC[(Postgres: catalog)]
    CAT --- REDIS[(Redis<br/>cache-aside + locks + rate limit)]
    ORD --- PGO[(Postgres: order<br/>write model + outbox + read model)]
    PAY[Payment Service<br/>mock gateway] --- PGP[(Postgres: payment)]
    DEL --- PGD[(Postgres: delivery)]
    NOTIF[Notification Service<br/>pure consumer] --- PGN[(Postgres: notification)]
    SRCH --- PGS[(Postgres + pgvector: search)]
    AI --- PGAI[(Postgres + pgvector: ai)]

    ORD <==> KAFKA{{Apache Kafka}}
    PAY <==> KAFKA
    CAT <==> KAFKA
    DEL <==> KAFKA
    NOTIF <== KAFKA
    SRCH <==> KAFKA
    AI <==> KAFKA

    AI -.->|LLMProvider interface| LLM[(Mock / OpenAI /<br/>Anthropic / Ollama)]

    subgraph Observability
        OTEL[OpenTelemetry Collector] --> JAEGER[Jaeger]
        PROM[Prometheus] --> GRAF[Grafana]
        LOKI[Loki + Promtail] --> GRAF
    end
```

Rules of the architecture:
- **Database per service.** No cross-service SQL, no shared tables.
- **Sync (REST) only for queries and user-facing requests through the gateway; state changes between services flow as Kafka events.**
- **The AI service is a normal service with its own DB and API.** Other services never import LLM code. They call its REST API or exchange events with it.
- **Notification is a pure event consumer.** It exposes no business API (only health/metrics, plus a small read endpoint for a user's notification history).

### 1.2 Services and responsibilities

| Service | Responsibility | Store | Key concepts |
|---|---|---|---|
| api-gateway | Routing, JWT validation, rate limiting, circuit breaker, CORS | Redis (rate-limit buckets) | Token bucket, Resilience4j, correlation ID |
| auth-service | Register/login, JWT + refresh tokens, roles (CUSTOMER, RESTAURANT_OWNER, COURIER, ADMIN) | PG `auth` | Spring Security, BCrypt, token rotation |
| catalog-service | Restaurants, menus, items, inventory/stock | PG `catalog`, Redis | Cache-aside, distributed lock for stock, outbox |
| order-service | Cart/checkout, order lifecycle, saga (choreography then orchestration), CQRS read model | PG `orders` | Outbox, idempotency keys, saga, CQRS |
| payment-service | Mock payment gateway, charge/refund | PG `payment` | Idempotent consumer, compensating refund |
| delivery-service | Courier assignment, tracking, live location push | PG `delivery`, Redis (optional) | SSE/WebSocket, state machine |
| notification-service | Email/push/SMS (simulated), per-user history | PG `notification` | Pure consumer, DLQ, dedup |
| search-service | Full-text + semantic restaurant/dish search | PG `search` + pgvector | Event-sourced index, hybrid search |
| ai-service | RAG chatbot, embeddings, recommendations, review summarisation, triage | PG `ai` + pgvector, Redis | Provider abstraction, caching, cost tracking, prompt versioning, evals |

### 1.3 Event catalog

Conventions:
- Topic naming: `<domain>.<entity>.<event>.v1` (for example `order.order.created.v1`).
- Envelope (JSON, versioned; Schema Registry optional, see trade-offs):

```json
{
  "eventId": "uuid",
  "eventType": "OrderCreated",
  "version": 1,
  "occurredAt": "2026-01-01T10:00:00Z",
  "correlationId": "uuid",
  "causationId": "uuid",
  "aggregateId": "orderId",
  "producer": "order-service",
  "payload": { }
}
```

- Partition key = aggregate id (orderId, restaurantId, ...) to preserve per-aggregate ordering.
- Retry/DLQ: each consumer topic gets `<topic>.retry.5s`, `<topic>.retry.30s`, `<topic>.dlq` (non-blocking retry topics, so one poison message does not stall a partition).

| Topic | Key | Producer | Consumers | Payload (summary) |
|---|---|---|---|---|
| `order.order.created.v1` | orderId | order | catalog (reserve stock), payment, search? no | orderId, customerId, restaurantId, items[{itemId, qty, unitPrice}], totalAmount, currency, deliveryAddress |
| `catalog.stock.reserved.v1` | orderId | catalog | order (choreography) / orchestrator | orderId, reservations[{itemId, qty}] |
| `catalog.stock.rejected.v1` | orderId | catalog | order | orderId, reason, unavailableItems[] |
| `catalog.stock.released.v1` | orderId | catalog | order | orderId, reason (compensation) |
| `payment.payment.completed.v1` | orderId | payment | order, notification | orderId, paymentId, amount, method |
| `payment.payment.failed.v1` | orderId | payment | order | orderId, reason |
| `payment.payment.refunded.v1` | orderId | payment | order, notification | orderId, paymentId, amount |
| `order.order.confirmed.v1` | orderId | order | delivery, notification, ai (order status RAG) | orderId, customerId, restaurantId, eta |
| `order.order.cancelled.v1` | orderId | order | catalog (release stock), payment (refund), notification | orderId, reason, cancelledAt |
| `delivery.courier.assigned.v1` | orderId | delivery | order, notification | orderId, courierId, eta |
| `delivery.location.updated.v1` | orderId | delivery | (SSE push, optionally notification) | orderId, lat, lng, ts |
| `delivery.order.pickedup.v1` | orderId | delivery | order, notification | orderId, courierId |
| `delivery.order.delivered.v1` | orderId | delivery | order, notification, ai (review prompt) | orderId, deliveredAt |
| `order.saga.command.v1` (orchestration phase) | orderId | order (orchestrator) | catalog, payment, delivery | commandType (ReserveStock, ChargePayment, ReleaseStock, RefundPayment, AssignCourier), orderId, data |
| `order.saga.reply.v1` (orchestration phase) | orderId | catalog, payment, delivery | order (orchestrator) | commandType, status (SUCCESS/FAILURE), data |
| `catalog.menu.changed.v1` | restaurantId | catalog | search, ai (RAG re-index) | restaurantId, itemId, changeType, snapshot |
| `review.review.submitted.v1` | reviewId | order or ai (review API) | ai | reviewId, orderId, restaurantId, rating, text |
| `ai.review.analyzed.v1` | restaurantId | ai | catalog/search (aggregate rating, summary) | reviewId, sentiment, aspects[], summary |
| `support.ticket.created.v1` | ticketId | ai (support API) | ai (triage) | ticketId, userId, orderId?, text |
| `ai.ticket.triaged.v1` | ticketId | ai | notification, ai | ticketId, category, priority, autoReply?, handoff (bool) |
| `user.user.registered.v1` | userId | auth | notification, ai (profile seed) | userId, email, roles |

(Table rows are the target set; exact payload schemas are written as JSON Schema / Java records in the `common-events` module in Phase 3.)

### 1.4 Data model per service

**auth** (`auth_db`)
- `users(id uuid PK, email unique, password_hash, status, created_at)`
- `roles(id, name)` and `user_roles(user_id, role_id)`
- `refresh_tokens(id, user_id FK, token_hash, expires_at, revoked, replaced_by)`
- `outbox_events(...)` (for `UserRegistered`)

**catalog** (`catalog_db`)
- `restaurants(id, owner_id, name, cuisine, address, lat, lng, is_open, rating_avg, rating_count, version)`
- `menu_items(id, restaurant_id FK, name, description, price, category, is_available, version)`
- `inventory(item_id PK/FK, available_qty, reserved_qty, version)`
- `stock_reservations(id, order_id, item_id, qty, status[RESERVED|RELEASED|COMMITTED], created_at)`, unique `(order_id, item_id)` for idempotency
- `outbox_events`, `processed_events(event_id PK)`

**orders** (`orders_db`)
- Write side: `orders(id, customer_id, restaurant_id, status, total_amount, currency, idempotency_key unique per customer, version, created_at)`, `order_items(order_id, item_id, name_snapshot, qty, unit_price)`
- Saga: `saga_instances(order_id PK, state, step, payload jsonb, updated_at)` (orchestration phase), `order_status_history(order_id, status, ts, reason)`
- Read side (CQRS): `order_view(order_id PK, customer_id, restaurant_name, status, total, items jsonb, timeline jsonb, eta, updated_at)`, built by projecting events (same DB, separate schema/tables in v1; split-able later)
- `outbox_events`, `processed_events`, `idempotency_keys(key, request_hash, response_snapshot, created_at)`

**payment** (`payment_db`)
- `payments(id, order_id unique, amount, currency, status[PENDING|COMPLETED|FAILED|REFUNDED], provider_ref, failure_reason, created_at)`
- `refunds(id, payment_id, amount, status)`
- `outbox_events`, `processed_events`

**delivery** (`delivery_db`)
- `couriers(id, name, status[AVAILABLE|BUSY|OFFLINE], lat, lng)`
- `deliveries(id, order_id unique, courier_id, status[ASSIGNED|PICKED_UP|DELIVERED|FAILED], eta, created_at)`
- `location_pings(id, delivery_id, lat, lng, ts)` (bounded retention)
- `outbox_events`, `processed_events`

**notification** (`notification_db`)
- `notifications(id, user_id, type, channel, title, body, status, created_at)`
- `processed_events(event_id PK)` (consumer dedup), `dead_letters` view or table for inspected DLQ messages

**search** (`search_db`, pgvector)
- `search_documents(id, doc_type[RESTAURANT|DISH], ref_id, title, body, tsv tsvector, embedding vector(N), updated_at)`
- `processed_events`

**ai** (`ai_db`, pgvector)
- `kb_chunks(id, source_type[MENU|POLICY|ORDER_STATUS], source_ref, content, embedding vector(N), metadata jsonb)`
- `prompt_templates(id, name, version, template, active, created_at)`
- `llm_calls(id, feature, provider, model, prompt_version, input_tokens, output_tokens, cost_usd, latency_ms, cache_hit, status, created_at)`
- `reviews_analysis(review_id PK, restaurant_id, sentiment, aspects jsonb, summary)`; `restaurant_review_summary(restaurant_id, summary, updated_at)`
- `support_tickets(id, user_id, order_id, text, category, priority, status[OPEN|AUTO_REPLIED|HANDED_OFF|CLOSED], auto_reply)`
- `eval_cases(id, feature, input, expected, ...)` and `eval_runs(id, prompt_version, score, details jsonb, created_at)`
- `user_order_history_snapshot(user_id, item_id, count, last_ordered_at)` (fed by events, for recommendations)
- `processed_events`

---

## 2. Cross-cutting conventions (apply to every service)

- Packages: `com.quickbite.<service>.{api, application, domain, infrastructure, config}`; DTOs as Java records; Bean Validation on inputs.
- Global `@RestControllerAdvice` returning RFC 7807 `ProblemDetail`.
- Logging: SLF4J, JSON logs in docker profile, `correlationId` + `traceId` in MDC.
- Config via env vars; `.env.example` committed; no secrets in the repo. Profiles: `local`, `docker`, `test`.
- Flyway migrations per service.
- Shared libs kept minimal: `common-events` (envelope + event records) and `common-web` (error handling, correlation filter). No shared domain code.
- Build: Maven multi-module monorepo, Java 21, one Dockerfile per service (multi-stage).
- Frontend: Vite + TS strict, React Query, Tailwind, Vitest + React Testing Library.

---

## 3. Verification strategy (honest about the environment)

The build environment is a Linux sandbox that may not have Docker or a Docker daemon, and its network access may be limited to package registries. I will check this at the start of Phase 1 and tell you exactly what I find. Plan by capability:

| Need | Preferred | Substitute if Docker unavailable | What I could NOT verify (you check locally) |
|---|---|---|---|
| Postgres | Testcontainers | H2 in PostgreSQL mode for basic JPA tests, or an embedded Postgres binary if installable | pgvector queries, Postgres-specific SQL, Flyway on real PG |
| Kafka | Testcontainers Kafka | `spring-kafka-test` EmbeddedKafka (runs in-JVM, no Docker) | Behaviour on a real multi-broker cluster, Docker Compose wiring |
| Redis | Testcontainers Redis | Embedded/fake Redis or mocks | Real Redis lock timing, Lua rate-limit script under load |
| Full stack | `docker compose up` + smoke script | Start services as plain JVM processes with embedded deps where possible | Compose files, Dockerfiles, networking, Grafana/Jaeger/Prometheus UIs |
| k6 | Run against local stack | May run against JVM processes if k6 installable | Final load numbers; I will give the script and the way to run it, and report only numbers I actually measured |
| Kubernetes | minikube | Not available: `kubectl --dry-run`/schema validation (kubeconform) only | Actual deployment on minikube |

Every phase ends with a **"Verified / Not verified"** table in `PHASE_N_NOTES.md` and in my message to you. I will paste real test summaries (tests run / failed / skipped). Nothing is reported as working unless I ran it.

Test approach per layer: unit (JUnit 5 + Mockito), slice/integration (Testcontainers or embedded), contract-ish API tests (REST Assured), event-flow tests (produce an event, await the effect with Awaitility), frontend (Vitest/RTL), load (k6).

---

## 4. Phased plan

Each phase is small enough to complete and verify, and leaves the system runnable.

### Phase 1: Foundation, Auth, Gateway

**Goals:** Monorepo skeleton, shared conventions, local infra, authentication, and the entry point.

**Deliverables**
- Maven parent POM + modules: `common-web`, `common-events` (envelope only), `api-gateway`, `auth-service`.
- `docker-compose.yml` with Postgres (one instance, one DB per service created by init script), Redis, Kafka (KRaft). `.env.example`.
- auth-service: register, login, refresh (rotating refresh tokens), `/me`; BCrypt; JWT (access 15 min); roles; Flyway.
- gateway: routes to auth, JWT validation filter (public vs protected paths), correlation-ID filter, CORS.
- Global exception handling, validation, structured logging.
- `ROADMAP.md`, README skeleton, `PHASE_1_NOTES.md`.

**Concepts:** Database per service, stateless JWT auth, API gateway pattern, 12-factor config.

**Acceptance criteria**
- Register, login, call a protected endpoint via the gateway with a token: 200. Without or with an expired token: 401. Wrong role: 403.
- Refresh token rotation: reusing an old refresh token is rejected.
- Passwords never logged or returned.

**Proving tests**
- Unit: `JwtServiceTest` (issue/validate/expire/tamper), `AuthServiceTest` (duplicate email, bad password).
- Integration: `AuthControllerIT` (REST Assured + Testcontainers PG, or H2 fallback) covering register → login → me → refresh → reuse-rejected.
- `GatewaySecurityIT`: protected route needs a valid JWT; public routes open.
- Smoke script `scripts/smoke-phase1.sh`.

### Phase 2: Catalog, Redis cache-aside, inventory with distributed lock

**Goals:** Restaurant/menu domain and safe stock handling.

**Deliverables**
- catalog-service: CRUD for restaurants/menu items (owner-only writes), public reads, pagination, filters.
- Redis cache-aside for restaurant and menu reads with TTL, invalidation on write, and protection against cache stampede (per-key lock / single-flight) and a null-cache for missing keys.
- Inventory API (internal): reserve/release/commit stock using a **Redis distributed lock** (Redisson or `SET NX PX` + Lua unlock) around a DB transaction with optimistic locking (`@Version`) as the safety net.
- Seed data script.

**Concepts:** Cache-aside, stampede protection, distributed lock (and why it is not enough alone: fencing/optimistic locking), optimistic concurrency.

**Acceptance criteria**
- Second read of a restaurant is served from Redis (verified by hit counter/metric).
- Update invalidates the cache; the next read returns fresh data.
- 100 concurrent reservations on an item with stock 10 → exactly 10 succeed, never negative stock.
- Lock expiry mid-operation does not corrupt stock (optimistic-lock test).

**Proving tests**
- Unit: cache service, reservation logic.
- Integration: `InventoryConcurrencyIT` (100 threads, stock 10), `CatalogCacheIT` (hit/miss/invalidate), authorization tests (only owner edits).
- Smoke: create restaurant via gateway, read twice, check cache metric.

### Phase 3: Order service, Outbox, idempotency, CQRS

**Goals:** Reliable order creation and event publishing, plus separated read model.

**Deliverables**
- order-service command side: `POST /orders` with `Idempotency-Key` header, order state machine (`PENDING → ...`), Bean Validation, price snapshot from catalog (sync call via REST client with Resilience4j timeout).
- **Transactional Outbox:** order row + outbox row in the same transaction; a poller (scheduled, `FOR UPDATE SKIP LOCKED`) publishes to Kafka, marks sent. At-least-once delivery.
- `common-events` completed: envelope, event records, JSON (de)serialisation, topic constants.
- CQRS query side: projection of order events into `order_view`; `GET /orders/{id}`, `GET /orders?mine` served from the read model.
- Consumer deduplication helper (`processed_events`) in `common-web` or per service.

**Concepts:** Dual-write problem, outbox, at-least-once + idempotency, idempotency keys, CQRS, eventual consistency in reads.

**Acceptance criteria**
- Same `Idempotency-Key` twice → one order, same response; same key with a different body → 422.
- If Kafka is down when an order is created, the order is still saved and the event is delivered once Kafka is back.
- Killing the poller mid-batch never loses an event; duplicates are tolerated downstream.
- Read model reflects the order within a bounded time after the write.

**Proving tests**
- Unit: state machine transitions, idempotency logic.
- Integration: `OutboxIT` (Kafka down then up → event arrives; crash simulation), `IdempotencyIT`, `OrderProjectionIT`, REST Assured end-to-end.

### Phase 4: Payment, Delivery (basic), Saga by choreography, retry topics and DLQ

**Goals:** First full distributed business flow, with failure handling.

**Deliverables**
- payment-service with a pluggable **mock gateway** (configurable success/failure/latency/timeouts by test card number); idempotent consumer on `OrderCreated`/stock events.
- catalog consumes order events to reserve stock; emits `StockReserved`/`StockRejected`.
- **Choreography saga:** `OrderCreated → StockReserved → PaymentCompleted → OrderConfirmed`; failures trigger compensation: payment failed → `StockReleased` + order `CANCELLED`; stock rejected → order `REJECTED`.
- delivery-service (basic): consumes `OrderConfirmed`, assigns a courier (simple nearest-available), emits `CourierAssigned`, with REST endpoints to advance state (picked up, delivered).
- **Retry topics + DLQ** via Spring Kafka `@RetryableTopic` (or manual) with backoff; poison-message handling; DLQ inspection endpoint/script.
- Consumer deduplication applied everywhere.

**Concepts:** Saga (choreography), compensating transactions, at-least-once + idempotent consumers, non-blocking retries, DLQ, eventual consistency.

**Acceptance criteria**
- Happy path reaches `CONFIRMED` then `ASSIGNED` automatically.
- Payment failure releases the reserved stock and cancels the order; stock returns to the original value.
- Redelivering the same event twice changes nothing (dedup test).
- A poison message ends in the DLQ after N retries without blocking other messages on the partition.

**Proving tests**
- Unit: payment mock behaviour, saga step handlers.
- Integration (Embedded Kafka or Testcontainers): `SagaHappyPathIT`, `SagaPaymentFailureCompensationIT`, `SagaStockRejectedIT`, `DuplicateEventIT`, `DlqIT`.
- Smoke: end-to-end shell script placing an order via the gateway and polling status.

### Phase 5: Saga orchestration, Resilience4j, gateway rate limiting

**Goals:** Move orders to an orchestrated saga and harden synchronous paths.

**Deliverables**
- **Orchestrator** in order-service: `saga_instances` state machine sending commands on `order.saga.command.v1` and handling replies; timeouts for stuck steps; compensation ordering; the choreography path kept behind a feature flag so both can be demoed and compared.
- Resilience4j: circuit breaker, retry with exponential backoff + jitter, time limiter, **bulkhead** (semaphore/thread-pool) on the catalog price lookup and on payment calls; fallbacks.
- Gateway **token-bucket rate limiting** (Redis-backed, custom Lua or Spring's `RequestRateLimiter`), per user/IP, returning 429 with `Retry-After`; gateway circuit breaker with fallback response.

**Concepts:** Orchestration vs choreography trade-offs, saga timeout and recovery, circuit breaker states, bulkhead isolation, backpressure, rate limiting algorithms.

**Acceptance criteria**
- Orchestrated happy path and each failure path (stock, payment, delivery) end in the correct state with correct compensations.
- A stuck step times out and compensates.
- With the catalog down, the circuit opens after the threshold, fast-fails, then half-opens and recovers.
- Burst above the bucket size gets 429s; steady rate below the refill rate is never throttled.

**Proving tests**
- Unit: orchestrator state transitions (table-driven).
- Integration: `OrchestratedSagaIT` (all paths + timeout), `CircuitBreakerIT`, `BulkheadIT`, `RateLimitIT` (gateway).

### Phase 6: Notification, live tracking, frontend core

**Goals:** User-visible flow end to end.

**Deliverables**
- notification-service: pure consumer of order/payment/delivery events; templates; simulated email/push channels; dedup; retry/DLQ; history endpoint.
- delivery-service live tracking: courier location simulator, `delivery.location.updated` events, **SSE** endpoint for customers (WebSocket variant documented as an alternative; chosen one explained in trade-offs). Auth on the stream.
- Frontend (React + Vite + TS + Tailwind + React Query): login/register, browse restaurants/menu, cart, checkout (with idempotency key), order status page with live tracking, order history.

**Concepts:** Pure event consumers, fan-out, SSE vs WebSocket, optimistic UI/React Query caching, idempotent checkout from the client.

**Acceptance criteria**
- Placing an order produces the right notifications exactly once, even with event redelivery.
- Order page updates live as status/location events arrive.
- Frontend works end to end against the running stack (or against the mocked API in tests).

**Proving tests**
- Unit/integration: `NotificationConsumerIT` (including duplicate delivery), `SseTrackingIT`.
- Frontend: Vitest/RTL for cart, checkout, order status; MSW for API mocks.
- Smoke: scripted flow from frontend API client or curl.

### Phase 7: Observability

**Goals:** Make the system debuggable like a production system.

**Deliverables**
- OpenTelemetry (Java agent or Micrometer Tracing + OTLP) → collector → **Jaeger**; trace propagation across HTTP and **Kafka headers** so one order is one trace.
- Micrometer metrics → **Prometheus** → **Grafana** dashboards (HTTP latency/RPS/errors, JVM, Kafka consumer lag, outbox backlog, saga outcomes, cache hit ratio, circuit-breaker state, rate-limit rejections).
- Centralised logs: JSON logs → Promtail → **Loki** in Grafana, searchable by `traceId`/`correlationId`.
- Alert rule examples (Prometheus): high error rate, DLQ growth, consumer lag.

**Concepts:** Three pillars of observability, context propagation through async messaging, RED/USE metrics, SLIs.

**Acceptance criteria**
- A single order produces one trace spanning gateway → order → catalog → payment → delivery with Kafka hops visible.
- Dashboards render with real data; a log line can be jumped to from its trace ID.
- A forced failure shows up in metrics and logs.

**Proving tests**
- Automated: `TracePropagationIT` (in-memory span exporter asserts parent/child across Kafka), metrics endpoint tests (`/actuator/prometheus` contains expected series), log-format test (traceId present).
- Manual checklist (UIs cannot be fully verified in the sandbox if Docker is absent): documented in notes.

### Phase 8: AI service core: provider abstraction, RAG chatbot, semantic search

**Goals:** An isolated AI service that runs with no API key.

**Deliverables**
- ai-service with `LlmProvider` and `EmbeddingProvider` interfaces on top of Spring AI where it helps; implementations: **Mock** (deterministic, hash-based embeddings, canned/templated completions) as default, plus OpenAI, Anthropic, Ollama selected by env vars (`AI_PROVIDER=mock|openai|anthropic|ollama`). Real providers compile and are unit-tested with mocked HTTP; live use is verified by you locally.
- Cross-cutting AI plumbing: prompt templates stored with **versions**, response cache (Redis, keyed by prompt version + normalised input), **token/cost tracking** into `llm_calls`, timeout + retry + fallback (to cached answer or a safe canned reply), per-user limits.
- Ingestion: consume `catalog.menu.changed` and policy docs → chunk → embed → `kb_chunks` (pgvector).
- **RAG chatbot** `POST /ai/chat`: retrieve top-k (menus, policies) + **order status via a tool call to order-service read API** (user-scoped), build prompt, answer with citations.
- search-service: consume catalog events, index restaurants/dishes; **hybrid search** (Postgres full-text + pgvector similarity, simple score fusion); `GET /search?q=`.

**Concepts:** RAG pipeline, chunking, embeddings, vector indexes (HNSW/IVFFlat), hybrid retrieval, prompt versioning, caching, cost control, graceful degradation, prompt-injection basics (tool outputs are data, user scoping on order lookups).

**Acceptance criteria**
- Whole service starts and passes tests with `AI_PROVIDER=mock` and no network.
- Menu update → search/RAG index updates.
- Chatbot answers "is the margherita vegetarian?" from indexed menu data and cites the source; asking about someone else's order is refused.
- Provider failure triggers fallback, not a 500; cache hit shows zero token cost.

**Proving tests**
- Unit: chunker, prompt rendering, provider selection, cost calculator, cache keying.
- Integration: `RagChatIT`, `SemanticSearchIT` (pgvector via Testcontainers; if unavailable, vector similarity verified with a pure-Java fallback and flagged NOT verified on pgvector), `ProviderFallbackIT`, `OrderStatusToolAuthIT`.

### Phase 9: Async AI features and evaluation

**Goals:** Event-driven GenAI features and a quality harness.

**Deliverables**
- **Review summarisation + sentiment** via Kafka: `ReviewSubmitted` → analysis (sentiment, aspects, summary) → `ai.review.analyzed` → rolling restaurant summary; batch-friendly, idempotent, with retry/DLQ.
- **Recommendations:** candidate generation from order-history events (item frequency, co-occurrence) + **LLM rerank** with a strict JSON output schema and validation; fall back to candidates-only order if the LLM fails.
- **Support triage:** ticket in → classify (category/priority) → auto-reply for low-risk categories → **human handoff** when confidence is low, sensitive, or the user asks; handoff state and event.
- **Evaluation set:** a small versioned dataset (`eval_cases`) + runner (CLI/endpoint) scoring RAG answers, triage accuracy, and recommendation sanity per prompt version; results stored in `eval_runs`; comparing two prompt versions.

**Concepts:** Async ML pipelines over Kafka, structured LLM output + validation, rerank pattern, human-in-the-loop, offline evaluation, regression-testing prompts.

**Acceptance criteria**
- Posting reviews produces analysis events and an updated summary; duplicates do not double-count.
- Malformed LLM output is rejected and retried or falls back, never stored.
- Triage routes refund-fraud/sensitive tickets to handoff.
- Eval runner outputs scores per prompt version; a deliberately worse prompt scores lower (mock provider supports this deterministically).

**Proving tests**
- Unit: JSON-schema validation of LLM output, rerank fallback, triage rules.
- Integration: `ReviewPipelineIT`, `TriageHandoffIT`, `RecommendationIT`, `EvalRunnerTest`.

### Phase 10: Frontend completion, Kubernetes, load tests, final docs

**Goals:** Polish, deploy artifacts, and interview-ready packaging.

**Deliverables**
- Frontend: chatbot widget, semantic search bar, recommendations row, review submit and summary display, support ticket UI, AI cost/eval admin page (simple).
- **Kubernetes manifests** (Kustomize or plain YAML): deployments, services, config maps, secrets templates, probes, HPA examples, Ingress; validated with kubeconform/`kubectl --dry-run` here; minikube run is for you.
- **k6** scripts: browse, search, checkout (idempotent), mixed scenario; thresholds on p95 and error rate. Results table (throughput, p95, error rate) from runs I actually perform, with the exact environment described.
- Final docs: architecture README with diagrams, trade-offs write-up, **demo script**, **resume bullets**, troubleshooting guide.
- Hardening pass: dependency/CVE scan, `.env.example` review, secret scan.

**Acceptance criteria**
- One command (`docker compose up` / documented script) brings the full stack up; demo script runs end to end.
- Manifests pass validation; k6 thresholds documented with real numbers.
- README lets a stranger run and understand the project in 15 minutes.

**Proving tests:** Frontend Vitest suites, a full-stack smoke/e2e script, k6 runs, manifest validation.

---

## 5. Key trade-offs and decisions (interview talking points)

| Decision | Choice | Why / alternatives |
|---|---|---|
| Kafka vs RabbitMQ | **Kafka** | Durable replayable log, partition ordering by key, consumer groups, high throughput, and the event history helps rebuild read models and AI indexes. RabbitMQ is simpler and better for task queues and complex routing, but has no replay and weaker ordering at scale. |
| Choreography vs orchestration | **Both, in sequence** | Choreography is decoupled and simple for 3 steps, but the flow is implicit and hard to debug. The order flow has compensation, timeouts and 4+ steps, so orchestration gives one place for state, timeouts, and visibility. Cost: orchestrator coupling and a central component to keep correct. |
| Outbox vs direct publish / 2PC | **Outbox with polling publisher** | Avoids the dual-write problem without distributed transactions. Alternative: CDC (Debezium) gives lower latency but adds infrastructure. Polling is simpler to run and explain. |
| Delivery guarantee | **At-least-once + idempotent consumers** | Exactly-once end to end is not achievable across systems; dedup via `processed_events` and idempotency keys gives effectively-once effects. |
| Retry strategy | **Non-blocking retry topics + DLQ** | Blocking retries stall a partition. Retry topics preserve throughput at the cost of ordering for retried messages. |
| CQRS scope | **Orders only, same DB, separate tables first** | Demonstrates the pattern without operating two databases. Read model is eventually consistent; UI handles it. Can split to its own store later. |
| Event schema | **Versioned JSON envelope in a shared `common-events` module** | Avro + Schema Registry is stronger for compatibility enforcement, but heavier. Chosen for simplicity; versioning in topic name and `version` field. Documented migration path. |
| Distributed lock for stock | **Redis lock + optimistic locking** | A lock alone can expire mid-operation; DB version check is the correctness guarantee, lock reduces contention. Alternative: pure `SELECT ... FOR UPDATE` (simpler, and often enough). |
| SSE vs WebSocket for tracking | **SSE** | One-way server push, works over plain HTTP, auto-reconnect, simpler through gateways. WebSocket only needed for bidirectional traffic. |
| Rate limiting algorithm | **Token bucket in Redis** | Allows bursts while enforcing average rate; atomic Lua script. Alternatives: fixed window (boundary burst problem), sliding window (more memory). |
| Database per service | **Yes** | Independent evolution and failure isolation, at the cost of no joins and eventual consistency; data is composed via events/APIs. |
| AI isolation | **Separate service with a provider interface** | Contains latency/cost/failure of LLM calls, lets you swap providers, and keeps the rest of the platform deterministic and testable. |
| Vector store | **pgvector** | One fewer system; fine for this scale. A dedicated vector DB wins at very large scale or advanced filtering. |
| Spring AI vs own abstraction | **Own thin `LlmProvider` interface, using Spring AI underneath where useful** | Keeps tests and the mock provider simple and prevents framework lock-in. |
| Observability stack | **OTel + Jaeger + Prometheus + Grafana + Loki** | Vendor-neutral instrumentation; Loki is lighter than ELK for a portfolio project. |
| Modular monolith vs microservices | **Microservices (deliberately)** | For a real product of this size a modular monolith would often be better; this project uses microservices to demonstrate the patterns. Be ready to say this in interviews. |

---

## 6. Open questions for you (answer or I will use the default)

1. **Repo layout:** Maven multi-module monorepo (default) vs separate repos per service.
2. **Event schemas:** JSON envelope with versioned topics (default) vs Avro + Schema Registry.
3. **Delivery tracking transport:** SSE (default) vs WebSocket.
4. **Package prefix / project name:** `com.quickbite` and "QuickBite" (default).
5. **Build tool:** Maven (default) vs Gradle.
6. **Environment check:** I will probe Docker/network availability at the start of Phase 1 and report; no action needed from you.
7. **Frontend timing:** Core UI in Phase 6, AI UI in Phase 10 (default). Say so if you want the UI earlier.

---

*Status: awaiting your approval. No code has been written.*
