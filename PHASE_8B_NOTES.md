# Phase 8b notes: search-service (hybrid search)

Goal: `GET /api/search?q=` finds dishes by **words** (PostgreSQL full-text) **and by meaning** (pgvector), merges the two
rankings, and stays in step with the catalog through events. Searching "meatless" must find a dish whose description says
"vegetarian", while "zorbaquattro" (an exact name no model knows) must still be found too. Neither search alone does both.

## What was built

| Area | What |
|---|---|
| `search-service` (:8088, `search_db`) | New Spring Boot service; gateway route `/api/search/**`; compose service (profile `apps`); Prometheus target (now 9); traced |
| Index | `search_documents`: one row per dish (`ref_id` = menu item id), generated `tsv` column (name weight A, restaurant/cuisine/category B, description C, GIN index), `embedding vector(256)` (HNSW cosine), `embedding_model`, `source_version_at` |
| Ingestion | Consumes `catalog.menu.changed.v1` (own consumer group; same event the ai-service uses). One event = the whole state of one dish, so the row is replaced. `processed_events` dedup, version guard against out-of-order events, retry topics + DLQ like every other consumer |
| Text search | `to_tsquery('english', ...)`: words joined by OR, last word is a prefix (type-ahead), stemming ("breads" = "bread"), ranked with `ts_rank_cd` (title beats description). Query text is reduced to letters/digits first, so no tsquery operator can be injected |
| Vector search | cosine distance over HNSW, only vectors of the same model, similarity floor (default 0.2) so a nonsense query returns nothing |
| Fusion | **Reciprocal Rank Fusion** in Java: score = sum of 1/(k+rank) over the lists a dish appears in (k = 60) |
| API | `GET /api/search?q=&mode=hybrid\|text\|semantic&limit=&cuisine=&restaurantId=&maxPrice=&availableOnly=true`. Public (menus are public). Each hit says `matchedBy`, `textRank`, `semanticRank`, `similarity`, so ranking is explainable |
| Embedder | `Embedder` interface; default `HashingEmbedder` (feature hashing, 256 dims, no network) plus a small hand-written concept map (vegetarian = veggie = meatless = plantbased ...). A stand-in for a real model so the demo shows what semantic search is for |

## How to run and test

```bash
docker compose --profile apps up -d --build
./scripts/smoke-phase8b.sh
mvn -pl search-service test       # unit tests, no Docker
mvn -pl search-service verify     # + integration tests (Docker: pgvector + Kafka via Testcontainers)
```
Unit: Tokens, HashingEmbedder (+ concept closeness), TextQuery (injection-proof), Fusion, DishText, SearchService (modes,
validation), SearchIndexer (dedup, out-of-order, poison). Integration: `SemanticSearchIT` (meaning without shared words, hybrid
ranking, title weight, stemming, prefix, nonsense = nothing, vector size/model, filters on the semantic side), `SearchApiIT`
(public, availability, update, old event ignored, redelivery, filters, limit, 400s, injection, poison message).

Pure-Java parts (tokens, embedder, fusion, text-query builder) were **compiled and executed** in the sandbox; the similarity
numbers the integration tests rely on were computed from the real classes (for example "meatless" vs "Paneer tikka ...
vegetarian" = 0.32, vs "Chicken wings ..." = 0.00; "vegetarian paneer" vs the exact dish 0.81, vs a plant-based falafel 0.32).

## Design decisions and interview points

1. **Why hybrid**: full-text is precise on exact words and names but blind to synonyms; vectors capture meaning but are fuzzy on
   exact names and rare tokens. Together they cover both, and a dish both agree on rises to the top.
2. **Why RRF and not a weighted sum**: a `ts_rank` and a cosine similarity are on different, unrelated scales; normalising them is
   fragile. RRF only uses positions, needs no tuning beyond k, and is robust when one list is empty.
3. **OR + prefix text query**: AND semantics would empty the result for one unknown word ("meatless pizza"); OR lets the vector side
   and partial matches contribute. Prefix on the last word gives type-ahead.
4. **Similarity floor**: the nearest neighbour of any query always exists; without a floor every search returns something.
5. **PostgreSQL for both halves**: one database, one transaction, filters (`available`, `cuisine`, `price`) in plain SQL for both
   searches. Trade-off: not a dedicated engine (no typo tolerance, no BM25); fine for a menu-sized index.
6. **Generated tsvector column**: Postgres keeps `tsv` consistent with the text; the application never builds it.
7. **Idempotent event-carried state**: each event holds the full dish, so indexing is "replace row"; `source_version_at` plus
   `WHERE source_version_at <= EXCLUDED.source_version_at` makes reordered events harmless even across concurrent instances.
8. **Model stored with every vector**; search compares only vectors of the current model, so switching models is detectable.
9. **Explainable results**: `matchedBy` and ranks in the response let you show (and debug) why a dish ranked where it did.
10. **Own embedder copy, no call to ai-service**: search must stay up and fast when the AI service or a provider is down; the cost is
    two embedding implementations to keep in step (they are independent indexes).

## Verified / not verified

| Item | Status |
|---|---|
| All 453 Java files parse | Verified |
| Tokens, concept map, embedder, Fusion, TextQuery compiled and run; similarity numbers used in the ITs computed | Verified |
| Compose / gateway / Prometheus / Alloy YAML, observability validator (9 targets), `bash -n` on scripts | Verified |
| Whole module compiles; unit tests (Mockito, Spring) pass | **NOT verified** (no Maven Central) |
| ITs (pgvector, tsvector, Kafka) | **NOT verified** (no Docker) |
| SQL: generated `tsvector` column, `to_tsquery` with `:*` prefix, `ts_rank_cd`, `<=>`, HNSW with WHERE filters | **NOT verified** against a real PostgreSQL |
| `scripts/smoke-phase8b.sh` | Written, **not run** |

## Known gaps

- Seeded catalog items and items created before this phase are not indexed (only new or changed items emit `MenuChanged`); no re-index endpoint.
- No delete event for menu items, so a deleted dish stays searchable.
- Dishes only; restaurants are found through their dishes (restaurant name and cuisine are indexed on every dish). No separate restaurant document.
- HNSW with a selective filter is an approximate scan that applies the filter afterwards, so a very selective filter (one small restaurant) can return fewer than `limit` semantic hits; pgvector 0.8 iterative scans would fix it.
- The hashing embedder with a hand-written concept map is not a language model; a real embedding model plugs in through `Embedder`.
- The retry topics are named after the main topic, so ai-service and search-service consumers both see messages re-published for retry; both are idempotent, so this only costs a little work.
- No frontend search box until Phase 10.
