#!/usr/bin/env bash
# Smoke test for Phase 2 (catalog service): through the gateway, plus the internal API directly on the catalog service.
#
#   docker compose --profile apps up -d --build
#   INTERNAL_API_KEY=<same value as in .env> ./scripts/smoke-phase2.sh
#
# Optional: GATEWAY_URL (default http://localhost:8080), CATALOG_URL (default http://localhost:8082).
# Needs only bash and curl. Exit code is 0 when every check passes.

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

status() { curl -s -o /dev/null -w '%{http_code}' "$@"; }

# x_cache <curl args...> -> prints the value of the X-Cache response header
x_cache() { curl -s -D - -o /dev/null "$@" | tr -d '\r' | sed -n -E 's/^[Xx]-[Cc]ache: *(.*)$/\1/p'; }

json_field() { printf '%s' "$2" | sed -n -E "s/.*\"$1\":\"([^\"]*)\".*/\1/p" | head -n 1; }

register_and_login() { # <email> <role> -> prints access token
  curl -s -o /dev/null -X POST "$GATEWAY_URL/api/auth/register" -H 'Content-Type: application/json' \
    -d "{\"email\":\"$1\",\"password\":\"$PASSWORD\",\"role\":\"$2\"}"
  local body
  body="$(curl -s -X POST "$GATEWAY_URL/api/auth/login" -H 'Content-Type: application/json' \
    -d "{\"email\":\"$1\",\"password\":\"$PASSWORD\"}")"
  json_field accessToken "$body"
}

echo "Smoke test: gateway $GATEWAY_URL, catalog $CATALOG_URL"
echo

OWNER_TOKEN="$(register_and_login "owner-$STAMP@example.com" RESTAURANT_OWNER)"
CUSTOMER_TOKEN="$(register_and_login "customer-$STAMP@example.com" CUSTOMER)"
if [ -z "$OWNER_TOKEN" ] || [ -z "$CUSTOMER_TOKEN" ]; then
  echo "FAIL  could not register/login test users through the gateway. Is the stack up?"
  exit 1
fi

echo "1. Authorization"
check "anyone can list restaurants" 200 "$(status "$GATEWAY_URL/api/catalog/restaurants")"
check "create restaurant without a token" 401 "$(status -X POST "$GATEWAY_URL/api/catalog/restaurants" \
  -H 'Content-Type: application/json' -d '{"name":"X","address":"Y"}')"
check "create restaurant as CUSTOMER" 403 "$(status -X POST "$GATEWAY_URL/api/catalog/restaurants" \
  -H "Authorization: Bearer $CUSTOMER_TOKEN" -H 'Content-Type: application/json' -d '{"name":"X","address":"Y"}')"
check "create restaurant with invalid input" 400 "$(status -X POST "$GATEWAY_URL/api/catalog/restaurants" \
  -H "Authorization: Bearer $OWNER_TOKEN" -H 'Content-Type: application/json' -d '{"name":"","address":"Y"}')"

echo
echo "2. Restaurant + cache"
CREATE_BODY="$(curl -s -X POST "$GATEWAY_URL/api/catalog/restaurants" \
  -H "Authorization: Bearer $OWNER_TOKEN" -H 'Content-Type: application/json' \
  -d "{\"name\":\"Smoke Diner $STAMP\",\"cuisine\":\"smoke\",\"address\":\"1 Test Street\"}")"
RESTAURANT_ID="$(json_field id "$CREATE_BODY")"
if [ -z "$RESTAURANT_ID" ]; then
  echo "  FAIL  owner could not create a restaurant. Response: $CREATE_BODY"
  exit 1
fi
echo "  PASS  owner created restaurant $RESTAURANT_ID"
PASS=$((PASS + 1))

check "first read is a cache MISS" MISS "$(x_cache "$GATEWAY_URL/api/catalog/restaurants/$RESTAURANT_ID")"
check "second read is a cache HIT" HIT "$(x_cache "$GATEWAY_URL/api/catalog/restaurants/$RESTAURANT_ID")"
check "update as CUSTOMER" 403 "$(status -X PUT "$GATEWAY_URL/api/catalog/restaurants/$RESTAURANT_ID" \
  -H "Authorization: Bearer $CUSTOMER_TOKEN" -H 'Content-Type: application/json' -d '{"name":"Hacked","address":"Y"}')"
check "update as owner" 200 "$(status -X PUT "$GATEWAY_URL/api/catalog/restaurants/$RESTAURANT_ID" \
  -H "Authorization: Bearer $OWNER_TOKEN" -H 'Content-Type: application/json' \
  -d "{\"name\":\"Smoke Diner $STAMP (renamed)\",\"cuisine\":\"smoke\",\"address\":\"1 Test Street\"}")"
