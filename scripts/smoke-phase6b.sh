#!/usr/bin/env bash
# Smoke test for Phase 6b: live tracking. The customer watches the courier move (Server-Sent Events through the gateway).
#
#   docker compose --profile apps up -d --build
#   ./scripts/smoke-phase6b.sh
#
# Optional: GATEWAY_URL (default http://localhost:8080). Needs bash and curl. The delivery-service must run with its
# location simulator on (the default: TRACKING_SIMULATOR_ENABLED=true). Exit code is 0 when every check passes.

set -u

GATEWAY_URL="${GATEWAY_URL:-http://localhost:8080}"
PASSWORD="Password123"
STAMP="$(date +%s)-$RANDOM"
OUT="$(mktemp)"
trap 'kill "${CURL_PID:-0}" 2>/dev/null; rm -f "$OUT"' EXIT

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

wait_for_status() { # <orderId> <STATUS> <seconds>
  local i
  for i in $(seq 1 "$3"); do
    if [ "$(order_status "$1")" = "$2" ]; then return 0; fi
    sleep 1
  done
  return 1
}

# wait_for_text <pattern> <seconds>: waits until the stream output contains the pattern
wait_for_text() {
  local i
  for i in $(seq 1 "$2"); do
    if grep -q -E "$1" "$OUT"; then return 0; fi
    sleep 1
  done
  return 1
}

echo "Smoke test: gateway $GATEWAY_URL"
echo

OWNER_TOKEN="$(register_and_login "owner6b-$STAMP@example.com" RESTAURANT_OWNER)"
CUSTOMER_TOKEN="$(register_and_login "customer6b-$STAMP@example.com" CUSTOMER)"
OTHER_TOKEN="$(register_and_login "other6b-$STAMP@example.com" CUSTOMER)"
COURIER_TOKEN="$(register_and_login "courier6b-$STAMP@example.com" COURIER)"
if [ -z "$OWNER_TOKEN" ] || [ -z "$CUSTOMER_TOKEN" ] || [ -z "$OTHER_TOKEN" ] || [ -z "$COURIER_TOKEN" ]; then
  echo "FAIL  could not register/login test users through the gateway. Is the stack up?"
  exit 1
fi

echo "0. Set-up: a confirmed order and an assigned courier"
RESTAURANT_ID="$(json_field id "$(curl -s -X POST "$GATEWAY_URL/api/catalog/restaurants" \
  -H "Authorization: Bearer $OWNER_TOKEN" -H 'Content-Type: application/json' \
  -d "{\"name\":\"Tracking Diner $STAMP\",\"cuisine\":\"smoke\",\"address\":\"1 Test Street\"}")")"
ITEM_ID="$(json_field id "$(curl -s -X POST "$GATEWAY_URL/api/catalog/restaurants/$RESTAURANT_ID/menu-items" \
  -H "Authorization: Bearer $OWNER_TOKEN" -H 'Content-Type: application/json' \
  -d '{"name":"Tracking Burger","price":"7.50","category":"main","initialStock":5}')")"
if [ -z "$RESTAURANT_ID" ] || [ -z "$ITEM_ID" ]; then
  echo "  FAIL  could not create the restaurant or menu item"
  exit 1
fi
ORDER_ID="$(json_field id "$(curl -s -X POST "$GATEWAY_URL/api/orders" -H "Authorization: Bearer $CUSTOMER_TOKEN" \
  -H "Idempotency-Key: smoke6b-$(new_uuid)" -H 'Content-Type: application/json' \
  -d "{\"restaurantId\":\"$RESTAURANT_ID\",\"items\":[{\"itemId\":\"$ITEM_ID\",\"qty\":1}],\"deliveryAddress\":\"12 Lake Road\",\"paymentMethod\":\"tok_success\"}")")"
if ! wait_for_status "$ORDER_ID" CONFIRMED 60; then
  echo "  FAIL  order $ORDER_ID is $(order_status "$ORDER_ID"), expected CONFIRMED (run smoke-phase4.sh)"
  exit 1
