#!/usr/bin/env bash
# Smoke test for Phase 3 (order service): idempotent order creation, outbox -> Kafka -> read model, cancel.
#
#   docker compose --profile apps up -d --build
#   ./scripts/smoke-phase3.sh
#
# Optional: GATEWAY_URL (default http://localhost:8080). Needs only bash and curl.
# Exit code is 0 when every check passes.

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

status() { curl -s -o /dev/null -w '%{http_code}' "$@"; }

json_field() { printf '%s' "$2" | sed -n -E "s/.*\"$1\":\"([^\"]*)\".*/\1/p" | head -n 1; }

new_uuid() { cat /proc/sys/kernel/random/uuid 2>/dev/null || uuidgen; }

register_and_login() { # <email> <role> -> prints access token
  curl -s -o /dev/null -X POST "$GATEWAY_URL/api/auth/register" -H 'Content-Type: application/json' \
    -d "{\"email\":\"$1\",\"password\":\"$PASSWORD\",\"role\":\"$2\"}"
  local body
  body="$(curl -s -X POST "$GATEWAY_URL/api/auth/login" -H 'Content-Type: application/json' \
    -d "{\"email\":\"$1\",\"password\":\"$PASSWORD\"}")"
  json_field accessToken "$body"
}

# wait_for_status <token> <orderId> <STATUS> -> 0 if the READ MODEL shows that status within ~30 s
wait_for_status() {
  local i body
  for i in $(seq 1 30); do
    body="$(curl -s "$GATEWAY_URL/api/orders/$2" -H "Authorization: Bearer $1")"
    if [ "$(json_field status "$body")" = "$3" ]; then return 0; fi
    sleep 1
  done
  return 1
}

echo "Smoke test: gateway $GATEWAY_URL"
echo

OWNER_TOKEN="$(register_and_login "owner-$STAMP@example.com" RESTAURANT_OWNER)"
CUSTOMER_TOKEN="$(register_and_login "customer-$STAMP@example.com" CUSTOMER)"
OTHER_TOKEN="$(register_and_login "other-$STAMP@example.com" CUSTOMER)"
if [ -z "$OWNER_TOKEN" ] || [ -z "$CUSTOMER_TOKEN" ] || [ -z "$OTHER_TOKEN" ]; then
  echo "FAIL  could not register/login test users through the gateway. Is the stack up?"
  exit 1
fi

echo "0. Set-up: a restaurant with one menu item"
RESTAURANT_BODY="$(curl -s -X POST "$GATEWAY_URL/api/catalog/restaurants" \
  -H "Authorization: Bearer $OWNER_TOKEN" -H 'Content-Type: application/json' \
  -d "{\"name\":\"Order Smoke Diner $STAMP\",\"cuisine\":\"smoke\",\"address\":\"1 Test Street\"}")"
RESTAURANT_ID="$(json_field id "$RESTAURANT_BODY")"
ITEM_BODY="$(curl -s -X POST "$GATEWAY_URL/api/catalog/restaurants/$RESTAURANT_ID/menu-items" \
  -H "Authorization: Bearer $OWNER_TOKEN" -H 'Content-Type: application/json' \
  -d '{"name":"Test Burger","price":"7.50","category":"main","initialStock":50}')"
ITEM_ID="$(json_field id "$ITEM_BODY")"
if [ -z "$RESTAURANT_ID" ] || [ -z "$ITEM_ID" ]; then
  echo "  FAIL  could not create the restaurant or menu item. $RESTAURANT_BODY $ITEM_BODY"
  exit 1
fi
echo "  restaurant $RESTAURANT_ID, item $ITEM_ID"

ORDER_JSON="{\"restaurantId\":\"$RESTAURANT_ID\",\"items\":[{\"itemId\":\"$ITEM_ID\",\"qty\":2}],\"deliveryAddress\":\"12 Lake Road\"}"
OTHER_JSON="{\"restaurantId\":\"$RESTAURANT_ID\",\"items\":[{\"itemId\":\"$ITEM_ID\",\"qty\":3}],\"deliveryAddress\":\"12 Lake Road\"}"
KEY="smoke-$(new_uuid)"
place() { # <token> <key> <json> [curl options...]
  local token="$1" key="$2" json="$3"; shift 3
  curl -s "$@" -X POST "$GATEWAY_URL/api/orders" -H "Authorization: Bearer $token" \
    -H "Idempotency-Key: $key" -H 'Content-Type: application/json' -d "$json"
}

