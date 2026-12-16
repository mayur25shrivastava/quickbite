#!/usr/bin/env bash
# Smoke test for Phase 8b: hybrid dish search through the gateway.
#
#   docker compose --profile apps up -d --build
#   ./scripts/smoke-phase8b.sh
#
# Optional: GATEWAY_URL (default http://localhost:8080). Needs bash and curl. Exit code 0 = all checks passed.
# Every search is limited to the restaurant this script creates, so other data in the database cannot disturb the checks.

set -u

GATEWAY_URL="${GATEWAY_URL:-http://localhost:8080}"
PASSWORD="Password123"
STAMP="$(date +%s)-$RANDOM"
WORD="zorbaquattro$RANDOM"      # a made-up word, so only the item created below can match it
PASS=0
FAIL=0

ok()   { echo "  PASS  $1"; PASS=$((PASS + 1)); }
bad()  { echo "  FAIL  $1"; FAIL=$((FAIL + 1)); }
check() { if [ "$2" = "$3" ]; then ok "$1 ($3)"; else bad "$1 (expected $2, got $3)"; fi; }
contains() { case "$3" in *"$2"*) ok "$1";; *) bad "$1 (not found: $2)";; esac; }
lacks() { case "$3" in *"$2"*) bad "$1 (unexpected: $2)";; *) ok "$1";; esac; }
json_field() { printf '%s' "$2" | sed -n -E "s/.*\"$1\":\"([^\"]*)\".*/\1/p" | head -n 1; }
status() { curl -s -o /dev/null -w '%{http_code}' "$@"; }
register_and_login() {
  curl -s -o /dev/null -X POST "$GATEWAY_URL/api/auth/register" -H 'Content-Type: application/json' \
    -d "{\"email\":\"$1\",\"password\":\"$PASSWORD\",\"role\":\"$2\"}"
  json_field accessToken "$(curl -s -X POST "$GATEWAY_URL/api/auth/login" -H 'Content-Type: application/json' \
    -d "{\"email\":\"$1\",\"password\":\"$PASSWORD\"}")"
}
search() { # search <q> <mode>
  curl -s -G "$GATEWAY_URL/api/search" --data-urlencode "q=$1" --data-urlencode "mode=$2" --data-urlencode "restaurantId=$RESTAURANT_ID"
}

echo "Smoke test: gateway $GATEWAY_URL"
OWNER_TOKEN="$(register_and_login "owner8b-$STAMP@example.com" RESTAURANT_OWNER)"
if [ -z "$OWNER_TOKEN" ]; then echo "  FAIL  could not log in through the gateway"; exit 1; fi

echo
echo "1. Menu items reach the search index (catalog -> outbox -> Kafka -> search-service -> PostgreSQL)"
RESTAURANT_ID="$(json_field id "$(curl -s -X POST "$GATEWAY_URL/api/catalog/restaurants" -H "Authorization: Bearer $OWNER_TOKEN" \
  -H 'Content-Type: application/json' -d "{\"name\":\"Search Kitchen $STAMP\",\"cuisine\":\"Indian\",\"address\":\"1 Test Street\"}")")"
create_item() { # create_item <name> <description> <price>
  json_field id "$(curl -s -X POST "$GATEWAY_URL/api/catalog/restaurants/$RESTAURANT_ID/menu-items" -H "Authorization: Bearer $OWNER_TOKEN" \
    -H 'Content-Type: application/json' -d "{\"name\":\"$1\",\"description\":\"$2\",\"price\":\"$3\",\"category\":\"main\",\"initialStock\":10}")"
}
PANEER_ID="$(create_item "$WORD paneer" "Grilled paneer with spices, vegetarian" 180.00)"
WINGS_ID="$(create_item "Crispy wings" "Fried chicken wings with hot sauce" 220.00)"
if [ -z "$RESTAURANT_ID" ] || [ -z "$PANEER_ID" ] || [ -z "$WINGS_ID" ]; then bad "restaurant or items not created"; exit 1; fi
ok "restaurant and two items created"

RESULT=""
for i in $(seq 1 30); do
  RESULT="$(search "$WORD" text)"
  case "$RESULT" in *"$PANEER_ID"*) break;; esac
  sleep 2
done
contains "text search finds the made-up word" "$PANEER_ID" "$RESULT"
lacks "text search does not return the wings" "$WINGS_ID" "$RESULT"
contains "hit says it was matched by text" '"matchedBy":["text"' "$RESULT"

echo
echo "2. Semantic search finds meaning, not words"
SEMANTIC="$(search "meatless" semantic)"
contains "'meatless' finds the vegetarian dish" "$PANEER_ID" "$SEMANTIC"
lacks "'meatless' does not find the wings" "$WINGS_ID" "$SEMANTIC"
TEXT_ONLY="$(search "meatless" text)"
contains "word search for 'meatless' finds nothing" '"count":0' "$TEXT_ONLY"

echo
echo "3. Hybrid combines both"
HYBRID="$(search "meatless" hybrid)"
contains "hybrid keeps the semantic hit" "$PANEER_ID" "$HYBRID"
BOTH="$(search "$WORD vegetarian" hybrid)"
contains "a dish found by both searches says so" '"matchedBy":["text","semantic"]' "$BOTH"
check "first hit is the dish found by both" "$PANEER_ID" "$(json_field itemId "$BOTH")"

echo
echo "4. Public, validated, filtered"
check "no token needed" 200 "$(status -G "$GATEWAY_URL/api/search" --data-urlencode "q=$WORD")"
check "blank query" 400 "$(status -G "$GATEWAY_URL/api/search" --data-urlencode "q= ")"
check "unknown mode" 400 "$(status -G "$GATEWAY_URL/api/search" --data-urlencode "q=pizza" --data-urlencode "mode=fuzzy")"
CHEAP="$(curl -s -G "$GATEWAY_URL/api/search" --data-urlencode "q=chicken paneer" --data-urlencode "restaurantId=$RESTAURANT_ID" --data-urlencode "maxPrice=200")"
contains "maxPrice keeps the cheaper dish" "$PANEER_ID" "$CHEAP"
lacks "maxPrice drops the dearer dish" "$WINGS_ID" "$CHEAP"

echo
echo "Result: $PASS passed, $FAIL failed"
[ "$FAIL" = "0" ]
