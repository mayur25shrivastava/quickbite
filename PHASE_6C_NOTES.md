# Phase 6c notes: React frontend

Goal: a customer can sign in, browse restaurants and menus, fill a cart, check out safely, follow the order live and read
the notification history. The frontend lives in `frontend/`. This completes Phase 6 (notifications, live tracking, frontend).

## Verification status (different from earlier phases)

The frontend could be **built and tested for real** here, because the npm registry is reachable (unlike Maven Central).
The Java services are still unbuilt, so nothing was run against the real backend.

| Check | Result |
|---|---|
| `npm install` (dependency versions in `package.json`, lock file in `package-lock.json`) | **Done** (0 vulnerabilities reported) |
| `tsc --noEmit` with `strict`, no unused code | **Done**, 0 errors |
| `vite build` production bundle (about 101 kB gzipped JS) | **Done** |
| 57 tests (Vitest + React Testing Library + MSW), run 5 times, no warnings, no flakiness seen | **Done**, all pass |
| Real browser (Chromium via Playwright) against `npm run mock`: sign in from the cart, checkout, order page with live tracking over fetch streaming, delivered, notifications page, no console errors | **Done** (manual script, not part of the repo) |
| Against the real gateway and services (CORS, the real SSE stream through Spring Cloud Gateway, real JSON shapes) | **Not verified** |
| `frontend/Dockerfile` and the `frontend` service in `docker-compose.yml` | **Not verified** (no Docker; YAML parses) |

Bugs found by the tests and fixed in this phase: (1) concurrent 401s could trigger two token refreshes, now a request whose token
was already replaced just retries; (2) clearing the quantity box deleted the cart line, now only the Remove button does that.

### Where the first run against the real backend may need a fix
1. **JSON shapes:** the TypeScript types were written from the Java DTOs. Numbers such as `price` and `totalAmount` are assumed to
   be JSON numbers (Jackson default for `BigDecimal`). If a field differs, fix `src/api/types.ts`.
2. **CORS for the stream:** the gateway allows the origin `http://localhost:5173` and the `Authorization` header. The mock server
   sends the same headers, but the real gateway path was not exercised.
3. **Read-model lag:** right after checkout `GET /api/orders/{id}` may answer 404 for a moment; the order page retries up to 10 times.
4. **Tracking 404:** until delivery-service has processed `OrderConfirmed`, the stream answers 404; the hook retries for about a minute.

## What was built

- **Stack:** React 19, Vite 8, TypeScript (strict), Tailwind 4, React Router 7, TanStack Query 5, `@microsoft/fetch-event-source`.
- **API client (`src/api/client.ts`):** one `request()` function: base URL from `VITE_API_URL`, Bearer token, RFC 7807 problem answers
  become `ApiError` (message, field errors, correlation id), network errors become status 0, a 401 triggers **one shared token refresh**
  and one retry, no refresh for login/register.
- **Auth:** `AuthContext`; tokens in `localStorage`; the stored session is validated with `/api/auth/me` on load; sign-out clears the query cache
  so nothing of the previous user stays. `RequireAuth` redirects to the login page and returns afterwards.
- **Cart:** pure `cartReducer` (one restaurant per cart, adding from another restaurant starts a new cart, max 50 per line, totals in whole
  paise), persisted in `localStorage`.
- **Idempotent checkout (`CartPage`):** one `Idempotency-Key` per intended order, created on the first attempt and reused for every retry
  of the same request (double click, timeout, "try again"); a different cart, address or payment is a different order and gets a new key.
  The submit button is disabled while the request runs.
- **Pages:** restaurants (search, paging), menu (by category, unavailable items and closed restaurants cannot be ordered), cart/checkout,
  order history, order status, notification history (refreshes every 10 s), sign in / create account.
- **Order status page:** polls the read model every 3 s until a final status; when the order is trackable (ASSIGNED, PICKED_UP, DELIVERED)
  it opens the live stream; a status event from the stream refreshes the order at once. Cancel is offered only in PENDING/CONFIRMED,
  matching the server's state machine.
