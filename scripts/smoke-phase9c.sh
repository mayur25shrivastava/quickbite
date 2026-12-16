#!/usr/bin/env bash
# Smoke test for Phase 9c: recommendations (menu + order events -> candidates -> model rerank) and the evaluation harness.
#
#   docker compose --profile apps up -d --build
#   ./scripts/smoke-phase9c.sh
#
# Optional: GATEWAY_URL (default http://localhost:8080). Optional: SMOKE_ADMIN_EMAIL and SMOKE_ADMIN_PASSWORD (the bootstrap admin of
# auth-service, see .env.example) to also run the evaluation suites; without them those checks are skipped.
# Needs bash and curl. Exit code 0 = all checks passed. Uses the default MOCK model.

set -u

GATEWAY_URL="${GATEWAY_URL:-http://localhost:8080}"
PASSWORD="Password123"
STAMP="$(date +%s)-$RANDOM"
PASS=0
FAIL=0

ok()   { echo "  PASS  $1"; PASS=$((PASS + 1)); }
bad()  { echo "  FAIL  $1"; FAIL=$((FAIL + 1)); }
check() { if [ "$2" = "$3" ]; then ok "$1 ($3)"; else bad "$1 (expected $2, got $3)"; fi; }
contains() { case "$3" in *"$2"*) ok "$1";; *) bad "$1 (not found: $2)";; esac; }
lacks() { case "$3" in *"$2"*) bad "$1 (found: $2)";; *) ok "$1";; esac; }
json_field() { printf '%s' "$2" | sed -n -E "s/.*\"$1\":\"([^\"]*)\".*/\1/p" | head -n 1; }
json_number() { printf '%s' "$2" | sed -n -E "s/.*\"$1\":([0-9.]+).*/\1/p" | head -n 1; }
new_uuid() { cat /proc/sys/kernel/random/uuid 2>/dev/null || uuidgen; }
status() { curl -s -o /dev/null -w '%{http_code}' "$@"; }
register_and_login() { # <email> <role>
  curl -s -o /dev/null -X POST "$GATEWAY_URL/api/auth/register" -H 'Content-Type: application/json' \
    -d "{\"email\":\"$1\",\"password\":\"$PASSWORD\",\"role\":\"$2\"}"
  json_field accessToken "$(curl -s -X POST "$GATEWAY_URL/api/auth/login" -H 'Content-Type: application/json' \
    -d "{\"email\":\"$1\",\"password\":\"$PASSWORD\"}")"
}

echo "Smoke test: gateway $GATEWAY_URL"
OWNER="$(register_and_login "owner9c-$STAMP@example.com" RESTAURANT_OWNER)"
CUSTOMER="$(register_and_login "customer9c-$STAMP@example.com" CUSTOMER)"
NEWBIE="$(register_and_login "newbie9c-$STAMP@example.com" CUSTOMER)"
if [ -z "$OWNER" ] || [ -z "$CUSTOMER" ] || [ -z "$NEWBIE" ]; then echo "  FAIL  could not log in through the gateway. Is the stack up?"; exit 1; fi

echo
echo "0. Set-up: a restaurant with three dishes (the menu events feed the recommendation catalog)"
CUISINE="smoke9c$RANDOM"
RESTAURANT_ID="$(json_field id "$(curl -s -X POST "$GATEWAY_URL/api/catalog/restaurants" -H "Authorization: Bearer $OWNER" \
  -H 'Content-Type: application/json' -d "{\"name\":\"Recs Kitchen $STAMP\",\"cuisine\":\"$CUISINE\",\"address\":\"1 Test Street\"}")")"
add_item() { # <name> <category>
  json_field id "$(curl -s -X POST "$GATEWAY_URL/api/catalog/restaurants/$RESTAURANT_ID/menu-items" -H "Authorization: Bearer $OWNER" \
    -H 'Content-Type: application/json' -d "{\"name\":\"$1\",\"price\":\"7.50\",\"category\":\"$2\",\"initialStock\":50}")"
}
PIZZA_ID="$(add_item "Smoke Pizza" main)"
add_item "Smoke Pasta" main > /dev/null
add_item "Smoke Soup" soup > /dev/null
if [ -z "$RESTAURANT_ID" ] || [ -z "$PIZZA_ID" ]; then echo "  FAIL  restaurant or items not created"; exit 1; fi
ok "restaurant and three dishes"

