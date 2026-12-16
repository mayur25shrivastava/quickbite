#!/usr/bin/env bash
# Smoke test for Phase 5: gateway rate limiting and the gateway circuit-breaker fallback.
#
#   docker compose --profile apps up -d --build
#   ./scripts/smoke-phase5.sh
#
# Optional: GATEWAY_URL (default http://localhost:8080).
# Needs only bash and curl. Exit code is 0 when every check passes.
#
# The order -> catalog and payment circuit breakers are covered by unit tests; to see them by hand, run
# `docker compose stop catalog-service`, place an order and watch the 503s and the log line
# "Circuit breaker 'catalog' changed state: CLOSED_TO_OPEN" in the order-service log.
# Also try the fallback: with catalog-service stopped, GET /api/catalog/restaurants answers 503 from the gateway
# (check 3 below does this only when you pass STOPPED_CATALOG=1).

set -u

GATEWAY_URL="${GATEWAY_URL:-http://localhost:8080}"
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

echo "1. Health is never rate limited"
codes=""
for _ in $(seq 1 60); do codes="$codes $(curl -s -o /dev/null -w '%{http_code}' "$GATEWAY_URL/actuator/health")"; done
check "60 health calls all answer 200" "0" "$(printf '%s\n' $codes | grep -vc '^200$')"

echo "2. Hammering the login endpoint ends in 429 with Retry-After"
got429=0
retry_after=""
for _ in $(seq 1 60); do
  headers="$(curl -s -D - -o /dev/null -X POST "$GATEWAY_URL/api/auth/login" \
    -H 'Content-Type: application/json' -d '{"email":"nobody@example.com","password":"wrong-Password1"}')"
  if printf '%s' "$headers" | head -n 1 | grep -q ' 429'; then
    got429=1
    retry_after="$(printf '%s' "$headers" | tr -d '\r' | sed -n -E 's/^[Rr]etry-[Aa]fter: *([0-9]+).*/\1/p' | head -n 1)"
    break
  fi
done
check "a 429 appeared within 60 quick login attempts" "1" "$got429"
if [ -n "$retry_after" ] && [ "$retry_after" -ge 1 ] 2>/dev/null; then
  check "Retry-After is at least 1 second" "ok" "ok"
else
  check "Retry-After is at least 1 second" "ok" "missing"
fi

echo "3. Tokens refill: after waiting, a request is allowed again"
sleep "${retry_after:-2}"
sleep 1
code="$(curl -s -o /dev/null -w '%{http_code}' -X POST "$GATEWAY_URL/api/auth/login" \
  -H 'Content-Type: application/json' -d '{"email":"nobody@example.com","password":"wrong-Password1"}')"
check "login attempt is answered by auth-service again (401, not 429)" "401" "$code"

if [ "${STOPPED_CATALOG:-0}" = "1" ]; then
  echo "4. Catalog stopped: the gateway answers with its fallback"
  check "GET /api/catalog/restaurants is 503" "503" "$(curl -s -o /dev/null -w '%{http_code}' "$GATEWAY_URL/api/catalog/restaurants")"
fi

echo
echo "Passed: $PASS  Failed: $FAIL"
[ "$FAIL" -eq 0 ]
