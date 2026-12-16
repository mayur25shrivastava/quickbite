#!/usr/bin/env bash
# Smoke test for Phase 7: metrics, logs, dashboards.
#
#   docker compose --profile apps --profile observability up -d --build
#   ./scripts/smoke-phase7.sh
#
# Optional: GATEWAY_URL (8080), PROMETHEUS_URL (9090), GRAFANA_URL (3000), LOKI_URL (3100),
#           GRAFANA_USER / GRAFANA_PASSWORD (admin/admin). Needs bash and curl. Exit code 0 = all checks passed.
# If the services run on the host (mvn spring-boot:run) rename infra/prometheus/targets/host.yml.example to host.yml
# and move docker.yml away; the logs part (Loki) then has nothing to read and its checks will fail - that is expected.

set -u

GATEWAY_URL="${GATEWAY_URL:-http://localhost:8080}"
PROMETHEUS_URL="${PROMETHEUS_URL:-http://localhost:9090}"
GRAFANA_URL="${GRAFANA_URL:-http://localhost:3000}"
LOKI_URL="${LOKI_URL:-http://localhost:3100}"
GRAFANA_USER="${GRAFANA_USER:-admin}"
GRAFANA_PASSWORD="${GRAFANA_PASSWORD:-admin}"
PASSWORD="Password123"
STAMP="$(date +%s)-$RANDOM"
PASS=0
FAIL=0

ok()   { echo "  PASS  $1"; PASS=$((PASS + 1)); }
bad()  { echo "  FAIL  $1"; FAIL=$((FAIL + 1)); }
check() { if [ "$2" = "$3" ]; then ok "$1 ($3)"; else bad "$1 (expected $2, got $3)"; fi; }
json_field() { printf '%s' "$2" | sed -n -E "s/.*\"$1\":\"([^\"]*)\".*/\1/p" | head -n 1; }
new_uuid() { cat /proc/sys/kernel/random/uuid 2>/dev/null || uuidgen; }

