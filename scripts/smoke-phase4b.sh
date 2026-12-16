#!/usr/bin/env bash
# Smoke test for Phase 4b: delivery. A confirmed order gets a courier, who picks it up and delivers it.
#
#   docker compose --profile apps up -d --build
#   INTERNAL_API_KEY=<value from .env> ./scripts/smoke-phase4b.sh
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
status() { curl -s -o /dev/null -w '%{http_code}' "$@"; }

register_and_login() { # <email> <role> -> access token
  curl -s -o /dev/null -X POST "$GATEWAY_URL/api/auth/register" -H 'Content-Type: application/json' \
    -d "{\"email\":\"$1\",\"password\":\"$PASSWORD\",\"role\":\"$2\"}"
  local body
  body="$(curl -s -X POST "$GATEWAY_URL/api/auth/login" -H 'Content-Type: application/json' \
    -d "{\"email\":\"$1\",\"password\":\"$PASSWORD\"}")"
  json_field accessToken "$body"
}

order_status() { json_field status "$(curl -s "$GATEWAY_URL/api/orders/$1" -H "Authorization: Bearer $CUSTOMER_TOKEN")"; }

# wait_for_status <orderId> <STATUS> <seconds>
wait_for_status() {
  local i
  for i in $(seq 1 "$3"); do
    if [ "$(order_status "$1")" = "$2" ]; then return 0; fi
    sleep 1
  done
  return 1
}

echo "Smoke test: gateway $GATEWAY_URL"
echo

OWNER_TOKEN="$(register_and_login "owner4b-$STAMP@example.com" RESTAURANT_OWNER)"
CUSTOMER_TOKEN="$(register_and_login "customer4b-$STAMP@example.com" CUSTOMER)"
COURIER_TOKEN="$(register_and_login "courier4b-$STAMP@example.com" COURIER)"
OTHER_COURIER_TOKEN="$(register_and_login "courier4b-other-$STAMP@example.com" COURIER)"
if [ -z "$OWNER_TOKEN" ] || [ -z "$CUSTOMER_TOKEN" ] || [ -z "$COURIER_TOKEN" ] || [ -z "$OTHER_COURIER_TOKEN" ]; then
  echo "FAIL  could not register/login test users through the gateway. Is the stack up?"
  exit 1
fi

echo "0. Set-up: restaurant, menu item, and a confirmed order (stock reserved, payment completed)"
RESTAURANT_BODY="$(curl -s -X POST "$GATEWAY_URL/api/catalog/restaurants" \
  -H "Authorization: Bearer $OWNER_TOKEN" -H 'Content-Type: application/json' \
  -d "{\"name\":\"Delivery Smoke Diner $STAMP\",\"cuisine\":\"smoke\",\"address\":\"1 Test Street\"}")"
RESTAURANT_ID="$(json_field id "$RESTAURANT_BODY")"
ITEM_BODY="$(curl -s -X POST "$GATEWAY_URL/api/catalog/restaurants/$RESTAURANT_ID/menu-items" \
  -H "Authorization: Bearer $OWNER_TOKEN" -H 'Content-Type: application/json' \
  -d '{"name":"Delivery Burger","price":"7.50","category":"main","initialStock":5}')"
ITEM_ID="$(json_field id "$ITEM_BODY")"
if [ -z "$RESTAURANT_ID" ] || [ -z "$ITEM_ID" ]; then
  echo "  FAIL  could not create the restaurant or menu item. $RESTAURANT_BODY $ITEM_BODY"
  exit 1
fi
ORDER_BODY="$(curl -s -X POST "$GATEWAY_URL/api/orders" -H "Authorization: Bearer $CUSTOMER_TOKEN" \
  -H "Idempotency-Key: smoke4b-$(new_uuid)" -H 'Content-Type: application/json' \
  -d "{\"restaurantId\":\"$RESTAURANT_ID\",\"items\":[{\"itemId\":\"$ITEM_ID\",\"qty\":2}],\"deliveryAddress\":\"12 Lake Road\",\"paymentMethod\":\"tok_success\"}")"
ORDER_ID="$(json_field id "$ORDER_BODY")"
if wait_for_status "$ORDER_ID" CONFIRMED 60; then
  echo "  PASS  order $ORDER_ID is CONFIRMED"; PASS=$((PASS + 1))
else
  echo "  FAIL  order is $(order_status "$ORDER_ID"), expected CONFIRMED (is the Phase 4 saga working? run smoke-phase4.sh)"; FAIL=$((FAIL + 1))
  exit 1
