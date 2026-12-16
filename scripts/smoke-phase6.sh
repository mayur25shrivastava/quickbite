#!/usr/bin/env bash
# Smoke test for Phase 6: notifications. Placing an order produces the right notifications, once each.
#
#   docker compose --profile apps up -d --build
#   ./scripts/smoke-phase6.sh
#
# Optional: GATEWAY_URL (default http://localhost:8080). Needs only bash and curl.
# Works with SAGA_MODE=choreography and SAGA_MODE=orchestration. Exit code is 0 when every check passes.

set -u

GATEWAY_URL="${GATEWAY_URL:-http://localhost:8080}"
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
new_uuid() { cat /proc/sys/kernel/random/uuid 2>/dev/null || uuidgen; }

register_and_login() { # <email> <role> -> access token
  curl -s -o /dev/null -X POST "$GATEWAY_URL/api/auth/register" -H 'Content-Type: application/json' \
    -d "{\"email\":\"$1\",\"password\":\"$PASSWORD\",\"role\":\"$2\"}"
  json_field accessToken "$(curl -s -X POST "$GATEWAY_URL/api/auth/login" -H 'Content-Type: application/json' \
    -d "{\"email\":\"$1\",\"password\":\"$PASSWORD\"}")"
}

place_order() { # <payment token> -> order id
  json_field id "$(curl -s -X POST "$GATEWAY_URL/api/orders" -H "Authorization: Bearer $CUSTOMER_TOKEN" \
    -H "Idempotency-Key: smoke6-$(new_uuid)" -H 'Content-Type: application/json' \
    -d "{\"restaurantId\":\"$RESTAURANT_ID\",\"items\":[{\"itemId\":\"$ITEM_ID\",\"qty\":1}],\"deliveryAddress\":\"12 Lake Road\",\"paymentMethod\":\"$1\"}")"
}

history() { curl -s "$GATEWAY_URL/api/notifications?size=50" -H "Authorization: Bearer ${1:-$CUSTOMER_TOKEN}"; }

# occurrences <text> <pattern>: how many times the pattern appears in the text
occurrences() { printf '%s' "$1" | grep -o "$2" | wc -l | tr -d ' '; }

# wait_for_title <title> <seconds>: 0 when the customer's history contains the title
wait_for_title() {
  local i
  for i in $(seq 1 "$2"); do
    if history | grep -q "\"title\":\"$1\""; then return 0; fi
    sleep 1
  done
  return 1
}

echo "Smoke test: gateway $GATEWAY_URL"
echo

OWNER_TOKEN="$(register_and_login "owner6-$STAMP@example.com" RESTAURANT_OWNER)"
CUSTOMER_TOKEN="$(register_and_login "customer6-$STAMP@example.com" CUSTOMER)"
OTHER_TOKEN="$(register_and_login "other6-$STAMP@example.com" CUSTOMER)"
if [ -z "$OWNER_TOKEN" ] || [ -z "$CUSTOMER_TOKEN" ] || [ -z "$OTHER_TOKEN" ]; then
  echo "FAIL  could not register/login test users through the gateway. Is the stack up?"
  exit 1
fi

RESTAURANT_ID="$(json_field id "$(curl -s -X POST "$GATEWAY_URL/api/catalog/restaurants" \
  -H "Authorization: Bearer $OWNER_TOKEN" -H 'Content-Type: application/json' \
  -d "{\"name\":\"Notify Diner $STAMP\",\"cuisine\":\"smoke\",\"address\":\"1 Test Street\"}")")"
ITEM_ID="$(json_field id "$(curl -s -X POST "$GATEWAY_URL/api/catalog/restaurants/$RESTAURANT_ID/menu-items" \
  -H "Authorization: Bearer $OWNER_TOKEN" -H 'Content-Type: application/json' \
  -d '{"name":"Notify Burger","price":"7.50","category":"main","initialStock":10}')")"
if [ -z "$RESTAURANT_ID" ] || [ -z "$ITEM_ID" ]; then
  echo "FAIL  could not create the restaurant and item"
  exit 1
fi

echo "1. The history needs a token"
check "GET /api/notifications without a token" 401 "$(curl -s -o /dev/null -w '%{http_code}' "$GATEWAY_URL/api/notifications")"

echo
echo "2. A paid order: placed, confirmed, payment received"
ORDER_OK="$(place_order tok_success)"
check "order accepted" true "$([ -n "$ORDER_OK" ] && echo true || echo false)"
wait_for_title "Order confirmed" 60 && echo "  PASS  'Order confirmed' arrived" && PASS=$((PASS + 1)) || { echo "  FAIL  no 'Order confirmed' notification after 60 s (docker compose logs notification-service)"; FAIL=$((FAIL + 1)); }
sleep 3   # give a duplicate (if there were one) time to show up
HISTORY="$(history)"
check "'Order placed' once" 1 "$(occurrences "$HISTORY" '"title":"Order placed"')"
check "'Order confirmed' twice (email + push)" 2 "$(occurrences "$HISTORY" '"title":"Order confirmed"')"
check "'Payment received' once (email)" 1 "$(occurrences "$HISTORY" '"title":"Payment received"')"

echo
echo "3. A declined payment: payment failed, order cancelled"
ORDER_BAD="$(place_order tok_declined)"
wait_for_title "Payment failed" 60 && echo "  PASS  'Payment failed' arrived" && PASS=$((PASS + 1)) || { echo "  FAIL  no 'Payment failed' notification"; FAIL=$((FAIL + 1)); }
wait_for_title "Order cancelled" 60 && echo "  PASS  'Order cancelled' arrived" && PASS=$((PASS + 1)) || { echo "  FAIL  no 'Order cancelled' notification"; FAIL=$((FAIL + 1)); }
sleep 3
HISTORY="$(history)"
check "'Order cancelled' twice (email + push), not more" 2 "$(occurrences "$HISTORY" '"title":"Order cancelled"')"

echo
echo "4. Nobody sees someone else's notifications"
check "another customer's history is empty" 0 "$(occurrences "$(history "$OTHER_TOKEN")" '"title"')"

echo
echo "Passed: $PASS  Failed: $FAIL"
[ "$FAIL" -eq 0 ]
