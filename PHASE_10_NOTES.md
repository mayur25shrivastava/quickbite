# Phase 10 notes: frontend AI widgets

## Goal
Put the AI features of Phases 8-9c in front of the customer, in the React app, without letting any of them block ordering.

## What was built
| Widget | Where | Backend call |
|---|---|---|
| `ChatWidget` | floating "Ask QuickBite" button, signed-in users | `POST /api/ai/chat` |
| `RecommendationsPanel` | top of the restaurant list, signed-in users | `GET /api/ai/recommendations?limit=5` |
| `ReviewSummaryCard` | restaurant menu page, public | `GET /api/ai/restaurants/{id}/review-summary` |
| `ReviewForm` | order page, only when status is DELIVERED | `POST /api/ai/reviews` |
| `SupportPage` | `/support` (and `/support?orderId=...`), "Need help with this order?" link on the order page | `POST /api/ai/tickets`, `GET /api/ai/tickets/mine` |

Also: `api/types.ts` + `api/endpoints.ts` additions, `Support` nav link, default msw handlers in `test/server.ts`, extended `dev/mock-gateway.mjs`.

## How to run
```bash
cd frontend
npm install
npm run mock      # fake gateway on :8080, includes the AI endpoints (tickets are "triaged" after 2 s)
npm run dev       # http://localhost:5173, any login works
npm test          # 79 tests
npm run build
```
Against the real stack: `docker compose --profile apps up -d --build`, then `npm run dev` (gateway on :8080).

## Design decisions
- **Answers are text, never HTML.** React escapes by default and no `dangerouslySetInnerHTML` is used; a test feeds `<img onerror>` and checks no element is created. Model output is untrusted input.
- **AI is optional.** Recommendations and review summary render nothing when the call fails or is empty (no error banner, no blocked page). Chat and forms show a plain message. Chat shows a "limited mode" note when the server says `degraded`.
- **Internal codes stay internal.** `SENSITIVE`, `LOW_CONFIDENCE` etc. are mapped to sentences in `ticketText.ts`; a test asserts the raw code is not shown.
- **Polling only while needed.** The ticket list refetches every 2 s only while some ticket is OPEN (TanStack Query `refetchInterval` as a function), then stops.
- **Review summary is public** (no token sent), matching the backend; recommendations, chat and tickets send the Bearer token.
- **Client validation mirrors the server** (rating 1-5, text 1-1000, question max 500) for fast feedback; the server stays the authority (409 already reviewed, 429 rate limits are shown from problem+json).
- **Accessibility:** labelled inputs, `role="log"` for chat, radio group for stars, `role="alert"` for errors, `aria-expanded` on the chat button.

## Interview points
- Why defaults in the msw server instead of per-test handlers: `onUnhandledRequest: 'error'` makes any new background request fail loudly, so new widgets fail old tests until a default exists; that is a feature (no silent network calls).
- Graceful degradation as a product rule: the fallback paths from the backend (RULES/POPULAR, degraded chat) have matching UI states.
- Prompt-injection / XSS surface at the UI edge: output is rendered as text only.
- Why polling and not SSE for tickets: triage takes seconds, one short-lived poll is simpler than a second stream; SSE is used for tracking where updates are continuous.

## Verified / not verified
| Item | Status |
|---|---|
| `tsc --noEmit` | verified, clean |
| `npm run build` | verified |
| Vitest + RTL + msw: 79 tests (57 existing + 22 new) | verified, all pass |
| Mock gateway AI endpoints | verified with curl (recommendations, ticket create and triage) |
| Browser visual check / screenshots | NOT done |
| Against the real backend (Java not built here) | NOT verified |
| Chat widget on very small screens | NOT checked |

## Known gaps
No chat history across reloads, no reply threads on tickets, no admin UI for the handoff queue, review form shown even if a review was already sent in another session (server answers 409 and the message is shown).
