# Phase 9b notes: support triage with human hand-off

Goal: a customer opens a support ticket; the AI classifies it (category, priority, confidence) and answers by itself only when that
is safe. Everything sensitive, unclear or risky goes to a human. The model advises; a deterministic policy decides.

## What was built (all inside `ai-service`, package `support`)

| Area | What |
|---|---|
| API (customer) | `POST /api/ai/tickets {text <= 1000, orderId?}` -> 202 `OPEN`; `GET /api/ai/tickets/{id}` (owner only, others get 404); `GET /api/ai/tickets/mine` |
| API (ADMIN) | `GET /api/ai/admin/tickets?status=` (default `HANDED_OFF`), `POST /api/ai/admin/tickets/{id}/close {resolution}`; `/api/ai/admin/**` needs role ADMIN (403 otherwise) |
| Acceptance rules | text not blank; `orderId`, if given, must be the caller's (order-service with the caller's own token, 404 otherwise, 503 on outage); at most 10 tickets per user per hour (429, counted in the database) |
| Events | `support.ticket.created.v1` (key ticketId) written with the ticket row in ONE transaction (outbox); `ai.ticket.triaged.v1` (key ticketId) after triage. Payloads `TicketCreated`, `TicketTriaged` in common-events |
| Triage | `TriageService` (group `ai-ticket-triage`, property `ai.ticket.listener.enabled`): `StructuredLlm` with prompt `ticket-triage` v1 -> `TicketTriageParser` -> `TriagePolicy` -> ONE transaction (processed_events, `UPDATE ... WHERE status='OPEN'`, outbox) |
| Table | `support_tickets` (V3 migration): status `OPEN / AUTO_REPLIED / HANDED_OFF / CLOSED`, category, priority, handoff_reason, auto_reply, confidence, source `LLM/RULES`, prompt_version, resolution |
| Mock provider | answers `<ticket>` prompts with JSON from `TicketLexicon` (same word lists as the fallback) |

## The decision table (`TriagePolicy`, checked in this order)

| # | Condition | Result |
|---|---|---|
| 1 | ticket text has fraud / safety / legal / abuse words (`TicketRules.isSensitive`) | hand off `SENSITIVE`, priority forced HIGH |
| 2 | customer asks for a person (`wantsHuman`) | hand off `USER_REQUESTED` |
| 3 | no usable model answer (outage, or invalid JSON after 3 attempts) | hand off `MODEL_UNAVAILABLE`, labelled by the word lists, source `RULES` |
| 4 | confidence below 0.7 | hand off `LOW_CONFIDENCE` |
| 5 | category DELIVERY_ISSUE, FOOD_QUALITY or PAYMENT_REFUND | hand off `HIGH_RISK_CATEGORY` |
| 6 | priority is not LOW | hand off `HIGH_PRIORITY` |
| 7 | reply mentions refund / compensation / credit / discount / voucher, or has a link, e-mail or phone number | hand off `UNSAFE_REPLY` |
| - | otherwise (ORDER_STATUS, ACCOUNT, OTHER; confident; LOW; safe reply) | `AUTO_REPLIED` |

Rows 1, 2 and 7 look at the customer's words and at the reply with plain regexes, so no prompt, and no injection inside a ticket,
can switch them off.

## How to run and test

```bash
docker compose --profile apps up -d --build
./scripts/smoke-phase9b.sh      # SMOKE_ADMIN_EMAIL / SMOKE_ADMIN_PASSWORD (bootstrap admin) also check the admin queue
mvn -pl ai-service test         # unit tests
mvn -pl ai-service verify       # + integration tests (Docker)
```
Unit: `TicketRulesTest`, `TicketLexiconTest`, `TicketTriageParserTest`, `TriagePolicyTest` (one test per table row), `TriageServiceTest`,
`TicketServiceTest`, `MockLlmTicketTest`.
Integration: `TriageHandoffIT` (REST -> Kafka -> status for easy / fraud / human request / delivery / unclear tickets, owner-only reads,
admin queue + close + 403/401, outbox events published, duplicate event triages once, foreign order 404, validation, hourly limit 429,
injection text, prompt versioned in the DB), `TriageFallbackIT` (model says fraud is harmless -> still SENSITIVE; reply promising a
refund never sent; low confidence; invalid output x3 -> MODEL_UNAVAILABLE; provider outage; valid answer sent as is; cheerful
injection still gets the requested human).

## Design decisions and interview points

1. **The model advises, code decides.** The safety-relevant rules are deterministic and run on the input and on the output. Interview
   line: *a classifier's confidence is not a safety guarantee; put the guarantee where it can be unit-tested*.
2. **Fail safe, not fail open.** In the review pipeline a model outage falls back to a rule-based result; here it falls back to a
   human. The cost of a wrong automatic answer differs: a wrong sentiment label is harmless, a wrong "we'll refund you" is not.
3. **Auto-reply is an allow-list** (ORDER_STATUS, ACCOUNT, OTHER) rather than a deny-list of bad topics: a new category is handled
   by a human until someone decides otherwise.
4. **Conservative on purpose.** Broad word lists cause false hand-offs (for example "I'm sick of waiting"). A false alarm costs a human
   a minute; a missed safety report does not.
5. **Idempotent triage**: `processed_events` for the same event; `UPDATE ... WHERE status='OPEN'` decides (by row count) whether this
   call triaged the ticket, so a second event for the same ticket publishes nothing.
6. **Model call before the transaction**; the ticket and its event are written together (outbox).
7. **Tenant isolation**: another customer's ticket or order is 404, never 403, so ids cannot be probed.
8. **Per-user limit in the database** (tickets in the last hour): every ticket costs a model call, and the count is exact and needs no extra state.
9. **Prompt injection**: ticket text is sanitised (tag syntax stripped), declared as data, the model has no tools, the output schema is closed,
   and the policy ignores everything the model says about sensitivity or human requests.

## Verified / not verified

| Item | Status |
|---|---|
| All Java files parse (507) | Verified |
| `TicketRules`, `TicketLexicon`, `TicketTriageParser`, `TriagePolicy` compiled with Jackson and executed: 35 checks of the decision table, rules, parser rejections and reply safety all pass | Verified |
| Whole module compiles; Mockito/Spring unit tests pass | **NOT verified** (no Maven Central) |
| ITs (Kafka, outbox publisher, PostgreSQL, Spring Security 403/401) | **NOT verified** (no Docker) |
| V3 SQL (CHECK constraints, `interval '1 hour'`, `E'...'` string in the prompt insert) | **NOT verified** against a real PostgreSQL |
| A real model following the triage prompt | **NOT verified**; only the mock model (the word lists themselves) |
| `scripts/smoke-phase9b.sh` | Written, `bash -n` ok, **not run** |

## Known gaps

- Nothing consumes `ai.ticket.triaged.v1` yet: the customer must poll `GET /tickets/{id}`. Notification-service could push the auto-reply or "a person will contact you".
- No conversation: a human's answer is only a `resolution` on close; there is no reply thread and no assignment to a specific agent.
- Word lists are English-only and keyword based; a ticket in another language usually becomes OTHER with low confidence and goes to a human (safe, but not smart).
- `MODEL_UNAVAILABLE` rows are not re-triaged when the model comes back.
- No SLA timers on the hand-off queue.
