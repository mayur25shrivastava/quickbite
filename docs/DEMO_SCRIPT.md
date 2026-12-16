# QuickBite demo script (about 10 minutes)

Written for an interview or a screen-share. Everything here uses features that exist in the repository. **Rehearse it once on your own
machine first and fix anything that does not behave as written**: the Java services had not been run when this was written, so the
expected outputs below are what the code is designed to do, not something observed.

## Before you start (not part of the 10 minutes)
```bash
cp .env.example .env                      # set POSTGRES_PASSWORD, JWT_SECRET (32+ chars), INTERNAL_API_KEY
RATE_LIMIT_ENABLED=true docker compose --profile apps --profile observability up -d --build
docker compose exec -T postgres psql -U quickbite -d catalog_db < infra/seed/catalog-seed.sql
```
Open these tabs: the app http://localhost:5173, Grafana http://localhost:3000, Jaeger http://localhost:16686, a terminal in the repo.
Register one customer in the app. Have `docs/ARCHITECTURE.md` open at the first diagram.

## 1. The idea in one breath (30 s)
"QuickBite is a food-delivery backend I built to practise real distributed-systems problems: nine services, each with its own
database, talking through Kafka, plus an AI layer that is only allowed to help. I will show an order going through the system, then
what happens when things fail, then the AI part."
Show the architecture diagram. Name three things: database per service, transactional outbox, AI never decides.

## 2. Happy path (2 min)
In the app: search "paneer" (hybrid search), open a restaurant, add two dishes, check out.
Say: "Checkout sends an `Idempotency-Key`; the response is 201 immediately, but the order is only PENDING."
On the order page, watch the status move PENDING, CONFIRMED, ASSIGNED, PICKED_UP, DELIVERED and the courier dot move (SSE).
Say: "Between those statuses a saga ran across catalog, payment and delivery through Kafka; no service called another."

## 3. Idempotency and the outbox (1.5 min)
```bash
./scripts/smoke-phase3.sh                 # section 2 replays the same Idempotency-Key and shows one order
```
Say: "Same key and body returns the same order, same key and different body is 422. The order row and the event are written in one
transaction (outbox), so a crash can never save an order and lose its event."

## 4. Failure handling (2 min)
Place an order with the payment token `tok_declined` (smoke-phase4.sh does this): the order ends CANCELLED and the stock is released.
```bash
./scripts/smoke-phase4.sh
./scripts/dlq-inspect.sh                  # dead-letter topics, if any message was poisoned
```
Say: "No distributed transaction: each step has a compensating action. A failing message goes to a 5 s retry topic, then 30 s, then a
dead-letter topic, so one bad message never blocks the stream. Consumers de-duplicate by event id."
Optional: `docker compose stop catalog-service`, place an order, show the 503 problem response and the breaker, start it again.

## 5. Observability (1.5 min)
Grafana: "Business" dashboard (orders confirmed, rejected, cancelled), "Service" dashboard (p95 per service).
Jaeger: find the order trace. Say: "This trace continues across Kafka: the outbox stores the W3C trace context with the event, so the
HTTP request, the saga steps and the notification are one trace." Show a log line with its correlation id in the Loki dashboard.

## 6. The AI layer (2.5 min)
1. **Chat** (floating button): "Is the Margherita Pizza vegetarian?" Show the citation under the answer. Then ask about someone else's
   order id: "it answers exactly as it would for an order that does not exist".
2. **Support ticket** (`/support`): send "I was charged twice, this is fraud". Show it goes to a human with the "urgent" note. Send "Where is my
   order?": automatic answer. Say: "The model proposes a category and confidence, but a plain-code policy decides: fraud words, low
   confidence, risky categories or an unsafe reply always go to a person."
3. **Fallback:** `docker compose stop ai-service` is too blunt; instead set `AI_PROVIDER` to something unreachable (or point
   `OLLAMA_BASE_URL` nowhere) and restart ai-service: the chat now says it is in limited mode and still answers from the facts.
4. **Evals:** as an ADMIN, `POST /api/ai/admin/evals/run {"suite":"rerank"}`. Say: "Prompt changes are compared by a score on stored
   cases, not by feel. With the mock model the deliberately worse prompt version scores 0.25 against 1.0."
   (Those two numbers come from running the logic in a scratch program during development, not from the running service.)

## 7. Kubernetes and load tests (45 s)
`kubectl apply -k deploy/k8s/overlays/local` (or just show the folder): probes, hardened pods, autoscalers, secrets outside the repo.
`k6 run loadtest/smoke.js`, then show a real `RESULTS.md` row **only if you have measured one**. Say plainly what you measured and on what machine.

## 8. Close (30 s)
"What I would do next: contract tests or a schema registry for events, asymmetric JWT keys, a real Postgres and Kafka operator in
Kubernetes, and a courier app instead of the simulator."

## If something breaks live
- A service is not ready: `docker compose ps`, `docker compose logs <service> --tail 50`. Say what you are looking at; it is a normal part of the story.
- Search or AI answers look empty: the index fills from Kafka events after the seed; wait 10 s or create a menu item to trigger one.
- Order stuck PENDING: check Kafka lag in Grafana and `scripts/dlq-inspect.sh`; this is also a good moment to explain the outbox.
- Fallback for everything: `npm run mock` in `frontend/` shows the UI with a fake gateway (say so, do not pretend it is the real backend).