echo
echo "1. A customer who ordered a dish gets similar dishes, not the same one"
ORDER="$(curl -s -X POST "$GATEWAY_URL/api/orders" -H "Authorization: Bearer $CUSTOMER" -H "Idempotency-Key: smoke9c-$(new_uuid)" \
  -H 'Content-Type: application/json' \
  -d "{\"restaurantId\":\"$RESTAURANT_ID\",\"items\":[{\"itemId\":\"$PIZZA_ID\",\"qty\":1}],\"deliveryAddress\":\"12 Lake Road\",\"paymentMethod\":\"tok_success\"}")"
[ -n "$(json_field id "$ORDER")" ] && ok "order placed" || bad "order not placed: $ORDER"
RECS=""
for i in $(seq 1 30); do
  RECS="$(curl -s "$GATEWAY_URL/api/ai/recommendations?limit=3" -H "Authorization: Bearer $CUSTOMER")"
  case "$RECS" in *"Smoke Pasta"*) break;; esac
  sleep 2
done
contains "the same-category dish is recommended" "Smoke Pasta" "$RECS"
lacks "the ordered dish is not recommended" "Smoke Pizza" "$RECS"
contains "answer says where it came from" '"source":"LLM"' "$RECS"
contains "every dish has a reason" '"reason":"' "$RECS"

echo
echo "2. A new customer gets popular dishes (no model call)"
contains "popular fallback" '"source":"POPULAR"' "$(curl -s "$GATEWAY_URL/api/ai/recommendations" -H "Authorization: Bearer $NEWBIE")"

echo
echo "3. Access and validation"
check "no token" 401 "$(status "$GATEWAY_URL/api/ai/recommendations")"
check "limit 0" 400 "$(status "$GATEWAY_URL/api/ai/recommendations?limit=0" -H "Authorization: Bearer $CUSTOMER")"
check "customers cannot run evaluations" 403 "$(status -X POST "$GATEWAY_URL/api/ai/admin/evals/run" -H "Authorization: Bearer $CUSTOMER" \
  -H 'Content-Type: application/json' -d '{"suite":"rag"}')"

echo
echo "4. Evaluation harness (needs SMOKE_ADMIN_EMAIL / SMOKE_ADMIN_PASSWORD)"
if [ -n "${SMOKE_ADMIN_EMAIL:-}" ] && [ -n "${SMOKE_ADMIN_PASSWORD:-}" ]; then
  ADMIN="$(json_field accessToken "$(curl -s -X POST "$GATEWAY_URL/api/auth/login" -H 'Content-Type: application/json' \
    -d "{\"email\":\"$SMOKE_ADMIN_EMAIL\",\"password\":\"$SMOKE_ADMIN_PASSWORD\"}")")"
  if [ -z "$ADMIN" ]; then
    bad "admin login failed"
  else
    run_suite() { curl -s -X POST "$GATEWAY_URL/api/ai/admin/evals/run" -H "Authorization: Bearer $ADMIN" \
      -H 'Content-Type: application/json' -d "{\"suite\":\"$1\"}"; }
    RERANK="$(run_suite rerank)"; echo "        rerank: $RERANK" | cut -c1-200
    check "rerank score with the shipped prompt (mock)" 1.0000 "$(json_number score "$RERANK")"
    TRIAGE="$(run_suite triage)"
    check "triage score (mock; one known miss)" 0.8750 "$(json_number score "$TRIAGE")"
    check "rag score (mock)" 1.0000 "$(run_suite rag | sed -n -E 's/.*"score":([0-9.]+).*/\1/p')"
    contains "runs are listed" '"suite":"rerank"' "$(curl -s "$GATEWAY_URL/api/ai/admin/evals?suite=rerank" -H "Authorization: Bearer $ADMIN")"
  fi
else
  echo "  SKIP  set SMOKE_ADMIN_EMAIL and SMOKE_ADMIN_PASSWORD to run the evaluation suites"
fi

echo
echo "Result: $PASS passed, $FAIL failed"
[ "$FAIL" = "0" ]
