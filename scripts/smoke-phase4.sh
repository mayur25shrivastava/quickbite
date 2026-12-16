#!/usr/bin/env bash
# Smoke test for Phase 4: the order saga across catalog, payment and order service (choreography over Kafka).
#
#   docker compose --profile apps up -d --build
#   INTERNAL_API_KEY=<value from .env> ./scripts/smoke-phase4.sh
#
# Optional: GATEWAY_URL (default http://localhost:8080), CATALOG_URL (default http://localhost:8082).
# Without INTERNAL_API_KEY the stock checks are skipped. Needs only bash and curl.
# Exit code is 0 when every check passes.

set -u

GATEWAY_URL="${GATEWAY_URL:-http://localhost:8080}"
CATALOG_URL="${CATALOG_URL:-http://localhost:8082}"
INTERNAL_API_KEY="${INTERNAL_API_KEY:-}"
PASSWORD="Password123"
STAMP="$(date +%s)-$RANDOM"

PASS=0
FAIL=0

check() { # <description> <expected> <actual>
  if [ "$2" = "$3" ]; then
    echo "  PASS  $1 ($3)"
    PASS=$((PASS + 1))
  else
    echo "  FAIL  $1 (expected $2, got $3)"
    FAIL=$((FAIL + 1))
  fi
}

json_field() { printf '%s' "$2" | sed -n -E "s/.*\"$1\":\"([^\"]*)\".*/\1/p" | head -n 1; }
json_number() { printf '%s' "$2" | sed -n -E "s/.*\"$1\":([0-9]+).*/\1/p" | head -n 1; }
new_uuid() { cat /proc/sys/kernel/random/uuid 2>/dev/null || uuidgen; }

register_and_login() { # <email> <role> -> access token
  curl -s -o /dev/null -X POST "$GATEWAY_URL/api/auth/register" -H 'Content-Type: application/json' \
    -d "{\"email\":\"$1\",\"password\":\"$PASSWORD\",\"role\":\"$2\"}"
  local body
  body="$(curl -s -X POST "$GATEWAY_URL/api/auth/login" -H 'Content-Type: application/json' \
    -d "{\"email\":\"$1\",\"password\":\"$PASSWORD\"}")"
  json_field accessToken "$body"
}

# place_order <qty> <payment token> -> order id (empty if it failed)
place_order() {
  local body
  body="$(curl -s -X POST "$GATEWAY_URL/api/orders" -H "Authorization: Bearer $CUSTOMER_TOKEN" \
    -H "Idempotency-Key: smoke4-$(new_uuid)" -H 'Content-Type: application/json' \
    -d "{\"restaurantId\":\"$RESTAURANT_ID\",\"items\":[{\"itemId\":\"$ITEM_ID\",\"qty\":$1}],\"deliveryAddress\":\"12 Lake Road\",\"paymentMethod\":\"$2\"}")"
  json_field id "$body"
}

# wait_for_status <orderId> <STATUS> <seconds> -> 0 if the order reaches that status in time
wait_for_status() {
  local i body
  for i in $(seq 1 "$3"); do
    body="$(curl -s "$GATEWAY_URL/api/orders/$1" -H "Authorization: Bearer $CUSTOMER_TOKEN")"
    if [ "$(json_field status "$body")" = "$2" ]; then return 0; fi
    sleep 1
  done
  return 1
}

order_status() { json_field status "$(curl -s "$GATEWAY_URL/api/orders/$1" -H "Authorization: Bearer $CUSTOMER_TOKEN")"; }

stock_field() { # <availableQty|reservedQty>
  json_number "$1" "$(curl -s "$CATALOG_URL/internal/inventory/items/$ITEM_ID" -H "X-Internal-Api-Key: $INTERNAL_API_KEY")"
}

# wait_for_stock <availableQty|reservedQty> <expected> <seconds>
wait_for_stock() {
  local i
  for i in $(seq 1 "$3"); do
    if [ "$(stock_field "$1")" = "$2" ]; then return 0; fi
    sleep 1
  done
  return 1
}

echo "Smoke test: gateway $GATEWAY_URL"
echo

OWNER_TOKEN="$(register_and_login "owner4-$STAMP@example.com" RESTAURANT_OWNER)"
CUSTOMER_TOKEN="$(register_and_login "customer4-$STAMP@example.com" CUSTOMER)"
if [ -z "$OWNER_TOKEN" ] || [ -z "$CUSTOMER_TOKEN" ]; then
  echo "FAIL  could not register/login test users through the gateway. Is the stack up?"
  exit 1
fi

