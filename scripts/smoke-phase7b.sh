#!/usr/bin/env bash
# Smoke test for Phase 7b: one order = one trace across services.
#
#   docker compose --profile apps --profile observability up -d --build
#   ./scripts/smoke-phase7b.sh
#
# Optional: GATEWAY_URL (8080), LOKI_URL (3100), JAEGER_URL (16686). Needs bash and curl. Exit 0 = all checks passed.
# How it works: place an order with a known X-Correlation-Id, find the traceId in the JSON logs of the order service
# (Loki), then ask Jaeger for that trace and count the services in it.

set -u

GATEWAY_URL="${GATEWAY_URL:-http://localhost:8080}"
LOKI_URL="${LOKI_URL:-http://localhost:3100}"
JAEGER_URL="${JAEGER_URL:-http://localhost:16686}"
PASSWORD="Password123"
STAMP="$(date +%s)-$RANDOM"
PASS=0
FAIL=0

ok()  { echo "  PASS  $1"; PASS=$((PASS + 1)); }
bad() { echo "  FAIL  $1"; FAIL=$((FAIL + 1)); }
json_field() { printf '%s' "$2" | sed -n -E "s/.*\"$1\":\"([^\"]*)\".*/\1/p" | head -n 1; }
new_uuid() { cat /proc/sys/kernel/random/uuid 2>/dev/null || uuidgen; }

register_and_login() {
  curl -s -o /dev/null -X POST "$GATEWAY_URL/api/auth/register" -H 'Content-Type: application/json' \
    -d "{\"email\":\"$1\",\"password\":\"$PASSWORD\",\"role\":\"$2\"}"
  json_field accessToken "$(curl -s -X POST "$GATEWAY_URL/api/auth/login" -H 'Content-Type: application/json' \
    -d "{\"email\":\"$1\",\"password\":\"$PASSWORD\"}")"
}

echo "Smoke test: gateway $GATEWAY_URL, loki $LOKI_URL, jaeger $JAEGER_URL"
echo

echo "1. Jaeger is up and the services report to it"
CODE="$(curl -s -o /dev/null -w '%{http_code}' "$JAEGER_URL/api/services")"
[ "$CODE" = "200" ] && ok "Jaeger query API answers" || bad "Jaeger /api/services returned $CODE"

echo
echo "2. Place an order (paid) with a known correlation id"
OWNER_TOKEN="$(register_and_login "owner7b-$STAMP@example.com" RESTAURANT_OWNER)"
CUSTOMER_TOKEN="$(register_and_login "customer7b-$STAMP@example.com" CUSTOMER)"
if [ -z "$OWNER_TOKEN" ] || [ -z "$CUSTOMER_TOKEN" ]; then echo "  FAIL  could not log in through the gateway"; exit 1; fi
RESTAURANT_ID="$(json_field id "$(curl -s -X POST "$GATEWAY_URL/api/catalog/restaurants" -H "Authorization: Bearer $OWNER_TOKEN" \
  -H 'Content-Type: application/json' -d "{\"name\":\"Trace Diner $STAMP\",\"cuisine\":\"smoke\",\"address\":\"1 Test Street\"}")")"
ITEM_ID="$(json_field id "$(curl -s -X POST "$GATEWAY_URL/api/catalog/restaurants/$RESTAURANT_ID/menu-items" -H "Authorization: Bearer $OWNER_TOKEN" \
  -H 'Content-Type: application/json' -d '{"name":"Trace Burger","price":"7.50","category":"main","initialStock":10}')")"
CID="smoke7b-$(new_uuid)"
CODE="$(curl -s -o /dev/null -w '%{http_code}' -X POST "$GATEWAY_URL/api/orders" -H "Authorization: Bearer $CUSTOMER_TOKEN" \
  -H "Idempotency-Key: smoke7b-$(new_uuid)" -H "X-Correlation-Id: $CID" -H 'Content-Type: application/json' \
  -d "{\"restaurantId\":\"$RESTAURANT_ID\",\"items\":[{\"itemId\":\"$ITEM_ID\",\"qty\":1}],\"deliveryAddress\":\"12 Lake Road\",\"paymentMethod\":\"tok_success\"}")"
[ "$CODE" = "201" ] && ok "order accepted (201)" || { bad "order returned $CODE"; exit 1; }

echo
echo "3. The JSON logs carry the trace id"
TRACE_ID=""
for i in $(seq 1 30); do
  R="$(curl -s -G "$LOKI_URL/loki/api/v1/query_range" --data-urlencode "query={service_name=\"order-service\"} |= \"$CID\"" --data-urlencode 'limit=50')"
  TRACE_ID="$(printf '%s' "$R" | grep -o 'traceId\\":\\"[0-9a-f]\{32\}' | head -n 1 | grep -o '[0-9a-f]\{32\}$')"
  [ -n "$TRACE_ID" ] && break
  sleep 2
done
if [ -n "$TRACE_ID" ]; then ok "traceId $TRACE_ID found in the order-service log line with the correlation id"; else
  bad "no traceId in the order-service logs for $CID (is Alloy running? is the 'docker' profile active so logs are JSON?)"; fi

echo
echo "4. Jaeger shows ONE trace that spans several services"
if [ -n "$TRACE_ID" ]; then
  SERVICES=0
  for i in $(seq 1 30); do   # spans are exported in batches, give them up to a minute
    T="$(curl -s "$JAEGER_URL/api/traces/$TRACE_ID")"
    SERVICES="$(printf '%s' "$T" | grep -o '"serviceName":"[a-z-]*"' | sort -u | wc -l | tr -d ' ')"
    [ "$SERVICES" -ge 4 ] && break
    sleep 2
  done
  NAMES="$(printf '%s' "$T" | grep -o '"serviceName":"[a-z-]*"' | sort -u | sed 's/"serviceName"://' | tr -d '"' | tr '\n' ' ')"
  if [ "$SERVICES" -ge 4 ]; then ok "trace has $SERVICES services: $NAMES"; else
    bad "trace has $SERVICES service(s): $NAMES (expected at least 4: api-gateway, order-service, catalog-service, payment-service...)"; fi
  printf '%s' "$T" | grep -q '"operationName":"outbox publish"' && ok "an 'outbox publish' span is part of the trace (the trace survived the outbox)" \
    || bad "no 'outbox publish' span in the trace: the trace broke at the outbox"
  printf '%s' "$T" | grep -q 'api-gateway' && ok "the gateway is the root of the trace" || bad "api-gateway not in the trace (gateway propagation: spring.reactor.context-propagation)"
  echo "  Open it: $JAEGER_URL/trace/$TRACE_ID"
fi

echo
echo "Passed: $PASS  Failed: $FAIL"
[ "$FAIL" -eq 0 ]
