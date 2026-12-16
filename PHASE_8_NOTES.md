# Phase 8 notes: ai-service core (RAG chatbot)

Goal: a customer can ask the app questions ("is the margherita vegetarian?", "how long do refunds take?", "where is my order?")
and get a grounded answer with **citations**, from a service that works with no API key (mock provider), survives a provider
outage, tracks token cost, and cannot be talked into leaking someone else's order.

ROADMAP Phase 8 was split to keep phases small: **8 = ai-service (this)**, **8b = search-service** (hybrid Postgres full-text +
pgvector, `GET /search?q=`).

## What was built

| Area | What |
|---|---|
| `ai-service` (:8087, `ai_db`) | New Spring Boot service, gateway route `/api/ai/**`, compose service in profile `apps`, scraped by Prometheus, traced |
| Providers | Own thin interfaces `LlmProvider` / `EmbeddingProvider` over `RestClient` (no Spring AI): **Mock (default)**, OpenAI, Anthropic, Ollama. `AI_PROVIDER`, `AI_EMBEDDING_PROVIDER` |
| Mock provider | Embeddings by feature hashing (256 dims, deterministic); the mock LLM reads the numbered facts in `<context>` and answers extractively with `[n]` citations |
| Ingestion | catalog-service now publishes `MenuChanged` (outbox, topic `catalog.menu.changed.v1`) on add/update item. ai-service chunks, embeds and upserts into `kb_chunks` (pgvector). Three policy documents are loaded at startup |
| Retrieval | cosine distance (`<=>`) over an HNSW index, top-k, minimum similarity |
| Prompts | `prompt_templates` table with versions; `rag-answer` v1 active (partial unique index = one active version per name) |
| Cache | Redis, key = prompt name + version + normalised question + hashes of the facts used. Private order answers are never cached |
| Cost | `llm_calls` ledger per call: tokens, USD (`CostCalculator`), latency, status OK / CACHED / FALLBACK. `GET /api/ai/usage/me` |
| Resilience | read timeout, one retry for retryable errors, then a degraded answer from the best fact (`degraded=true`); Redis down = cache and limiter fail open |
| Limits | per-user chat limit, fixed window in Redis (`ai.limits.chat-per-minute`, default 10) -> 429 |
| Order tool | `OrderStatusTool`: rule-based (regex, not LLM-chosen), calls order-service with the **caller's own Authorization header** |
| API | `POST /api/ai/chat {message}` -> `{answer, citations[], degraded, cached, promptVersion}`; `GET /api/ai/usage/me` |

## How to run

```bash
cp .env.example .env            # set JWT_SECRET, POSTGRES_PASSWORD (see README)
docker compose --profile apps up -d --build      # AI_PROVIDER defaults to mock: no key needed
./scripts/smoke-phase8.sh
```
Real provider (never commit keys): `AI_PROVIDER=openai OPENAI_API_KEY=...`, or `AI_PROVIDER=anthropic ANTHROPIC_API_KEY=...
AI_EMBEDDING_PROVIDER=openai` (Anthropic has no embeddings API, so the service refuses to start without one), or
`AI_PROVIDER=ollama` (model must produce 256-dim vectors; `nomic-embed-text` v1.5 can). Changing the vector size needs a new
migration and a full re-index; `embedding_model` is stored per chunk so a model switch is detectable.

## How to test

```bash
mvn -pl ai-service test       # unit tests, no Docker
mvn -pl ai-service verify     # + integration tests (Docker: pgvector, Kafka, Redis via Testcontainers)
```
Unit: Chunker, MenuChunkText, PolicyLoader, OrderClient, OrderStatusTool, ChatService (Mockito), embeddings/LLM mocks, vector
math, provider HTTP (mock server), ProviderFactory, PromptRenderer/Sanitizer, CostCalculator, ResponseCache, ChatRateLimiter.
Integration: `RagChatIT` (event -> answer with citation, update re-indexes, older event ignored, policy cited, no-info = no model
call, cache hit = 0 tokens/0 cost), `OrderStatusToolAuthIT` (owner sees status, others and injection text get the identical
refusal, the caller's own token is what order-service sees), `ProviderFallbackIT` (failing provider -> 200 + degraded + FALLBACK
row, never cached), `RateLimitIT`.

## Design decisions and interview points

1. **RAG pipeline**: event -> chunk -> embed -> upsert; question -> embed -> top-k by cosine -> prompt with numbered facts ->
   answer -> keep only citations that point at facts actually supplied. If retrieval finds nothing, **no model call** (cheaper and
   cannot hallucinate).
2. **Idempotent, order-safe ingestion**: `content_hash` skips re-embedding unchanged text; `source_version_at` stops an older event
   (retry topics redeliver out of order) overwriting a newer one; `processed_events` dedups.
3. **pgvector, not a separate vector DB**: one database per service, HNSW + cosine, `vector(256)`; trade-off: tuned for thousands
   of chunks, not billions.
4. **Provider abstraction**: tiny interfaces, so mock/OpenAI/Anthropic/Ollama are swappable by config and tests need no network.
   Mock embeddings capture word overlap only, not meaning; that is a stated limit, not a bug.
5. **Prompt versioning**: prompts live in the DB with versions; the version is in the cache key and in every ledger row, so a prompt
   change never serves stale answers and cost/quality can be compared per version.
6. **Cache key includes the facts used**: if the menu changes, the key changes (tested). Cache hit is recorded as 0 tokens / $0.
7. **Graceful degradation**: provider error -> retry once (retryable only) -> extractive answer from the best fact flagged
   `degraded`; never a 500. Redis outage fails open.
8. **Prompt injection and tool scope**: the tool is chosen by rules, not by the model; it forwards the caller's JWT, so
   order-service (the authority) decides access; a foreign order is a 404 -> the same text as "not found" (no existence leak);
   user text is stripped of the prompt's tag syntax and the template says tagged blocks are data. Private order data is not cached.
9. **Cost visibility**: every call is a row (`llm_calls`), per-user totals via API; a basis for budgets and alerts later.
10. Answers are plain text; clients must not render them as HTML.

## Verified / not verified

| Item | Status |
|---|---|
| All 421 Java files parse (syntax) | Verified (JavaParser) |
| Compose / Prometheus / Alloy YAML, validator, `bash -n` on scripts | Verified |
| Java compiles, unit tests pass | **NOT verified** (no Maven Central in the sandbox) |
| ITs (pgvector, Kafka, Redis, outbox -> topic -> ingestion) | **NOT verified** (no Docker) |
| pgvector SQL (`?::vector`, `<=>`, HNSW) | **NOT verified** against a real database |
| Real OpenAI/Anthropic/Ollama calls | **NOT verified**; only request/response shapes against a mock HTTP server, from documentation recalled at write time. Check model names and endpoints |
| Gateway route, compose wiring | Statically checked only |
| Smoke script `scripts/smoke-phase8.sh` | Written, **not run** |

## Known gaps (planned)

- Seeded catalog items are not indexed (only new/updated items emit `MenuChanged`); no re-index endpoint yet.
- No delete event for menu items, so removed items stay in the knowledge base.
- Mock embeddings are lexical; semantic quality needs a real embedding model.
- No chat UI until Phase 10; no search-service until 8b.
