
#!/usr/bin/env bash
# Smoke test for Phase 9: review pipeline through gateway.
# Usage: ./scripts/smoke-phase9.sh
# Optional: GATEWAY_URL (default http://localhost:8080)

set -u

GATEWAY_URL="${GATEWAY_URL:-http://localhost:8080}"
PASSWORD="Password123"
STAMP="$(date +%s)-$RANDOM"
PASS=0
FAIL=0

ok()   { echo "  PASS  $1"; PASS=$((PASS + 1)); }
bad()  { echo "  FAIL  $1"; FAIL=$((FAIL + 1)); }

check() {
  if [ "$2" = "$3" ]; then
    ok "$1 ($3)"
  else
    bad "$1 (expected $2, got $3)"
  fi
}

contains() {
  case "$3" in
    *"$2"*) ok "$1" ;;
    *) bad "$1 (not found: $2)" ;;
  esac
}

json_field() {
  printf '%s' "$2" | sed -n -E "s/.*\"$1\":\"([^\"]*)\".*/\1/p" | head -n 1
}

json_number() {
  printf '%s' "$2" | sed -n -E "s/.*\"$1\":([0-9.]+).*/\1/p" | head -n 1
}

new_uuid() {
  cat /proc/sys/kernel/random/uuid 2>/dev/null || uuidgen
}

status() {
  curl -s -o /dev/null -w '%{http_code}' "$@"
}

register_and_login() {
  curl -s -o /dev/null -X POST "$GATEWAY_URL/api/auth/register" \
    -H 'Content-Type: application/json' \
    -d "{\"email\":\"$1\",\"password\":\"$PASSWORD\",\"role\":\"$2\"}"

  json_field accessToken "$(curl -s -X POST "$GATEWAY_URL/api/auth/login" \
    -H 'Content-Type: application/json' \
    -d "{\"email\":\"$1\",\"password\":\"$PASSWORD\"}")"
}

order_status() {
  json_field status "$(curl -s "$GATEWAY_URL/api/orders/$2" \
    -H "Authorization: Bearer $1")"
}

wait_for_status() {
  local i

  for i in $(seq 1 "$4"); do
    if [ "$(order_status "$1" "$2")" = "$3" ]; then
      return 0
    fi
    sleep 1
  done

  return 1
}

wait_for_either() {
  local i s

  for i in $(seq 1 "$4"); do
    s="$(order_status "$1" "$2")"

    if [ "$s" = "$3" ] || [ "$s" = "$5" ]; then
      return 0
    fi

    sleep 1
  done

  return 1
}

echo "Smoke test: gateway $GATEWAY_URL"

OWNER_TOKEN="$(register_and_login "owner9-$STAMP@example.com" RESTAURANT_OWNER)"
CUSTOMER_A="$(register_and_login "customer9a-$STAMP@example.com" CUSTOMER)"
CUSTOMER_B="$(register_and_login "customer9b-$STAMP@example.com" CUSTOMER)"
COURIER_TOKEN="$(register_and_login "courier9-$STAMP@example.com" COURIER)"

if [ -z "$OWNER_TOKEN" ] || [ -z "$CUSTOMER_A" ] || \
   [ -z "$CUSTOMER_B" ] || [ -z "$COURIER_TOKEN" ]; then
  echo "  FAIL  could not log in through the gateway. Is the stack up?"
  exit 1
fi

echo
echo "0. Set-up: a restaurant and two delivered orders (one per customer)"

RESTAURANT_ID="$(json_field id "$(curl -s -X POST \
  "$GATEWAY_URL/api/catalog/restaurants" \
  -H "Authorization: Bearer $OWNER_TOKEN" \
  -H 'Content-Type: application/json' \
  -d "{\"name\":\"Review Kitchen $STAMP\",\"cuisine\":\"smoke\",\"address\":\"1 Test Street\"}")")"

ITEM_ID="$(json_field id "$(curl -s -X POST \
  "$GATEWAY_URL/api/catalog/restaurants/$RESTAURANT_ID/menu-items" \
  -H "Authorization: Bearer $OWNER_TOKEN" \
  -H 'Content-Type: application/json' \
  -d '{"name":"Review Burger","price":"7.50","category":"main","initialStock":10}')")"

if [ -z "$RESTAURANT_ID" ] || [ -z "$ITEM_ID" ]; then
  echo "  FAIL  restaurant or item not created"
  exit 1
fi

