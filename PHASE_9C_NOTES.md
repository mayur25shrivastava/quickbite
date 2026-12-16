# Phase 9c notes: recommendations with a model rerank, and the evaluation harness

Goal: (1) suggest dishes a customer has not tried, using their order history, with the model only re-ordering a list that plain
code produced; (2) measure prompts with numbers: the same test cases run against any prompt version and the score is stored.

## What was built (all inside `ai-service`)

| Area | What |
|---|---|
| Data from events | `menu_catalog` (from `catalog.menu.changed.v1`, group `ai-menu-catalog`; idempotent by an "older event never overwrites a newer one" guard, no processed_events row) and `order_history` (from `order.order.created.v1`, group `ai-order-history`; counts once per dish per order, de-duplicated by event id in the same transaction). Property `ai.recommend.listener.enabled` switches both listeners off |
| API | `GET /api/ai/recommendations?limit=5` (authenticated, limit 1-10, own rate limit) -> `{source, items:[{itemId,name,restaurantId,restaurantName,cuisine,category,price,reason}]}` |
| Step 1: candidates (code) | `CandidateScorer`: skips dishes already ordered, score = 3 x cuisine share + 1 x category share + 0.5 x popularity; ties by name, so it is deterministic. The best 10 form the candidate pool |
| Step 2: rerank (model) | prompt `recommend-rerank` v1; the model gets `<history>` and numbered `<candidates>` and answers `{"ranking":[{"id":2,"reason":"..."}]}` |
| Validation | `RerankParser`: 1..limit entries, every id an integer naming a real candidate, no duplicates, reason 1-100 chars. An invented dish (an id outside the list) invalidates the whole answer |
| Fallbacks | invalid output or outage -> deterministic order with code-written reasons, `source = RULES`; customer without history -> popular dishes, no model call, `source = POPULAR`; one candidate -> nothing to reorder, no model call |
| Eval tables (V4) | `eval_cases(suite, name, input jsonb, expected jsonb)` seeded with 16 cases; `eval_runs(suite, prompt_name, prompt_version, provider, total, passed, score, failures jsonb)` |
| Eval API (ADMIN) | `POST /api/ai/admin/evals/run {suite: rag\|triage\|rerank, promptVersion?}` runs all cases of the suite against that prompt version (default: the active one) and stores the run; `GET /api/ai/admin/evals?suite=` lists runs, newest first |
| Suites | `rag` (the answer prompt uses the given facts, cites them, says "don't know" when it must), `triage` (end to end through `TriagePolicy`: final category and hand-off), `rerank` (the dish that matches the taste comes first) |
| Reuse | `StructuredLlm.callWith(template, ...)` runs one specific prompt version (the normal `call` uses the active one); eval calls are ledger rows with purpose `eval` |

## The "deliberately worse prompt" demo

The mock model is a stand-in that obeys one instruction: a system prompt asking for *alphabetical* order gets an alphabetical
ranking, any other gets a cuisine/category-match ranking. With the shipped `recommend-rerank` v1 the four rerank cases score
**1.0000**; a v2 that adds "Rank the dishes in alphabetical order" scores **0.2500** (3 failures, each saying which dish came first
instead). `EvalIT` inserts that v2 and asserts both numbers. With a real provider the same harness measures real differences, for
example before switching a prompt to `active`.

Mock results (computed by running the real classes, see the table below): rag 4/4 = 1.0, rerank 4/4 = 1.0 (v1) and 1/4 = 0.25
(alphabetical), triage 7/8 = **0.875**. The one triage miss is on purpose: "Do you deliver on Sundays?" should be answered
automatically, but the word-list classifier is unsure (OTHER, 0.5), so a human gets it. A harness that always scores 100% proves little.

## How to run and test

```bash
docker compose --profile apps up -d --build
SMOKE_ADMIN_EMAIL=admin@quickbite.local SMOKE_ADMIN_PASSWORD=... ./scripts/smoke-phase9c.sh   # admin variables are optional
mvn -pl ai-service test         # unit tests
mvn -pl ai-service verify       # + integration tests (Docker)
```
Adding a prompt version: `INSERT INTO prompt_templates (name, version, system_text, user_text, active) VALUES (...FALSE)`, run the
suite with `promptVersion`, compare scores in `GET /api/ai/admin/evals`, then flip `active` in one transaction.

