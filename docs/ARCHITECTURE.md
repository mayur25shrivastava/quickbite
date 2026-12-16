# QuickBite architecture

QuickBite is a food-delivery platform built to show how a real backend is put together: independent services, each with its own
database, talking through Kafka events, with an AI layer that is allowed to help but never to decide anything that matters.

> **Honest status.** The React frontend is built and tested (79 tests pass). The Java services are written and statically
> checked but **have not been compiled or run yet** (the sandbox they were written in has no Maven Central or Docker). About 960 Java
> tests exist and have not been run. Nothing in this document is a measured result unless it says so. Section 10 lists what to run first.

## 1. The system at a glance

```mermaid
flowchart LR
  user([Customer, courier, admin]) --> fe[Frontend<br/>React on nginx] --> gw
  gw[API gateway :8080<br/>JWT check, rate limit,<br/>circuit breakers, CORS]

  gw --> auth[auth-service :8081<br/>auth_db]
  gw --> cat[catalog-service :8082<br/>catalog_db]
  gw --> ord[order-service :8083<br/>orders_db]
  gw --> del[delivery-service :8085<br/>delivery_db]
  gw --> noti[notification-service :8086<br/>notification_db]
  gw --> ai[ai-service :8087<br/>ai_db + pgvector]
  gw --> srch[search-service :8088<br/>search_db + pgvector]
  pay[payment-service :8084<br/>payment_db<br/>events only, no REST API]

  ord -. price lookup:<br/>retry, breaker, bulkhead .-> cat
  ai -. order status:<br/>caller's own token .-> ord

  kafka{{Kafka<br/>outbox, dedup, retry topics, DLQ}}
  ord & cat & pay & del & noti & ai & srch <--> kafka

  redis[(Redis<br/>cache, rate limits,<br/>stock lock, AI cache)]
  gw & cat & ai --- redis
```

Each service has its own database (named in the box) and never reads another service's tables. They either call each other's HTTP API (a few places, always with timeouts) or publish and
consume events. Every service that publishes events does so through a **transactional outbox**: the event is written in the same
database transaction as the change, and a poller sends it to Kafka afterwards, so a crash between "saved" and "sent" cannot lose an event.

| Service | Owns | Notable techniques |
|---|---|---|
| `api-gateway` | nothing (stateless) | JWT verified at the edge, `X-User-*` headers set by the gateway only, Redis Lua token bucket per user/IP, circuit breaker per route with a 503 problem fallback, correlation id |
| `auth-service` | users, refresh tokens | BCrypt, JWT access tokens, rotating refresh tokens with reuse detection |
| `catalog-service` | restaurants, menus, inventory | Redis cache-aside, stock reserve / release / commit that are idempotent, Redis lock plus optimistic locking, publishes `MenuChanged` |
| `order-service` | orders, saga state | `Idempotency-Key` (insert-on-conflict claim, SHA-256 body fingerprint), outbox, CQRS read model, Resilience4j around the catalog call, choreography or orchestration saga |
| `payment-service` | payments | mock gateway chosen by test token, breaker and bulkhead, refunds; no REST API |
| `delivery-service` | couriers, deliveries, location pings | courier assignment with `FOR UPDATE SKIP LOCKED`, location simulator, SSE live tracking |
| `notification-service` | notifications | pure consumer, exactly-once effect through de-duplication, simulated email and push |
| `search-service` | search index | PostgreSQL full-text plus pgvector merged by Reciprocal Rank Fusion |
| `ai-service` | knowledge chunks, reviews, tickets, eval runs, LLM ledger | RAG with citations, validated model output, deterministic policy around the model, evals |

## 2. Placing an order (saga by choreography)

No service coordinates the others: each reacts to the previous one's event and publishes its own. `SAGA_MODE=orchestration` swaps this
for a state machine in order-service that sends commands and waits for replies (same business result, different failure handling).