check "read after update is a MISS (cache was invalidated)" MISS "$(x_cache "$GATEWAY_URL/api/catalog/restaurants/$RESTAURANT_ID")"
check "unknown restaurant" 404 "$(status "$GATEWAY_URL/api/catalog/restaurants/00000000-0000-0000-0000-000000000000")"
check "filter by cuisine" 200 "$(status "$GATEWAY_URL/api/catalog/restaurants?cuisine=smoke&size=5")"
check "invalid page size" 400 "$(status "$GATEWAY_URL/api/catalog/restaurants?size=500")"

echo
echo "3. Menu + cache"
check "empty menu, first read" MISS "$(x_cache "$GATEWAY_URL/api/catalog/restaurants/$RESTAURANT_ID/menu")"
check "empty menu, second read" HIT "$(x_cache "$GATEWAY_URL/api/catalog/restaurants/$RESTAURANT_ID/menu")"
ITEM_BODY="$(curl -s -X POST "$GATEWAY_URL/api/catalog/restaurants/$RESTAURANT_ID/menu-items" \
  -H "Authorization: Bearer $OWNER_TOKEN" -H 'Content-Type: application/json' \
  -d '{"name":"Test Burger","price":"7.50","category":"main","initialStock":3}')"
ITEM_ID="$(json_field id "$ITEM_BODY")"
if [ -z "$ITEM_ID" ]; then
  echo "  FAIL  owner could not add a menu item. Response: $ITEM_BODY"
  exit 1
fi
echo "  PASS  owner added menu item $ITEM_ID with stock 3"
PASS=$((PASS + 1))
check "add item as CUSTOMER" 403 "$(status -X POST "$GATEWAY_URL/api/catalog/restaurants/$RESTAURANT_ID/menu-items" \
  -H "Authorization: Bearer $CUSTOMER_TOKEN" -H 'Content-Type: application/json' -d '{"name":"X","price":"1.00"}')"
check "menu read after adding an item is a MISS" MISS "$(x_cache "$GATEWAY_URL/api/catalog/restaurants/$RESTAURANT_ID/menu")"

echo
echo "4. Internal inventory API (direct to catalog-service)"
if [ -z "$INTERNAL_API_KEY" ]; then
  echo "  SKIP  set INTERNAL_API_KEY (the value from .env) to test the internal API"
else
  ORDER_ID="$(cat /proc/sys/kernel/random/uuid 2>/dev/null || uuidgen)"
  RESERVE="{\"orderId\":\"$ORDER_ID\",\"items\":[{\"itemId\":\"$ITEM_ID\",\"qty\":2}]}"
  KEY_HEADER="X-Internal-Api-Key: $INTERNAL_API_KEY"

  check "internal call without the key" 401 "$(status "$CATALOG_URL/internal/inventory/items/$ITEM_ID")"
  check "internal call with a wrong key" 401 "$(status "$CATALOG_URL/internal/inventory/items/$ITEM_ID" -H 'X-Internal-Api-Key: wrong')"
  check "reserve 2 of 3" 200 "$(status -X POST "$CATALOG_URL/internal/inventory/reservations" \
    -H "$KEY_HEADER" -H 'Content-Type: application/json' -d "$RESERVE")"
  check "same reservation again is idempotent" 200 "$(status -X POST "$CATALOG_URL/internal/inventory/reservations" \
    -H "$KEY_HEADER" -H 'Content-Type: application/json' -d "$RESERVE")"
  STOCK="$(curl -s "$CATALOG_URL/internal/inventory/items/$ITEM_ID" -H "$KEY_HEADER")"
  check "stock is now 1 available, 2 reserved" '"availableQty":1,"reservedQty":2' \
    "$(printf '%s' "$STOCK" | sed -n -E 's/.*("availableQty":[0-9]+,"reservedQty":[0-9]+).*/\1/p')"
  check "another order wanting 2 is refused (only 1 left)" 409 "$(status -X POST "$CATALOG_URL/internal/inventory/reservations" \
    -H "$KEY_HEADER" -H 'Content-Type: application/json' \
    -d "{\"orderId\":\"$(cat /proc/sys/kernel/random/uuid 2>/dev/null || uuidgen)\",\"items\":[{\"itemId\":\"$ITEM_ID\",\"qty\":2}]}")"
  check "release the first order" 200 "$(status -X POST "$CATALOG_URL/internal/inventory/reservations/$ORDER_ID/release" -H "$KEY_HEADER")"
  STOCK="$(curl -s "$CATALOG_URL/internal/inventory/items/$ITEM_ID" -H "$KEY_HEADER")"
  check "stock is back to 3 available, 0 reserved" '"availableQty":3,"reservedQty":0' \
    "$(printf '%s' "$STOCK" | sed -n -E 's/.*("availableQty":[0-9]+,"reservedQty":[0-9]+).*/\1/p')"
fi
check "internal API is not reachable through the gateway" 404 "$(status "$GATEWAY_URL/internal/inventory/items/$ITEM_ID" \
  -H "Authorization: Bearer $OWNER_TOKEN")"

echo
echo "Result: $PASS passed, $FAIL failed"
[ "$FAIL" -eq 0 ]