fi

echo
echo "1. Authorization"
check "customer cannot use the courier API" 403 "$(status -X PUT "$GATEWAY_URL/api/delivery/couriers/me" \
  -H "Authorization: Bearer $CUSTOMER_TOKEN" -H 'Content-Type: application/json' -d '{"name":"x","available":true}')"
check "no token" 401 "$(status "$GATEWAY_URL/api/delivery/couriers/me/current")"

echo
echo "2. The order waits for a courier, then a courier goes online and gets it"
# Other smoke runs may have left couriers around; this courier registers OFFLINE first, so only it can take the order.
status -X PUT "$GATEWAY_URL/api/delivery/couriers/me" -H "Authorization: Bearer $COURIER_TOKEN" \
  -H 'Content-Type: application/json' -d '{"name":"Asha","available":false}' > /dev/null
check "courier goes online" 200 "$(status -X PUT "$GATEWAY_URL/api/delivery/couriers/me" \
  -H "Authorization: Bearer $COURIER_TOKEN" -H 'Content-Type: application/json' -d '{"name":"Asha","available":true}')"
if wait_for_status "$ORDER_ID" ASSIGNED 60; then
  echo "  PASS  order reached ASSIGNED"; PASS=$((PASS + 1))
else
  echo "  FAIL  order is $(order_status "$ORDER_ID"), expected ASSIGNED (another available courier may have taken it)"; FAIL=$((FAIL + 1))
fi
CURRENT="$(curl -s "$GATEWAY_URL/api/delivery/couriers/me/current" -H "Authorization: Bearer $COURIER_TOKEN")"
check "courier's current delivery is this order" "$ORDER_ID" "$(json_field orderId "$CURRENT")"

echo
echo "3. Pick up and deliver"
check "another courier cannot touch it" 404 "$(status -X POST "$GATEWAY_URL/api/delivery/orders/$ORDER_ID/pickup" \
  -H "Authorization: Bearer $OTHER_COURIER_TOKEN")"
check "deliver before pickup" 409 "$(status -X POST "$GATEWAY_URL/api/delivery/orders/$ORDER_ID/deliver" \
  -H "Authorization: Bearer $COURIER_TOKEN")"
check "pickup" 200 "$(status -X POST "$GATEWAY_URL/api/delivery/orders/$ORDER_ID/pickup" -H "Authorization: Bearer $COURIER_TOKEN")"
if wait_for_status "$ORDER_ID" PICKED_UP 60; then
  echo "  PASS  order reached PICKED_UP"; PASS=$((PASS + 1))
else
  echo "  FAIL  order is $(order_status "$ORDER_ID"), expected PICKED_UP"; FAIL=$((FAIL + 1))
fi
check "deliver" 200 "$(status -X POST "$GATEWAY_URL/api/delivery/orders/$ORDER_ID/deliver" -H "Authorization: Bearer $COURIER_TOKEN")"
if wait_for_status "$ORDER_ID" DELIVERED 60; then
  echo "  PASS  order reached DELIVERED"; PASS=$((PASS + 1))
else
  echo "  FAIL  order is $(order_status "$ORDER_ID"), expected DELIVERED"; FAIL=$((FAIL + 1))
fi
check "courier has no current delivery any more" 204 "$(status "$GATEWAY_URL/api/delivery/couriers/me/current" \
  -H "Authorization: Bearer $COURIER_TOKEN")"

if [ -n "$INTERNAL_API_KEY" ]; then
  echo
  echo "4. The catalog committed the stock when the order was delivered"
  STOCK="$(curl -s "$CATALOG_URL/internal/inventory/items/$ITEM_ID" -H "X-Internal-Api-Key: $INTERNAL_API_KEY")"
  for i in $(seq 1 30); do
    if [ "$(json_number reservedQty "$STOCK")" = "0" ]; then break; fi
    sleep 1
    STOCK="$(curl -s "$CATALOG_URL/internal/inventory/items/$ITEM_ID" -H "X-Internal-Api-Key: $INTERNAL_API_KEY")"
  done
  check "nothing is reserved any more" 0 "$(json_number reservedQty "$STOCK")"
  check "3 pieces are left (2 were sold)" 3 "$(json_number availableQty "$STOCK")"
fi

echo
echo "Result: $PASS passed, $FAIL failed"
[ "$FAIL" -eq 0 ]