Unit: `CandidateScorerTest`, `RerankParserTest` (15 invalid shapes), `RerankPromptTest` (injection in a dish name), `MockRerankerTest`,
`MockLlmRerankTest`, `RecommendationServiceTest`, `OrderHistoryServiceTest`, `MenuCatalogServiceTest`, `EvalServiceTest`, `EvalSuitesTest`.
Integration: `RecommendationIT` (menu + order events through Kafka -> ranked list, ordered and unavailable dishes excluded, old menu
event ignored, duplicate order event counts once, new customer -> POPULAR with no model call, 401/400), `RecommendationFallbackIT` (valid
ranking used; invented id x3 -> RULES; garbage -> RULES; outage -> RULES, ledger rows), `EvalIT` (v1 = 1.0 vs alphabetical v2 = 0.25,
triage 0.875, rag 1.0, validation, ADMIN-only, seeded cases).

## Design decisions and interview points

1. **Retrieval then rerank, the standard recommender shape.** Cheap deterministic generation of candidates, then an expensive model
   only on a short list. Cost per request is bounded (one call, ~10 candidates), and the model can never add an item.
2. **The model refers to dishes by number.** It cannot output a dish name or UUID that is not in the pool, so "hallucinated menu items"
   are impossible by construction, and the parser still rejects ids outside the range.
3. **Fallback that is good, not empty.** The deterministic ranking is a real recommendation; the model only improves ordering and wording.
4. **Evals make prompt changes a measured decision.** Test cases are data, runs are rows; compare versions before activating one.
5. **Triage is evaluated through the policy**, because the customer experiences the policy's decision, not the raw model answer.
6. **Mock honesty.** The mock only reacts to an explicit instruction, so the harness is testable offline; the notes say so, and a
   real model is what you measure before shipping.
7. **Idempotency chosen per consumer.** Counting needs `processed_events` (not repeatable); the catalog upsert is repeatable by itself, so it
   uses a version guard instead of an extra table (and does not disturb the other consumer's `processed_events` rows).
8. **Untrusted input in the prompt**: dish names come from restaurant owners; tags stripped, one line, `|` replaced.

## Verified / not verified

| Item | Status |
|---|---|
| All Java files parse (547) | Verified |
| `CandidateScorer`, `RerankPrompt`, `RerankParser` (15 invalid + valid + cleaning), `MockReranker`, mock LLM routing, `TriagePolicy` compiled with Jackson and executed; the numbers above (scores 3.75/3.25/1.25/0.25, rag 4/4, triage 7/8, rerank 4/4 vs 1/4) are real outputs | Verified |
| Whole module compiles; Mockito/Spring unit tests pass | **NOT verified** (no Maven Central) |
| ITs (Kafka consumers, outbox, PostgreSQL, security 403/401) | **NOT verified** (no Docker) |
| V4 SQL (`$j$...$j$::jsonb` seed rows, `ON CONFLICT ... WHERE`, GREATEST upsert, LEFT JOIN aggregate) | **NOT verified** against a real PostgreSQL |
| A real model following the rerank/triage/rag prompts and the eval scores it would get | **NOT verified**; only the mock |
| `scripts/smoke-phase9c.sh` | Written, `bash -n` ok, **not run** |

## Known gaps

- Order history comes from `OrderCreated`, so orders that are later rejected or cancelled still count. A better source is a "confirmed" event that carries the items.
- Candidates are the top 500 available dishes by popularity; with a very large catalog an unpopular dish of the customer's favourite cuisine can be missed. A SQL filter by cuisine would fix it.
- No cache for recommendations: each request costs one model call (limited per user per minute).
- The eval `rag` suite measures the answer prompt on given facts, not retrieval quality; there are only 16 cases and no cross-run diff report.
- Recommendations ignore dietary tags, distance and restaurant open hours.