fi
# This courier goes offline first and then online, so it takes THIS order even if other couriers exist.
curl -s -o /dev/null -X PUT "$GATEWAY_URL/api/delivery/couriers/me" -H "Authorization: Bearer $COURIER_TOKEN" \
  -H 'Content-Type: application/json' -d '{"name":"Asha","available":false}'
curl -s -o /dev/null -X PUT "$GATEWAY_URL/api/delivery/couriers/me" -H "Authorization: Bearer $COURIER_TOKEN" \
  -H 'Content-Type: application/json' -d '{"name":"Asha","available":true}'
if wait_for_status "$ORDER_ID" ASSIGNED 60; then
  echo "  PASS  order $ORDER_ID is ASSIGNED"; PASS=$((PASS + 1))
else
  echo "  FAIL  order is $(order_status "$ORDER_ID"), expected ASSIGNED (another available courier may have taken it)"
  exit 1
fi

echo
echo "1. Who may watch"
check "no token" 401 "$(status "$GATEWAY_URL/api/tracking/orders/$ORDER_ID")"
check "another customer" 404 "$(status "$GATEWAY_URL/api/tracking/orders/$ORDER_ID" -H "Authorization: Bearer $OTHER_TOKEN")"
check "another customer (stream)" 404 "$(status "$GATEWAY_URL/api/tracking/orders/$ORDER_ID/stream" -H "Authorization: Bearer $OTHER_TOKEN")"
check "the customer (snapshot)" 200 "$(status "$GATEWAY_URL/api/tracking/orders/$ORDER_ID" -H "Authorization: Bearer $CUSTOMER_TOKEN")"

echo
echo "2. The live stream (the courier simulator pings every 3 s)"
curl -s -N "$GATEWAY_URL/api/tracking/orders/$ORDER_ID/stream" -H "Authorization: Bearer $CUSTOMER_TOKEN" \
  -H 'Accept: text/event-stream' > "$OUT" &
CURL_PID=$!
if wait_for_text '^event:snapshot' 15; then
  echo "  PASS  first event is a snapshot"; PASS=$((PASS + 1))
else
  echo "  FAIL  no snapshot event received"; FAIL=$((FAIL + 1))
fi
if wait_for_text '^event:location' 20; then
  echo "  PASS  location events are arriving"; PASS=$((PASS + 1))
else
  echo "  FAIL  no location event within 20 s (is TRACKING_SIMULATOR_ENABLED true? is the Kafka topic created?)"; FAIL=$((FAIL + 1))
fi
check "pickup" 200 "$(status -X POST "$GATEWAY_URL/api/delivery/orders/$ORDER_ID/pickup" -H "Authorization: Bearer $COURIER_TOKEN")"
if wait_for_text 'PICKED_UP' 20; then
  echo "  PASS  stream shows PICKED_UP"; PASS=$((PASS + 1))
else
  echo "  FAIL  no PICKED_UP status on the stream"; FAIL=$((FAIL + 1))
fi
if wait_for_text 'TO_CUSTOMER' 20; then
  echo "  PASS  courier now moves towards the customer"; PASS=$((PASS + 1))
else
  echo "  FAIL  no TO_CUSTOMER location on the stream"; FAIL=$((FAIL + 1))
fi
check "deliver" 200 "$(status -X POST "$GATEWAY_URL/api/delivery/orders/$ORDER_ID/deliver" -H "Authorization: Bearer $COURIER_TOKEN")"
if wait_for_text 'DELIVERED' 20; then
  echo "  PASS  stream shows DELIVERED"; PASS=$((PASS + 1))
else
  echo "  FAIL  no DELIVERED status on the stream"; FAIL=$((FAIL + 1))
fi
sleep 2
if kill -0 "$CURL_PID" 2>/dev/null; then
  echo "  FAIL  the server did not end the stream after DELIVERED"; FAIL=$((FAIL + 1))
else
  echo "  PASS  the server ended the stream"; PASS=$((PASS + 1))
fi

echo
echo "Result: $PASS passed, $FAIL failed"
[ "$FAIL" -eq 0 ]
