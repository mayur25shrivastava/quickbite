# Resume bullets and interview notes

## Rules for using these
1. **Only claim what you have run.** The code is written but the Java side was not built in the sandbox. Run `mvn verify` and the
   smoke scripts first; then every bullet below is true. Interviewers ask "how many tests, what throughput?": answer from your own runs.
2. Numbers in `[brackets]` are yours to measure and fill in. Delete a bullet rather than guess a number.
3. Say "I built" for what you built; say what was AI-assisted if asked. Be ready to explain every line, which is why the notes
   in each `PHASE_N_NOTES.md` list interview points.

## Resume bullets (pick 4 to 6)
**Project line:** QuickBite, event-driven food-delivery platform (Java 21, Spring Boot 3, Kafka, PostgreSQL, Redis, React)

- Designed and built a 9-service Spring Boot system (database per service) connected by Kafka events, with a saga for order placement
  that confirms, rejects or compensates (stock release, refund) and can run as choreography or as an orchestrator switched by one setting.
- Guaranteed no lost or duplicated events with a transactional outbox and idempotent consumers; added retry topics and a dead-letter
  queue so a poison message never blocks a partition; order creation is idempotent through an `Idempotency-Key` with body fingerprinting.
- Prevented overselling with Redis locking plus optimistic locking on inventory, and protected the platform with a Redis token-bucket
  rate limiter, circuit breakers and bulkheads (Resilience4j); cache-aside on the catalog.
- Built an AI layer where the model only advises: RAG chatbot with citations (pgvector), validated-JSON review analysis, support
  ticket triage with a deterministic hand-off policy, and recommendations where the model re-ranks code-selected candidates; every
  feature has a non-AI fallback, prompts are versioned and a ledger records tokens and cost per call.
- Added an evaluation harness that scores prompt versions on stored cases, so prompt changes are compared by number
  `[e.g. "rerank prompt v1 vs v2: X vs Y on N cases"]` (fill from your own run).
- Built hybrid dish search (PostgreSQL full-text plus vector similarity merged with Reciprocal Rank Fusion).
- Instrumented everything with Prometheus, Grafana, Loki and OpenTelemetry/Jaeger, propagating the trace context through Kafka via the outbox.
- Wrote about 960 Java tests (46 integration-test classes) `[replace with your real count and pass rate after mvn verify]` and
  a React 19 + TypeScript frontend with 79 passing tests; real-time order tracking over SSE.
- Containerised and described the platform for Kubernetes (Kustomize, probes, hardened pods, autoscaling) and wrote k6 load tests;
  sustained `[X]` orders/s with p95 `[Y]` ms on `[machine]` `[fill from loadtest/RESULTS.md, or delete this bullet]`.

## "Tell me about the project" (60-second version)
"It is a food-delivery backend I built to practise distributed systems. Nine Spring Boot services with their own databases talk
through Kafka. Placing an order starts a saga: reserve stock, charge, confirm, assign a courier; failures compensate. To make it
reliable I used a transactional outbox, idempotent consumers, retry topics and a dead-letter queue. On top there is an AI layer for
chat, reviews, support tickets and recommendations, where the model only suggests and plain code decides, with a fallback for every
model failure. It has full observability including traces across Kafka, Kubernetes manifests and load tests."

## Questions to be ready for (answers are in the linked notes)
| Question | Short answer | Where |
|---|---|---|
| Why Kafka and not REST between services? | decoupling and buffering: a slow payment service must not make orders fail; events are replayable | ROADMAP section 5 |
| How do you avoid losing an event if the service crashes after saving? | outbox in the same transaction, poller publishes | PHASE_3_NOTES |
| Exactly-once? | no: at-least-once plus idempotent consumers gives the same effect | PHASE_3/4_NOTES |
| Choreography or orchestration? | both are built; choreography is simpler to start, orchestration makes the flow and timeouts visible; the switch shows the trade-off | PHASE_5B_NOTES |
| What if payment succeeds but the order update fails? | the consumer retries from the retry topics; the dedup table makes the retry safe; the DLQ is the last resort | PHASE_4_NOTES |
| How do you stop overselling? | reserve with a lock plus optimistic version; reserve/release/commit are idempotent | PHASE_2_NOTES |
| Why CQRS for orders? | reads shaped for the UI without loading the write model; cost is eventual consistency | PHASE_3_NOTES |
| How do you make an LLM safe in production? | validate its output, keep decisions in code, fallbacks, versioned prompts, ledger, evals, never cache private answers | PHASE_8, 9, 9b, 9c notes |
| What stops prompt injection? | the model cannot take actions or see other users' data; the order tool uses the caller's own token; output is text-only | PHASE_8_NOTES |
| How do you know a prompt change is better? | eval suites with stored cases and a score per prompt version | PHASE_9C_NOTES |
| How would it scale? | stateless services behind HPAs, partitions bound consumer scale, outbox uses SKIP LOCKED, DB per service can be tuned or split independently | deploy/k8s/README |
| What are the weak spots? | see ARCHITECTURE section 11, be candid: single-node Kafka/Postgres in k8s, shared-secret JWT, no schema registry, simulated couriers and payments | ARCHITECTURE |

## Stories worth preparing (fill in after your own run)
- The first bug `mvn verify` or a smoke test found and how you diagnosed it (logs, trace, DLQ).
- One performance finding from k6 and what you changed.
- A design choice you changed your mind about (for example choosing not to let the model pick the final ticket decision).
