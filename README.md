# QuickBite

An AI-powered food delivery / quick-commerce platform built as an **event-driven microservices** portfolio project
(Java 21, Spring Boot 3, Kafka, PostgreSQL, Redis, React). The full design (architecture diagram, event catalog,
data models, 10-phase plan and trade-offs) is in [ROADMAP.md](ROADMAP.md).

> **Status: all 10 phases written. The React frontend is built and tested for real (79 tests pass); the Kubernetes manifests are
> validated with kustomize and kubeconform. The Java services are written and statically checked but have NOT been compiled or run yet
> (the sandbox had no Maven Central or Docker): run `mvn verify` first and expect to fix some errors.**
>
> Start here: [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) (diagrams and decisions), [docs/DEMO_SCRIPT.md](docs/DEMO_SCRIPT.md),
> [docs/RESUME_AND_INTERVIEW.md](docs/RESUME_AND_INTERVIEW.md), [deploy/k8s/README.md](deploy/k8s/README.md), [loadtest/README.md](loadtest/README.md).
> Each `PHASE_N_NOTES.md` says exactly what was and was not verified in that phase.

## What exists so far

| Module | What it does |
|---|---|
| `common-events` | Event envelope and Kafka topic names shared by all services (no domain logic) |
| `common-web` | Shared servlet plumbing: RFC 7807 error responses, correlation-id filter (auto-configured) |
| `common-security` | Shared JWT verification filter and 401/403 handlers for servlet services (auto-configured) |
| `catalog-service` (:8082) | Restaurants and menus (owner-only writes, public reads), Redis cache-aside, internal inventory API with Redis lock + optimistic locking |
| `common-messaging` | Shared Kafka plumbing: transactional outbox, consumer dedup, retry/DLQ helpers (auto-configured) |
| `search-service` (:8088) | Hybrid dish search: PostgreSQL full-text + pgvector merged by reciprocal rank fusion; index fed by `catalog.menu.changed` events; public `GET /api/search` |
| `ai-service` (:8087) | RAG chatbot with citations (pgvector), versioned prompts, Redis cache, token/cost ledger, fallback, user-scoped order-status tool; mock provider by default |
| `notification-service` (:8086) | Pure event consumer: turns order, payment and delivery events into notifications (simulated email and push), exactly once; history endpoint |
| `delivery-service` (:8085) | Assigns a courier to confirmed orders; courier API to go online, pick up and deliver |
| `payment-service` (:8084) | Pays orders through a mock gateway (test tokens), refunds on cancellation; event-driven, no REST API |
| `order-service` (:8083) | Place/cancel orders with idempotency keys, transactional outbox, CQRS read model, saga steps (CONFIRMED / REJECTED / CANCELLED) |
| `auth-service` (:8081) | Register, login, JWT access tokens, rotating refresh tokens with reuse detection, roles |
| `api-gateway` (:8080) | Single entry point: routing, JWT verification at the edge, correlation ids, CORS |
| `frontend` (:5173) | React + Vite + TypeScript + Tailwind + React Query single-page app: sign in, browse, cart, idempotent checkout, order status with live tracking, notifications, AI chat, recommendations, reviews, support tickets |
| `infra/` | Prometheus (+ alert rules), Loki, Grafana Alloy, Grafana dashboards, OpenTelemetry Collector, Jaeger, started with `docker compose --profile observability up -d` |
| `docker-compose.yml` | PostgreSQL (one database per service, pgvector image), Redis, Kafka (KRaft), and with profiles the services and the observability stack |
| `deploy/k8s/`, `loadtest/` | Kustomize manifests (base and local overlay) and k6 load tests |

```
Client ──► api-gateway :8080 ──► auth-service :8081 ──► PostgreSQL (auth_db)
              │                ├──► catalog-service :8082 ──► PostgreSQL (catalog_db) + Redis
              │                └──► order-service :8083 ──► PostgreSQL (orders_db) ──outbox──► Kafka ──► read model
              │
              └── Kafka saga (no coordinator):  OrderCreated ► catalog (reserve stock) ► payment (charge) ► order (CONFIRMED)
                  failures compensate: stock rejected ► REJECTED;  payment failed ► CANCELLED + stock released
                  then: OrderConfirmed ► delivery (assign courier) ► picked up ► delivered ► catalog commits stock
                  every consumer: dedup + retry topics (5 s, 30 s) + dead-letter topic
              │ verifies the JWT, strips/sets X-User-* headers, adds X-Correlation-Id
```