# prom_value <promql>: first sample value of an instant query, or "none"
prom_value() {
  local out v
  out="$(curl -s -G "$PROMETHEUS_URL/api/v1/query" --data-urlencode "query=$1")"
  v="$(printf '%s' "$out" | sed -n -E 's/.*"value":\[[0-9.]+,"([^"]*)"\].*/\1/p' | head -n 1)"
  echo "${v:-none}"
}

echo "Smoke test: gateway $GATEWAY_URL, prometheus $PROMETHEUS_URL, grafana $GRAFANA_URL, loki $LOKI_URL"
echo

echo "1. Every service exposes /actuator/prometheus without a token"
for entry in api-gateway:8080 auth-service:8081 catalog-service:8082 order-service:8083 payment-service:8084 delivery-service:8085 notification-service:8086 ai-service:8087 search-service:8088; do
  name="${entry%%:*}"; port="${entry##*:}"
  body="$(curl -s -w '\n%{http_code}' "http://localhost:$port/actuator/prometheus")"
  code="$(printf '%s' "$body" | tail -n 1)"
  check "$name /actuator/prometheus" 200 "$code"
  if [ "$code" = "200" ]; then
    printf '%s' "$body" | grep -q "application=\"$name\"" && ok "$name series carry application=\"$name\"" || bad "$name series have no application tag"
    printf '%s' "$body" | grep -q '^jvm_memory_used_bytes' && ok "$name exports JVM metrics" || bad "$name exports no JVM metrics"
  fi
done

echo
echo "2. Prometheus scrapes them all"
for i in $(seq 1 30); do
  UP="$(prom_value 'count(up{job="quickbite-services"} == 1)')"
  [ "$UP" = "9" ] && break
  sleep 2
done
check "targets up" 9 "$UP"
RULES="$(curl -s "$PROMETHEUS_URL/api/v1/rules" | grep -o '"type":"alerting"' | wc -l | tr -d ' ')"
check "alert rules loaded" 11 "$RULES"

echo
echo "3. Business metrics move when orders are placed"
register_and_login() {
  curl -s -o /dev/null -X POST "$GATEWAY_URL/api/auth/register" -H 'Content-Type: application/json' \
    -d "{\"email\":\"$1\",\"password\":\"$PASSWORD\",\"role\":\"$2\"}"
  json_field accessToken "$(curl -s -X POST "$GATEWAY_URL/api/auth/login" -H 'Content-Type: application/json' \
    -d "{\"email\":\"$1\",\"password\":\"$PASSWORD\"}")"
}
OWNER_TOKEN="$(register_and_login "owner7-$STAMP@example.com" RESTAURANT_OWNER)"
CUSTOMER_TOKEN="$(register_and_login "customer7-$STAMP@example.com" CUSTOMER)"
if [ -z "$OWNER_TOKEN" ] || [ -z "$CUSTOMER_TOKEN" ]; then echo "  FAIL  could not log in through the gateway"; exit 1; fi
RESTAURANT_ID="$(json_field id "$(curl -s -X POST "$GATEWAY_URL/api/catalog/restaurants" -H "Authorization: Bearer $OWNER_TOKEN" \
  -H 'Content-Type: application/json' -d "{\"name\":\"Metrics Diner $STAMP\",\"cuisine\":\"smoke\",\"address\":\"1 Test Street\"}")")"
ITEM_ID="$(json_field id "$(curl -s -X POST "$GATEWAY_URL/api/catalog/restaurants/$RESTAURANT_ID/menu-items" -H "Authorization: Bearer $OWNER_TOKEN" \
  -H 'Content-Type: application/json' -d '{"name":"Metrics Burger","price":"7.50","category":"main","initialStock":10}')")"

CANCELLED='sum(outbox_published_total{application="order-service",topic="order.order.cancelled.v1"})'
CONFIRMED='sum(outbox_published_total{application="order-service",topic="order.order.confirmed.v1"})'
BEFORE_CANCELLED="$(prom_value "$CANCELLED")"; [ "$BEFORE_CANCELLED" = "none" ] && BEFORE_CANCELLED=0
BEFORE_CONFIRMED="$(prom_value "$CONFIRMED")"; [ "$BEFORE_CONFIRMED" = "none" ] && BEFORE_CONFIRMED=0

CID="smoke7-$(new_uuid)"
place_order() { # <payment token> [correlation id]
  curl -s -o /dev/null -w '%{http_code}' -X POST "$GATEWAY_URL/api/orders" -H "Authorization: Bearer $CUSTOMER_TOKEN" \
    -H "Idempotency-Key: smoke7-$(new_uuid)" -H "X-Correlation-Id: ${2:-smoke7-$(new_uuid)}" -H 'Content-Type: application/json' \
    -d "{\"restaurantId\":\"$RESTAURANT_ID\",\"items\":[{\"itemId\":\"$ITEM_ID\",\"qty\":1}],\"deliveryAddress\":\"12 Lake Road\",\"paymentMethod\":\"$1\"}"
}
check "paid order accepted" 201 "$(place_order tok_success)"
check "declined order accepted (it is cancelled later)" 201 "$(place_order tok_declined "$CID")"

# Prometheus scrapes every 15 s, so give it up to ~60 s to see the change.
moved() { # <promql> <before>
  local i now
  for i in $(seq 1 30); do
    now="$(prom_value "$1")"
    if [ "$now" != "none" ] && awk "BEGIN{exit !($now > $2)}"; then return 0; fi
    sleep 2
  done
  return 1
}
moved "$CONFIRMED" "$BEFORE_CONFIRMED" && ok "order.confirmed events counted (saga success)" || bad "outbox_published_total{topic=confirmed} did not increase"
moved "$CANCELLED" "$BEFORE_CANCELLED" && ok "order.cancelled events counted (saga compensation)" || bad "outbox_published_total{topic=cancelled} did not increase"
OUTBOX="$(prom_value 'max(outbox_pending{application="order-service"})')"
[ "$OUTBOX" != "none" ] && ok "outbox_pending is exported (now $OUTBOX)" || bad "outbox_pending missing"
HTTP=none
for i in $(seq 1 30); do   # Prometheus scrapes every 15 s
    HTTP="$(prom_value 'sum(max_over_time(http_server_requests_seconds_count{application="order-service",uri="/api/orders"}[10m]))')"
  [ "$HTTP" != "none" ] && break
  sleep 2
done
[ "$HTTP" != "none" ] && ok "http_server_requests recorded for POST /api/orders" || bad "no http_server_requests for /api/orders (check the uri label in Prometheus)"

echo
echo "4. Grafana has the datasources and dashboards"
check "Grafana health" 200 "$(curl -s -o /dev/null -w '%{http_code}' "$GRAFANA_URL/api/health")"
DS="$(curl -s -u "$GRAFANA_USER:$GRAFANA_PASSWORD" "$GRAFANA_URL/api/datasources")"
printf '%s' "$DS" | grep -q '"uid":"prometheus"' && ok "Prometheus datasource provisioned" || bad "Prometheus datasource missing"
printf '%s' "$DS" | grep -q '"uid":"loki"' && ok "Loki datasource provisioned" || bad "Loki datasource missing"
DASH="$(curl -s -u "$GRAFANA_USER:$GRAFANA_PASSWORD" "$GRAFANA_URL/api/search?tag=quickbite")"
for uid in qb-service qb-business qb-logs; do
  printf '%s' "$DASH" | grep -q "\"uid\":\"$uid\"" && ok "dashboard $uid provisioned" || bad "dashboard $uid missing"
done

echo
echo "5. The logs of one request can be found by its correlation id"
check "Loki ready" 200 "$(curl -s -o /dev/null -w '%{http_code}' "$LOKI_URL/ready")"
FOUND=0
for i in $(seq 1 30); do
  R="$(curl -s -G "$LOKI_URL/loki/api/v1/query_range" --data-urlencode "query={service_name=~\".+\"} |= \"$CID\"" --data-urlencode 'limit=200')"
  SERVICES="$(printf '%s' "$R" | grep -o '"service_name":"[a-z-]*"' | sort -u | wc -l | tr -d ' ')"
    if [ "$SERVICES" -ge 1 ]; then FOUND=1; break; fi   # the correlation id is set by the HTTP filter; across services the trace id is the key (see smoke-phase7b.sh)
  sleep 2
done
if [ "$FOUND" = 1 ]; then ok "correlation id $CID found in $SERVICES services"; else bad "correlation id found in $SERVICES service(s) after 60 s (expected at least 2: docker compose logs alloy)"; fi

echo
echo "Passed: $PASS  Failed: $FAIL"
[ "$FAIL" -eq 0 ]
