#!/usr/bin/env bash
# Smoke test for Phase 5b: the saga orchestrator.
#
#   SAGA_MODE=orchestration SAGA_STEP_TIMEOUT=PT15S docker compose --profile apps up -d --build
#   SAGA_MODE=orchestration SAGA_STEP_TIMEOUT=PT15S INTERNAL_API_KEY=<value from .env> ./scripts/smoke-phase5b.sh
#
# Part 1 runs the Phase 4 flows (happy path, declined payment, out of stock). They must behave the SAME in both modes:
# the saga style is an implementation detail.
# Part 2 (orchestration only, needs `docker compose` on this machine): payment-service is stopped while an order is
# placed. With choreography that order would stay PENDING forever. The orchestrator times out, cancels the order and,
# when payment-service is started again, refunds the late charge and releases the stock.
#
# Optional: GATEWAY_URL (default http://localhost:8080), CATALOG_URL (default http://localhost:8082),
# SAGA_STEP_TIMEOUT_SECONDS (default 15, must match SAGA_STEP_TIMEOUT used to start the stack).
# Exit code is 0 when every check passes.

set -u

HERE="$(cd "$(dirname "$0")" && pwd)"
SAGA_MODE="${SAGA_MODE:-choreography}"
TIMEOUT_SECONDS="${SAGA_STEP_TIMEOUT_SECONDS:-15}"

echo "=== Part 1: the Phase 4 flows (mode: $SAGA_MODE) ==="
"$HERE/smoke-phase4.sh"
PART1=$?

if [ "$SAGA_MODE" != "orchestration" ]; then
  echo
  echo "Part 2 skipped: it only applies to SAGA_MODE=orchestration."
  exit "$PART1"
fi
if ! command -v docker >/dev/null 2>&1; then
  echo
  echo "Part 2 skipped: docker is not available on this machine. To do it by hand, see PHASE_5B_NOTES.md."
  exit "$PART1"
fi

GATEWAY_URL="${GATEWAY_URL:-http://localhost:8080}"
CATALOG_URL="${CATALOG_URL:-http://localhost:8082}"
INTERNAL_API_KEY="${INTERNAL_API_KEY:-}"
PASSWORD="Password123"
STAMP="$(date +%s)-$RANDOM"
PASS=0
FAIL=0

json_field() { printf '%s' "$2" | sed -n -E "s/.*\"$1\":\"([^\"]*)\".*/\1/p" | head -n 1; }
json_number() { printf '%s' "$2" | sed -n -E "s/.*\"$1\":([0-9]+).*/\1/p" | head -n 1; }
new_uuid() { cat /proc/sys/kernel/random/uuid 2>/dev/null || uuidgen; }

register_and_login() { # <email> <role> -> access token
  curl -s -o /dev/null -X POST "$GATEWAY_URL/api/auth/register" -H 'Content-Type: application/json' \
    -d "{\"email\":\"$1\",\"password\":\"$PASSWORD\",\"role\":\"$2\"}"
  json_field accessToken "$(curl -s -X POST "$GATEWAY_URL/api/auth/login" -H 'Content-Type: application/json' \
    -d "{\"email\":\"$1\",\"password\":\"$PASSWORD\"}")"
}

order_status() { json_field status "$(curl -s "$GATEWAY_URL/api/orders/$1" -H "Authorization: Bearer $CUSTOMER_TOKEN")"; }

wait_for_status() { # <orderId> <STATUS> <seconds>
  local i
  for i in $(seq 1 "$3"); do
    if [ "$(order_status "$1")" = "$2" ]; then return 0; fi
    sleep 1
  done
  return 1
}

stock_field() { json_number "$1" "$(curl -s "$CATALOG_URL/internal/inventory/items/$ITEM_ID" -H "X-Internal-Api-Key: $INTERNAL_API_KEY")"; }