## Prerequisites

- Java 21 and Maven 3.9+
- Docker (for the infrastructure containers and for the auth integration tests)
- bash + curl (for the smoke script)

## Quick start

```bash
# 1. Configuration
cp .env.example .env
#    edit .env: set POSTGRES_PASSWORD and a JWT_SECRET of 32+ characters (openssl rand -base64 48)

# 2. Infrastructure
docker compose up -d postgres redis kafka

# 3. Build everything (runs the unit tests; add -DskipTests to skip them)
mvn clean install

# 4. Run the services (two terminals). The services read environment variables, not the .env file itself,
#    so load it first:
set -a; source .env; set +a
mvn -pl auth-service spring-boot:run
mvn -pl catalog-service spring-boot:run
mvn -pl order-service spring-boot:run
mvn -pl payment-service spring-boot:run
mvn -pl delivery-service spring-boot:run
mvn -pl api-gateway  spring-boot:run

# 5. Smoke tests through the gateway
./scripts/smoke-phase1.sh
INTERNAL_API_KEY=<value from .env> ./scripts/smoke-phase2.sh
./scripts/smoke-phase3.sh
INTERNAL_API_KEY=<value from .env> ./scripts/smoke-phase4.sh
./scripts/dlq-inspect.sh        # list dead-letter topics
INTERNAL_API_KEY=<value from .env> ./scripts/smoke-phase4b.sh
```

Or run everything in containers: `docker compose --profile apps up -d --build`.

## Try it by hand

```bash
curl -X POST localhost:8080/api/auth/register -H 'Content-Type: application/json' \
     -d '{"email":"me@example.com","password":"Password123"}'

curl -X POST localhost:8080/api/auth/login -H 'Content-Type: application/json' \
     -d '{"email":"me@example.com","password":"Password123"}'

curl localhost:8080/api/auth/me -H "Authorization: Bearer <accessToken>"
```

## API (Phase 1)

| Method | Path | Auth | Notes |
|---|---|---|---|
| POST | `/api/auth/register` | public | `role` optional: CUSTOMER (default), RESTAURANT_OWNER, COURIER. ADMIN is rejected. |
| POST | `/api/auth/login` | public | Returns `accessToken` (15 min) and `refreshToken` (7 days) |
| POST | `/api/auth/refresh` | public | Rotates the refresh token. Each token works once. |
| GET | `/api/auth/me` | any valid token | Current user |
| GET | `/api/auth/admin/ping` | ADMIN role | Proves role-based authorization |

## API (Phase 2, catalog)

| Method | Path | Auth | Notes |
|---|---|---|---|
| GET | `/api/catalog/restaurants` | public | `cuisine`, `q`, `open`, `page`, `size` (1..50), `sort` (name, rating, newest) |
| GET | `/api/catalog/restaurants/{id}` | public | cached; `X-Cache: HIT/MISS/BYPASS` |
| POST | `/api/catalog/restaurants` | RESTAURANT_OWNER or ADMIN | |
| PUT | `/api/catalog/restaurants/{id}` | that restaurant's owner or ADMIN | |
| GET | `/api/catalog/restaurants/{id}/menu` | public | cached; contains no stock numbers |
| POST | `/api/catalog/restaurants/{id}/menu-items` | owner or ADMIN | `initialStock` optional |
| PUT | `/api/catalog/menu-items/{itemId}` | owner or ADMIN | |
| PUT | `/api/catalog/menu-items/{itemId}/stock` | owner or ADMIN | sets available quantity |
| POST | `/internal/inventory/reservations` | `X-Internal-Api-Key`, **not routed by the gateway** | reserve all items of an order, all or nothing, idempotent |
| POST | `/internal/inventory/reservations/{orderId}/release` `/commit` | same | idempotent |
| GET | `/internal/inventory/items/{itemId}` | same | stock of one item |

Errors are always RFC 7807 `application/problem+json`, and every response carries an `X-Correlation-Id` header.

## API (Phase 3, orders)