```mermaid
sequenceDiagram
  autonumber
  actor C as Customer
  participant GW as Gateway
  participant O as order-service
  participant K as Kafka
  participant CT as catalog-service
  participant P as payment-service
  participant D as delivery-service
  participant N as notification-service

  C->>GW: POST /api/orders (Idempotency-Key)
  GW->>O: verified request
  O->>CT: price and availability snapshot
  O->>O: order PENDING + outbox row (one transaction)
  O-->>C: 201 (the saga has not finished yet)
  O->>K: OrderCreated
  K->>CT: reserve stock
  alt not enough stock
    CT->>K: StockRejected
    K->>O: order REJECTED
  else reserved
    CT->>K: StockReserved
    K->>P: charge
    alt payment fails
      P->>K: PaymentFailed
      K->>CT: release stock
      K->>O: order CANCELLED
    else paid
      P->>K: PaymentCompleted
      K->>O: order CONFIRMED
      O->>K: OrderConfirmed
      K->>D: assign the courier idle longest
      D->>K: CourierAssigned, PickedUp, Delivered
      K->>CT: commit stock (on delivered)
    end
  end
  K->>N: every event above becomes a notification
  D-->>C: live position over SSE
```

What makes this safe to run for real:
- **At-least-once delivery, idempotent handling.** The outbox may send an event twice; every consumer records processed event ids in the
  same transaction as its effect, so a repeat changes nothing.
- **Retries without blocking.** A failing message goes to `<topic>.retry.5s`, then `<topic>.retry.30s`, then `<topic>.dlq` (dead letter) so one bad
  message cannot stall a partition. Unparseable messages are poison: dead-lettered at once and counted in a metric.
- **Compensation, not rollback.** There is no distributed transaction. A failed step triggers the opposite action of the earlier steps
  (refund, then release stock).
- **Read side lag is expected.** `GET /api/orders/{id}` reads a projection built from events, so it can briefly say "not found" after a
  201; the frontend retries and the load test treats 404 as acceptable for a moment.

## 3. The AI layer: help, but never decide

The rule applied everywhere: **the model suggests, plain code decides, and every model failure has a safe fallback.**

```mermaid
flowchart TD
  t[Ticket created] --> k[(Kafka)] --> tri[Triage: model suggests<br/>category, priority, confidence, reply]
  tri --> pol{TriagePolicy<br/>deterministic code}
  pol -->|fraud, safety or legal words| h1[Human, urgent]
  pol -->|customer asks for a person| h2[Human]
  pol -->|model down or invalid| h3[Human, word-list label]
  pol -->|confidence below 0.7| h4[Human]
  pol -->|risky category or high priority| h5[Human]
  pol -->|reply fails safety check| h6[Human]
  pol -->|low risk, confident, safe reply| a[Auto-reply]
```

| Feature | How it works | When the model is unavailable or wrong |
|---|---|---|
| Chatbot | question sanitised, order-status tool for the caller's own orders, retrieval over pgvector, cache, model answer with citations | extractive answer from the retrieved facts, marked `degraded` |
| Review analysis | `ReviewSubmitted` event, model returns JSON (sentiment, aspects) that is strictly validated and retried 3 times | word-list lexicon result, stored with source `RULES` |
| Ticket triage | as above; the model advises, the policy decides | hand-off to a human |
| Recommendations | code picks and scores candidates from the customer's history; the model only **re-orders** them and refers to dishes by candidate number, so it cannot invent a dish | deterministic order (`RULES`), or most popular (`POPULAR`) for new customers |
| Evals | stored test cases per suite (rag, triage, rerank) scored as passed / total, compared per prompt version | n/a |