deliver_order() {
  local token="$1"
  local order_id

  order_id="$(json_field id "$(curl -s -X POST \
    "$GATEWAY_URL/api/orders" \
    -H "Authorization: Bearer $token" \
    -H "Idempotency-Key: smoke9-$(new_uuid)" \
    -H 'Content-Type: application/json' \
    -d "{\"restaurantId\":\"$RESTAURANT_ID\",\"items\":[{\"itemId\":\"$ITEM_ID\",\"qty\":1}],\"deliveryAddress\":\"12 Lake Road\",\"paymentMethod\":\"tok_success\"}")")"

  wait_for_either "$token" "$order_id" CONFIRMED 60 ASSIGNED || return 1

  status -X PUT "$GATEWAY_URL/api/delivery/couriers/me" \
    -H "Authorization: Bearer $COURIER_TOKEN" \
    -H 'Content-Type: application/json' \
    -d '{"name":"Asha","available":false}' > /dev/null

  status -X PUT "$GATEWAY_URL/api/delivery/couriers/me" \
    -H "Authorization: Bearer $COURIER_TOKEN" \
    -H 'Content-Type: application/json' \
    -d '{"name":"Asha","available":true}' > /dev/null

  wait_for_status "$token" "$order_id" ASSIGNED 60 || return 1

  status -X POST "$GATEWAY_URL/api/delivery/orders/$order_id/pickup" \
    -H "Authorization: Bearer $COURIER_TOKEN" > /dev/null

  wait_for_status "$token" "$order_id" PICKED_UP 60 || return 1

  status -X POST "$GATEWAY_URL/api/delivery/orders/$order_id/deliver" \
    -H "Authorization: Bearer $COURIER_TOKEN" > /dev/null

  wait_for_status "$token" "$order_id" DELIVERED 60 || return 1

  printf '%s' "$order_id"
}

ORDER_A="$(deliver_order "$CUSTOMER_A")"
ORDER_B="$(deliver_order "$CUSTOMER_B")"

if [ -z "$ORDER_A" ] || [ -z "$ORDER_B" ]; then
  bad "could not deliver the two orders (run smoke-phase4b.sh to check the delivery flow)"
  exit 1
fi

ok "two delivered orders"

# Review response variables.
REVIEW_BODY=""
REVIEW_STATUS=""

# Important: Call this function directly, NOT using $(review ...).
# This ensures REVIEW_BODY and REVIEW_STATUS remain available in the current shell.
review() {
  local response_file

  response_file="$(mktemp)"

  REVIEW_STATUS="$(curl -s -o "$response_file" -w '%{http_code}' \
    -X POST "$GATEWAY_URL/api/ai/reviews" \
    -H "Authorization: Bearer $1" \
    -H 'Content-Type: application/json' \
    -d "{\"orderId\":\"$2\",\"rating\":$3,\"text\":\"$4\"}")"

  REVIEW_BODY="$(cat "$response_file")"
  rm -f "$response_file"
}

echo
echo "1. Submitting reviews"

review "$CUSTOMER_A" "$ORDER_A" 5 \
  "The burger was delicious and fresh. Delivery was fast!"

check "review of own delivered order is accepted" 202 "$REVIEW_STATUS"
contains "review is PENDING until analysed" '"status":"PENDING"' "$REVIEW_BODY"

review "$CUSTOMER_A" "$ORDER_A" 4 "Again"
check "second review of the same order" 409 "$REVIEW_STATUS"

review "$CUSTOMER_A" "$ORDER_B" 5 "Not mine"
check "someone else's order looks like a missing order" 404 "$REVIEW_STATUS"

review "$CUSTOMER_B" "$ORDER_B" 9 "Bad rating"
check "rating out of range" 400 "$REVIEW_STATUS"

check "no token" 401 "$(status -X POST "$GATEWAY_URL/api/ai/reviews" \
  -H 'Content-Type: application/json' \
  -d "{\"orderId\":\"$ORDER_B\",\"rating\":5,\"text\":\"x\"}")"

review "$CUSTOMER_B" "$ORDER_B" 1 \
  "Food arrived cold and the delivery was very late. The box leaked."

check "second customer reviews their own order" 202 "$REVIEW_STATUS"

echo
echo "2. The asynchronous analysis updates the restaurant summary (no login needed to read it)"

SUMMARY=""

for i in $(seq 1 40); do
  SUMMARY="$(curl -s "$GATEWAY_URL/api/ai/restaurants/$RESTAURANT_ID/review-summary")"

  [ "$(json_number reviewCount "$SUMMARY")" = "2" ] && break

  sleep 2
done

check "two reviews counted" 2 "$(json_number reviewCount "$SUMMARY")"
check "average rating" 3.00 "$(json_number avgRating "$SUMMARY")"

contains "one positive, one negative" '"positive":1' "$SUMMARY"
contains "summary text" "3.0/5 from 2 reviews" "$SUMMARY"
contains "complaint about packaging is counted" '"packaging"' "$SUMMARY"

echo
echo "3. A restaurant nobody reviewed has an empty summary"

contains "empty summary" "No reviews yet." \
  "$(curl -s "$GATEWAY_URL/api/ai/restaurants/$(new_uuid)/review-summary")"

echo
echo "Result: $PASS passed, $FAIL failed"

[ "$FAIL" = "0" ]