echo "0. Set-up: a restaurant with one menu item and 5 pieces in stock"
RESTAURANT_BODY="$(curl -s -X POST "$GATEWAY_URL/api/catalog/restaurants" \
  -H "Authorization: Bearer $OWNER_TOKEN" -H 'Content-Type: application/json' \
  -d "{\"name\":\"Saga Smoke Diner $STAMP\",\"cuisine\":\"smoke\",\"address\":\"1 Test Street\"}")"
RESTAURANT_ID="$(json_field id "$RESTAURANT_BODY")"
ITEM_BODY="$(curl -s -X POST "$GATEWAY_URL/api/catalog/restaurants/$RESTAURANT_ID/menu-items" \
  -H "Authorization: Bearer $OWNER_TOKEN" -H 'Content-Type: application/json' \
  -d '{"name":"Saga Burger","price":"7.50","category":"main","initialStock":5}')"
ITEM_ID="$(json_field id "$ITEM_BODY")"
if [ -z "$RESTAURANT_ID" ] || [ -z "$ITEM_ID" ]; then
  echo "  FAIL  could not create the restaurant or menu item. $RESTAURANT_BODY $ITEM_BODY"
  exit 1
fi
echo "  restaurant $RESTAURANT_ID, item $ITEM_ID"

echo
echo "1. Happy path: stock reserved -> payment completed -> order CONFIRMED"
ORDER_OK="$(place_order 2 tok_success)"
check "order accepted" true "$([ -n "$ORDER_OK" ] && echo true || echo false)"
if wait_for_status "$ORDER_OK" CONFIRMED 60; then
  echo "  PASS  order reached CONFIRMED"; PASS=$((PASS + 1))
else
  echo "  FAIL  order is $(order_status "$ORDER_OK"), expected CONFIRMED (check: docker compose logs catalog-service payment-service order-service)"; FAIL=$((FAIL + 1))
fi
if [ -n "$INTERNAL_API_KEY" ]; then
  check "2 pieces are reserved" 2 "$(stock_field reservedQty)"
  check "3 pieces are still available" 3 "$(stock_field availableQty)"
fi

echo
echo "2. Payment declined: the order is CANCELLED and the stock comes back (compensation)"
ORDER_DECLINED="$(place_order 1 tok_declined)"
if wait_for_status "$ORDER_DECLINED" CANCELLED 60; then
  echo "  PASS  order reached CANCELLED"; PASS=$((PASS + 1))
else
  echo "  FAIL  order is $(order_status "$ORDER_DECLINED"), expected CANCELLED"; FAIL=$((FAIL + 1))
fi
if [ -n "$INTERNAL_API_KEY" ]; then
  if wait_for_stock availableQty 3 30; then
    echo "  PASS  stock released (available is back to 3)"; PASS=$((PASS + 1))
  else
    echo "  FAIL  available stock is $(stock_field availableQty), expected 3"; FAIL=$((FAIL + 1))
  fi
fi

echo
echo "3. Not enough stock: the order is REJECTED"
ORDER_REJECTED="$(place_order 4 tok_success)"
if wait_for_status "$ORDER_REJECTED" REJECTED 60; then
  echo "  PASS  order reached REJECTED"; PASS=$((PASS + 1))
else
  echo "  FAIL  order is $(order_status "$ORDER_REJECTED"), expected REJECTED"; FAIL=$((FAIL + 1))
fi

echo
echo "4. Temporary gateway error (tok_flaky): the retry topic delivers it again, then it succeeds (takes ~10 s)"
ORDER_FLAKY="$(place_order 1 tok_flaky)"
if wait_for_status "$ORDER_FLAKY" CONFIRMED 120; then
  echo "  PASS  order reached CONFIRMED after a retry"; PASS=$((PASS + 1))
else
  echo "  FAIL  order is $(order_status "$ORDER_FLAKY"), expected CONFIRMED"; FAIL=$((FAIL + 1))
fi

echo
echo "5. Customer cancels a CONFIRMED order: refused (only PENDING orders can be cancelled)"
check "cancel a confirmed order" 409 "$(curl -s -o /dev/null -w '%{http_code}' -X POST "$GATEWAY_URL/api/orders/$ORDER_OK/cancel" \
  -H "Authorization: Bearer $CUSTOMER_TOKEN")"

echo
echo "Manual check: a payment that can never succeed ends in the dead-letter topic"
echo "  ORDER=\$(curl -s -X POST $GATEWAY_URL/api/orders ... \"paymentMethod\":\"tok_timeout\" ...)   # stays PENDING"
echo "  # after about 40 s (retries after 5 s and 30 s):"
echo "  ./scripts/dlq-inspect.sh"

echo
echo "Result: $PASS passed, $FAIL failed"
[ "$FAIL" -eq 0 ]