echo
echo "1. Authorization and validation"
check "place order without a token" 401 "$(status -X POST "$GATEWAY_URL/api/orders" -H 'Content-Type: application/json' -d "$ORDER_JSON")"
check "place order as RESTAURANT_OWNER" 403 "$(place "$OWNER_TOKEN" "k-$(new_uuid)" "$ORDER_JSON" -o /dev/null -w '%{http_code}')"
check "place order without Idempotency-Key" 400 "$(status -X POST "$GATEWAY_URL/api/orders" \
  -H "Authorization: Bearer $CUSTOMER_TOKEN" -H 'Content-Type: application/json' -d "$ORDER_JSON")"
check "place order with an empty item list" 400 "$(place "$CUSTOMER_TOKEN" "k-$(new_uuid)" \
  "{\"restaurantId\":\"$RESTAURANT_ID\",\"items\":[],\"deliveryAddress\":\"x\"}" -o /dev/null -w '%{http_code}')"
check "order for an unknown restaurant" 404 "$(place "$CUSTOMER_TOKEN" "k-$(new_uuid)" \
  "{\"restaurantId\":\"$(new_uuid)\",\"items\":[{\"itemId\":\"$ITEM_ID\",\"qty\":1}],\"deliveryAddress\":\"x\"}" -o /dev/null -w '%{http_code}')"

echo
echo "2. Idempotent order creation"
FIRST="$(place "$CUSTOMER_TOKEN" "$KEY" "$ORDER_JSON")"
ORDER_ID="$(json_field id "$FIRST")"
if [ -z "$ORDER_ID" ]; then
  echo "  FAIL  order was not created. Response: $FIRST"
  exit 1
fi
echo "  PASS  order $ORDER_ID created"
PASS=$((PASS + 1))
check "order starts PENDING" PENDING "$(json_field status "$FIRST")"
SECOND_HEADERS="$(place "$CUSTOMER_TOKEN" "$KEY" "$ORDER_JSON" -D - -o /dev/null | tr -d '\r')"
check "same key and body again: 201" 201 "$(printf '%s' "$SECOND_HEADERS" | sed -n -E 's/^HTTP\/[0-9.]+ ([0-9]+).*/\1/p' | head -n 1)"
check "...marked as a replay" true "$(printf '%s' "$SECOND_HEADERS" | grep -qi '^idempotent-replayed: true' && echo true || echo false)"
SECOND="$(place "$CUSTOMER_TOKEN" "$KEY" "$ORDER_JSON")"
check "...and returns the SAME order id" "$ORDER_ID" "$(json_field id "$SECOND")"
check "same key, different body" 422 "$(place "$CUSTOMER_TOKEN" "$KEY" "$OTHER_JSON" -o /dev/null -w '%{http_code}')"

echo
echo "3. Read model (CQRS): outbox -> Kafka -> projection"
if wait_for_status "$CUSTOMER_TOKEN" "$ORDER_ID" PENDING; then
  echo "  PASS  order visible in the read model (GET /api/orders/{id})"
  PASS=$((PASS + 1))
else
  echo "  FAIL  order did not reach the read model within 30 s (is Kafka up? check: docker compose logs order-service)"
  FAIL=$((FAIL + 1))
fi
check "list my orders" 200 "$(status "$GATEWAY_URL/api/orders" -H "Authorization: Bearer $CUSTOMER_TOKEN")"
check "another customer cannot read my order" 404 "$(status "$GATEWAY_URL/api/orders/$ORDER_ID" -H "Authorization: Bearer $OTHER_TOKEN")"
check "read order without a token" 401 "$(status "$GATEWAY_URL/api/orders/$ORDER_ID")"

echo
echo "4. Cancel"
check "another customer cannot cancel it" 404 "$(status -X POST "$GATEWAY_URL/api/orders/$ORDER_ID/cancel" -H "Authorization: Bearer $OTHER_TOKEN")"
check "customer cancels" 200 "$(status -X POST "$GATEWAY_URL/api/orders/$ORDER_ID/cancel" \
  -H "Authorization: Bearer $CUSTOMER_TOKEN" -H 'Content-Type: application/json' -d '{"reason":"smoke test"}')"
check "cancelling again is harmless" 200 "$(status -X POST "$GATEWAY_URL/api/orders/$ORDER_ID/cancel" -H "Authorization: Bearer $CUSTOMER_TOKEN")"
if wait_for_status "$CUSTOMER_TOKEN" "$ORDER_ID" CANCELLED; then
  echo "  PASS  read model shows CANCELLED"
  PASS=$((PASS + 1))
else
  echo "  FAIL  read model did not show CANCELLED within 30 s"
  FAIL=$((FAIL + 1))
fi

echo
echo "Optional: watch the events on Kafka"
echo "  docker compose exec kafka /opt/kafka/bin/kafka-console-consumer.sh --bootstrap-server localhost:9092 \\"
echo "      --topic order.order.created.v1 --from-beginning --property print.key=true --property print.headers=true"

echo
echo "Result: $PASS passed, $FAIL failed"
[ "$FAIL" -eq 0 ]