- **Live tracking (`useOrderTracking`):** `fetch` streaming because `EventSource` cannot send an `Authorization` header. The token is read
  again on every (re)connect, 404 is retried, 401 refreshes once, other errors stop and show "Live view not available", the stream is not
  reopened after DELIVERED. A pure reducer (`trackingState.ts`) turns `snapshot` / `location` / `status` events into state; the panel draws
  the trail as a small SVG (no map service) and a progress bar.
- **Dev helpers:** `npm run mock` starts a fake gateway (`dev/mock-gateway.mjs`) so the UI can be tried and demoed without the Java services.
- **Docker:** multi-stage `Dockerfile` (node build, nginx serve with SPA fallback) and a `frontend` service in compose (profile `apps`, port 5173).

## How to run
```
cd frontend && npm install
npm test                       # 57 tests
npm run dev                    # UI on http://localhost:5173 (gateway on :8080)
npm run mock                   # optional fake backend on :8080
docker compose --profile apps up -d --build    # whole stack incl. the frontend on :5173
```
Test users: register in the UI (role CUSTOMER). To act as courier or restaurant owner use the curl flows of the earlier smoke scripts.

## Test overview (57)
`cartReducer` 8, `trackingState` 8, `client` 10 (headers, problem mapping, 204, network error, refresh, shared refresh, failed refresh),
`CartPage` 7 (empty, edit/remove, signed out, idempotency key, retry reuses key, changed cart gets new key, double click, field errors),
`MenuPage` 5, `AuthPage` 5, `OrderPage` 7 (status/timeline, read-model lag, cancel, no cancel when on the way, live stream with token header,
stream refused, stream not reopened after delivery), list pages 6 (restaurants search, orders, paging, notifications).

## Decisions and trade-offs
- **Tokens in `localStorage`:** simple and survives reloads, but any XSS can read them. The alternative (httpOnly cookie for the refresh token, access
  token in memory) is safer but needs CSRF protection and changes the auth service. Documented as a known trade-off; the app has no `dangerouslySetInnerHTML`.
- **TanStack Query for server state, a reducer for the cart, no global store:** server data is cached and refetched by the library; only the cart is
  client-owned state. Fewer moving parts than Redux.
- **Polling plus streaming:** the read model (status, timeline) is polled because it has no push channel; courier movement is pushed. A status event
  from the stream triggers an immediate refetch, so the two views agree within a moment.
- **No map library:** the trail is plotted relative to its own bounding box, because the API has no restaurant/customer coordinates for the customer view.
  A real map (Leaflet or Google Maps) is a drop-in replacement for `TrackingPanel`.
- **API address baked in at build time (`VITE_API_URL`):** it is public by nature (the browser calls the gateway); no secrets are in the bundle.
- **Server stays the authority:** prices are not sent by the client (the order API reads them from the catalog), the cart total is only a display value.
- **Tailwind classes inline, no component library:** fastest way to a consistent, accessible UI for a portfolio; accessibility basics are covered
  (labels, `role="alert"`, `role="status"`, keyboard-usable controls).

## Interview talking points
- Idempotent checkout from the client: why the key belongs to the intended order, not to the click.
- Why `EventSource` cannot be used with JWT and what to do instead; reconnect with a snapshot-first protocol.
- Single-flight token refresh (several requests failing at once must share one refresh) and why a stale token must not trigger another one.
- Eventual consistency visible in the UI: read-model lag handled with retry and refetch-on-event.
- Testing with MSW: the same fake API for unit tests and (via `mock-gateway.mjs`) for demos.
- XSS vs CSRF trade-off for token storage.

## Not done (planned)
- Role-specific UIs (courier app, restaurant owner dashboard, admin), a real map, i18n, offline support, E2E tests (Playwright) in the repo.
- Accessibility audit and responsive polish beyond the basics.
- The AI features (chat assistant, semantic search UI, review summaries) arrive with the AI phases (8-10).