pass() { echo "  PASS  $1"; PASS=$((PASS + 1)); }
fail() { echo "  FAIL  $1"; FAIL=$((FAIL + 1)); }

echo
echo "=== Part 2: payment-service goes down in the middle of a saga ==="
OWNER_TOKEN="$(register_and_login "owner5b-$STAMP@example.com" RESTAURANT_OWNER)"
CUSTOMER_TOKEN="$(register_and_login "customer5b-$STAMP@example.com" CUSTOMER)"
RESTAURANT_ID="$(json_field id "$(curl -s -X POST "$GATEWAY_URL/api/catalog/restaurants" \
  -H "Authorization: Bearer $OWNER_TOKEN" -H 'Content-Type: application/json' \
  -d "{\"name\":\"Orchestrator Diner $STAMP\",\"cuisine\":\"smoke\",\"address\":\"1 Test Street\"}")")"
ITEM_ID="$(json_field id "$(curl -s -X POST "$GATEWAY_URL/api/catalog/restaurants/$RESTAURANT_ID/menu-items" \
  -H "Authorization: Bearer $OWNER_TOKEN" -H 'Content-Type: application/json' \
  -d '{"name":"Orchestrator Burger","price":"7.50","category":"main","initialStock":5}')")"
if [ -z "$RESTAURANT_ID" ] || [ -z "$ITEM_ID" ]; then
  echo "  FAIL  could not set up the restaurant and item"
  exit 1
fi

echo "Stopping payment-service ..."
docker compose stop payment-service >/dev/null 2>&1 || { echo "  FAIL  could not stop payment-service (run from the project folder)"; exit 1; }

ORDER_ID="$(json_field id "$(curl -s -X POST "$GATEWAY_URL/api/orders" -H "Authorization: Bearer $CUSTOMER_TOKEN" \
  -H "Idempotency-Key: smoke5b-$(new_uuid)" -H 'Content-Type: application/json' \
  -d "{\"restaurantId\":\"$RESTAURANT_ID\",\"items\":[{\"itemId\":\"$ITEM_ID\",\"qty\":2}],\"deliveryAddress\":\"12 Lake Road\",\"paymentMethod\":\"tok_success\"}")")"
if [ -z "$ORDER_ID" ]; then
  echo "  FAIL  order was not accepted"
  docker compose start payment-service >/dev/null 2>&1
  exit 1
fi

sleep 5
if [ "$(order_status "$ORDER_ID")" = "PENDING" ]; then pass "while payment-service is down the order waits (PENDING)"; else fail "order is $(order_status "$ORDER_ID"), expected PENDING"; fi

echo "Waiting for the step timeout ($TIMEOUT_SECONDS s) ..."
if wait_for_status "$ORDER_ID" CANCELLED $((TIMEOUT_SECONDS + 40)); then
  pass "the orchestrator timed out the payment step and CANCELLED the order"
else
  fail "order is $(order_status "$ORDER_ID"), expected CANCELLED after the timeout"
fi

echo "Starting payment-service again: it now sees the late ChargePayment and then the RefundPayment ..."
docker compose start payment-service >/dev/null 2>&1
if [ -n "$INTERNAL_API_KEY" ]; then
  RESTORED=0
  for _ in $(seq 1 90); do
    if [ "$(stock_field availableQty)" = "5" ]; then RESTORED=1; break; fi
    sleep 1
  done
  if [ "$RESTORED" = "1" ]; then pass "compensation finished: the stock is back to 5 available"; else fail "available stock is $(stock_field availableQty), expected 5"; fi
else
  echo "  (INTERNAL_API_KEY not set: stock check skipped. Look for 'CANCELLED' in: docker compose exec postgres psql -U quickbite -d orders_db -c 'select * from saga_instances')"
fi

echo
echo "Part 2 passed: $PASS  failed: $FAIL"
[ "$PART1" -eq 0 ] && [ "$FAIL" -eq 0 ]