Other guarantees: prompts are versioned rows (`prompt_templates`) and every model call is written to a ledger (`llm_calls`: purpose,
prompt version, tokens, cost, status); private answers (anything about a customer's order) are never cached; a customer asking about
someone else's order gets exactly the same answer as for an order that does not exist; model output is rendered as text in the UI,
never as HTML; the default provider is a deterministic mock, so tests and demos need no key and no network.

## 4. Data and consistency decisions

| Decision | Why | Cost |
|---|---|---|
| Database per service | independent schema changes, no hidden coupling | no joins across services; data is copied through events |
| Transactional outbox | no lost events, no dual-write bug | an extra table and a poller; duplicates are possible |
| Consumer de-duplication | at-least-once becomes exactly-once in effect | a `processed_events` insert per message |
| CQRS read model for orders | fast reads shaped for the UI | eventual consistency |
| Optimistic locking plus a Redis lock for stock | no overselling under concurrency | retries on conflict |
| JSON stored as `TEXT` for events | simple, readable, portable | no JSON queries in SQL (a known shortcut) |
| pgvector in the existing PostgreSQL | one less system to run; hybrid SQL plus vectors | not the fastest vector store at large scale |

## 5. Security

- **Edge verification.** The gateway validates the JWT, removes any `X-User-*` headers the client sent and sets its own. Services also
  verify the token (shared HS256 secret from the environment, at least 32 characters) so a service reached directly is not open.
- **No route to `/internal/**`.** Service-to-service APIs (inventory) need an `X-Internal-Api-Key` and have no gateway route.
- **Object-level authorisation everywhere:** orders, tickets, tracking and chat tools check the owner and answer 404 for others.
- **Refresh tokens** rotate; reusing an old one revokes the family.
- **Rate limits** at the gateway (per user, strict per IP on login) and in the AI service (chat per minute, tickets per hour).
- **Secrets only from environment variables** (`.env.example`, Kubernetes Secret created outside the repo); logs never print passwords.
- **Containers** run as non-root with a read-only filesystem and no capabilities in Kubernetes.

## 6. Resilience

| Failure | Behaviour |
|---|---|
| catalog down during an order | retry, then breaker opens, 503 with a problem body; bulkhead caps concurrent calls |
| payment gateway slow or failing | breaker and bulkhead; the Kafka retry topics do the retrying |
| Redis down | cache and rate limiter fail open (slower, not broken) |
| Kafka down | writes still succeed; events wait in the outbox |
| a poison message | dead-lettered with a metric; `scripts/dlq-inspect.sh` |
| the model is down | every AI feature falls back as in section 3 |
| a service instance dies | other instances continue; outbox claims use `SKIP LOCKED`, so no double sends |

## 7. Observability

Metrics (Micrometer to Prometheus; 11 alert rules), logs (JSON to Grafana Alloy to Loki), traces (OpenTelemetry to Jaeger) and three
Grafana dashboards (service health, business flow, logs). A trace continues **across Kafka**: the outbox stores the W3C `traceparent`
with the event and the publisher restores it, so one trace shows the HTTP request, the saga steps and the notification. Every log line
carries a correlation id that the gateway creates. Health probes and scrapes are kept out of traces.

## 8. Frontend

React 19, TypeScript (strict), Vite, Tailwind, React Router, TanStack Query. A fetch wrapper adds the token, refreshes once on a 401 and
turns `application/problem+json` into typed errors. Checkout reuses one `Idempotency-Key` until the cart changes, so a double click
cannot create two orders. Live tracking is SSE over `fetch` (the browser's `EventSource` cannot send an `Authorization` header). AI
widgets (chat, recommendations, review summary and form, support tickets) disappear or degrade quietly instead of blocking ordering.

## 9. Running it

| Mode | How |
|---|---|
| Local, everything in containers | `cp .env.example .env`, set secrets, `docker compose --profile apps up -d --build` |
| Local, plus observability | add `--profile observability` (Grafana :3000, Prometheus :9090, Jaeger :16686) |
| Kubernetes | `deploy/k8s/` (Kustomize), see its README for a kind walkthrough |
| Load tests | `loadtest/` (k6), rate limiter off |
| Smoke tests | `scripts/smoke-phase*.sh` against the gateway |

## 10. What is verified and what to run first

| Area | Status |
|---|---|
| Frontend: type check, build, 79 tests | verified |
| Kubernetes manifests: `kustomize build`, `kubeconform` (66 resources), consistency validator | verified |
| Observability configs, dashboards, alert rules | statically validated |
| k6 scripts | verified against a fake server only |
| Java: compile, 960 tests including 46 integration-test classes, Flyway migrations on real PostgreSQL | **not run** |
| Kafka flows, saga, outbox, retry and DLQ behaviour on a real broker | **not run** |
| Real model providers (OpenAI, Anthropic, Ollama) | **not run** (mock only) |
| Performance numbers | **none measured** |

Order of work after downloading: `mvn verify` (fix compile and test errors, expect some), `docker compose --profile apps up -d --build`,
the smoke scripts in phase order, the observability profile, then `loadtest/` and fill `loadtest/RESULTS.md`.

## 11. Known limits (and what a next version would do)

- No cancel after confirmation; courier chosen by idle time, not distance; delivery is simulated, there is no courier app.
- A dead-lettered order stays PENDING until the orchestration timeout (orchestration mode only).
- English-only word lists in the review and ticket fallbacks; nothing consumes `ai.ticket.triaged` yet; no reply threads on tickets.
- PostgreSQL and Kafka are single instances in the Kubernetes manifests; no Ingress, TLS or NetworkPolicies.
- Shared-secret HS256 JWT: fine for one team, a real platform would use asymmetric keys and a JWKS endpoint.
- Event payloads are JSON without a schema registry; a contract-testing or Avro/Protobuf step would be the next safeguard.