| Method | Path | Auth | Notes |
|---|---|---|---|
| POST | `/api/orders` | CUSTOMER | `Idempotency-Key` header required; optional `paymentMethod` test token (`tok_success`, `tok_declined`, `tok_flaky`, ...); 201, replay adds `Idempotent-Replayed: true`; same key + different body = 422 |
| POST | `/api/orders/{id}/cancel` | order owner (CUSTOMER) | only PENDING orders; idempotent |
| GET | `/api/orders/{id}` | owner or ADMIN | read model, eventually consistent (may 404 briefly after POST) |
| GET | `/api/orders` | any valid token | my orders, `page`, `size` (1..50) |

## Resilience and rate limiting (Phase 5)
- order -> catalog: retry (exponential backoff + jitter), circuit breaker, bulkhead; open breaker answers 503.
- payment -> provider: circuit breaker + bulkhead; retries come from the Kafka retry topics.
- Gateway: Redis token-bucket rate limit (per user / IP, strict on `/api/auth/**`, 429 + `Retry-After`, fails open) and per-route circuit breaker with a 503 fallback. Details: `PHASE_5_NOTES.md`; try it with `scripts/smoke-phase5.sh`.

## Live tracking (Phase 6b)
`GET /api/tracking/orders/{id}/stream` (token required, only the order's customer) is a Server-Sent Events stream: a `snapshot`, then `location` and `status` events until delivery. delivery-service simulates the courier's phone; every instance feeds its own streams from Kafka. Details: `PHASE_6B_NOTES.md`; try it with `scripts/smoke-phase6b.sh`.

## Notifications (Phase 6)
`notification-service` consumes order, payment and delivery events, stores one notification per channel (deduplicated by event id and by order + kind) and a dispatcher hands them to simulated email/push channels. `GET /api/notifications` (token required) returns the caller's history. Details: `PHASE_6_NOTES.md`; try it with `scripts/smoke-phase6.sh`.

## Saga styles (Phase 5b)
`SAGA_MODE=choreography` (default) or `orchestration` (same value in order, catalog and payment service). With orchestration the order service sends commands (`ReserveStock`, `ChargePayment`, `ReleaseStock`, `RefundPayment`), keeps each order's saga in `saga_instances`, times out silent steps and compensates in reverse order. Details: `PHASE_5B_NOTES.md`; try it with `scripts/smoke-phase5b.sh`.

## API (Phase 4b, couriers; role COURIER)

| Method | Path | Notes |
|---|---|---|
| PUT | `/api/delivery/couriers/me` | `{name, available}`: register, go online/offline; going online may give an order at once |
| GET | `/api/delivery/couriers/me/current` | current delivery or 204 |
| POST | `/api/delivery/orders/{orderId}/pickup` | assigned courier only; idempotent |
| POST | `/api/delivery/orders/{orderId}/deliver` | after pickup (else 409); idempotent; frees the courier |

## Frontend (Phase 6c)
```bash
cd frontend
npm install
npm test                 # 57 tests (Vitest + React Testing Library + MSW)
npm run dev              # http://localhost:5173, talks to the gateway on :8080 (VITE_API_URL)
npm run mock             # optional: a fake gateway on :8080, so the UI works without the Java services
```
Details, structure and trade-offs: `PHASE_6C_NOTES.md` and `frontend/README.md`.

## Observability (Phase 7)
```bash
docker compose --profile apps --profile observability up -d --build
./scripts/smoke-phase7.sh
```
Grafana http://localhost:3000 (3 dashboards under QuickBite), Prometheus http://localhost:9090 (targets, 11 alert rules),
logs searchable by correlation id in Loki. Every service exposes `/actuator/prometheus`. Details: `PHASE_7_NOTES.md`.

### Tracing (Phase 7b)
One order = one trace across gateway, order, catalog, payment, delivery and notification, including the hop through the
transactional outbox and Kafka. Jaeger http://localhost:16686; `./scripts/smoke-phase7b.sh` checks it. Services in containers
without the observability profile: set `TRACING_SAMPLING_PROBABILITY=0`. Details: `PHASE_7B_NOTES.md`.

## AI chatbot (Phase 8)
```bash
docker compose --profile apps up -d --build   # AI_PROVIDER=mock by default, no key needed
./scripts/smoke-phase8.sh
```
`POST /api/ai/chat` answers from menu items (indexed from `catalog.menu.changed` events) and policy documents, with citations.
Real providers via `AI_PROVIDER=openai|anthropic|ollama` (see `.env.example`). Details: `PHASE_8_NOTES.md`.

## Reviews (Phase 9)
```bash
./scripts/smoke-phase9.sh      # delivers two orders, reviews them, reads the restaurant summary
```
`POST /api/ai/reviews` stores a review of a delivered order and returns 202; Kafka carries it to an analysis (sentiment, aspects,
summary) whose JSON is validated strictly, with a rule-based fallback; `GET /api/ai/restaurants/{id}/review-summary` shows the rolling
summary. Details: `PHASE_9_NOTES.md`.

## Support tickets (Phase 9b)
```bash
./scripts/smoke-phase9b.sh     # opens tickets, watches the AI answer or hand off to a human
```
`POST /api/ai/tickets` stores a ticket and returns 202; Kafka carries it to a triage (category, priority, confidence). The AI answers only
low-risk, confident tickets; fraud/safety words, a request for a person, low confidence, risky topics or an unsafe reply always go to a
human (ADMIN queue at `/api/ai/admin/tickets`). Details: `PHASE_9B_NOTES.md`.

## Recommendations and evaluations (Phase 9c)
```bash
./scripts/smoke-phase9c.sh     # orders a dish, gets similar dishes; SMOKE_ADMIN_* also run the eval suites
```
`GET /api/ai/recommendations` picks candidate dishes from the order history with plain code, then lets the model only re-order them
(strictly validated, deterministic fallback). `POST /api/ai/admin/evals/run` scores a prompt version against stored test cases
(rag, triage, rerank) so prompt changes are compared by numbers. Details: `PHASE_9C_NOTES.md`.

## Frontend AI widgets (Phase 10)
```bash
cd frontend && npm test && npm run build     # 79 tests
npm run mock                                 # fake gateway incl. chat, recommendations, reviews, tickets
```
Chat, recommendations, review summary, review form and support tickets in the React app. Details: `PHASE_10_NOTES.md`.

## Kubernetes and load tests (Phase 10b)
```bash
kustomize build deploy/k8s/base | python3 scripts/validate_k8s.py deploy/k8s/secrets.env.example   # no cluster needed
kubectl apply -k deploy/k8s/overlays/local        # after building images and creating the secret: see deploy/k8s/README.md
k6 run loadtest/smoke.js                          # then browse.js, order.js, mixed.js (rate limiter off, see loadtest/README.md)
```
Details and what is NOT verified: `PHASE_10B_NOTES.md`. Fill `loadtest/RESULTS.md` with your own measurements.

## Search (Phase 8b)
```bash
docker compose --profile apps up -d --build
./scripts/smoke-phase8b.sh
curl 'http://localhost:8080/api/search?q=meatless&mode=hybrid'     # modes: hybrid (default) | text | semantic
```
Words and meaning, merged by rank fusion; every hit says which search found it. Details: `PHASE_8B_NOTES.md`.

## Tests

```bash
mvn test       # unit tests only, no Docker needed
mvn verify     # unit + integration tests (AuthControllerIT needs Docker for PostgreSQL via Testcontainers)
```

## Project layout

```
quickbite/
├── pom.xml                  parent POM (Spring Boot 3.4.5, Spring Cloud 2024.0.1, Java 21)
├── common-events/           event envelope + topic names
├── common-web/              error handling + correlation id (servlet services)
├── common-security/         JWT verification for servlet services
├── catalog-service/         com.quickbite.catalog.{api, application, config, domain, infrastructure}
├── common-messaging/        outbox, dedup, retry/DLQ helpers (auto-configured)
├── delivery-service/        com.quickbite.delivery.{api, application, config, saga, store}
├── payment-service/         com.quickbite.payment.{config, gateway, saga, store}
├── order-service/           com.quickbite.orders.{api, application, config, domain, infrastructure, readmodel}
├── auth-service/            com.quickbite.auth.{api, application, config, domain, infrastructure}
├── api-gateway/             com.quickbite.gateway.{config, filter, security}  (reactive)
├── frontend/                React SPA (src/{api, auth, cart, components, hooks, pages, test}, dev/mock-gateway.mjs)
├── infra/postgres/          creates one database per service on first start
├── infra/seed/              demo data (catalog-seed.sql)
├── scripts/                 smoke tests
└── docker-compose.yml
```
