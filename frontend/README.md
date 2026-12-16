# QuickBite frontend

React 19, Vite, TypeScript (strict), Tailwind CSS 4, React Router, TanStack Query. No UI kit: plain components.

```bash
npm install
cp .env.example .env     # VITE_API_URL = the gateway, default http://localhost:8080
npm run dev              # http://localhost:5173 (the gateway allows this origin for CORS)
npm test                 # Vitest + React Testing Library + MSW (no backend needed)
npm run typecheck        # tsc --noEmit
npm run build            # type check + production bundle in dist/
npm run mock             # fake gateway on :8080 (any login works; orders move through the lifecycle by themselves)
```

## Structure

```
src/api/         client.ts (fetch wrapper: Bearer token, one shared refresh on 401, problem+json -> ApiError)
                 endpoints.ts (one function per API call), types.ts (shapes of the JSON)
src/auth/        AuthContext (session, tokens in localStorage)
src/cart/        cartReducer.ts (pure logic, one restaurant per cart), CartContext (persists the cart)
src/hooks/       useOrderTracking.ts (SSE over fetch), trackingState.ts (pure reducer for the events)
src/pages/       Restaurants, Menu, Cart (+ checkout), Orders, Order (status, live tracking), Notifications, Auth, Support
src/components/  Layout, RequireAuth, ErrorMessage, Pager, TrackingPanel, format helpers
src/components/ai/  ChatWidget, RecommendationsPanel, ReviewSummaryCard, ReviewForm, ticketText
src/test/        MSW server, render helpers (whole app with providers)
dev/             mock-gateway.mjs
```

## Things worth knowing
- **Idempotent checkout:** one `Idempotency-Key` per intended order; it is reused when the same cart is submitted again
  (double click, timeout, "try again"), and replaced when the cart, address or payment changes.
- **Live tracking:** `fetch` streaming through `@microsoft/fetch-event-source`, because the browser `EventSource` cannot send
  the `Authorization` header. Reconnects automatically; each connection starts with a snapshot.
- **Read model lag:** a just-placed order can be "not found" on the read side for a moment; the order page retries.
- **Money:** the cart adds prices in whole paise to avoid floating point errors; the server stays the authority on prices.
- **AI widgets (Phase 10):** chat (floating button, signed in), recommendations (top of the restaurant list), review summary (menu page),
  review form (delivered orders), support tickets (`/support`, polls every 2 s while a ticket is OPEN). Model output is always
  rendered as text, never HTML. A failing AI feature disappears quietly (recommendations, summary) or shows a plain message (chat,
  forms); it never blocks ordering. Internal codes (SENSITIVE, LOW_CONFIDENCE...) are mapped to friendly sentences in `ticketText.ts`.
