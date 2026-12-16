#!/usr/bin/env bash
# Smoke test for Phase 1, run against the gateway (which forwards to auth-service).
#
#   GATEWAY_URL=http://localhost:8080 ./scripts/smoke-phase1.sh
#
# Optional: set ADMIN_EMAIL and ADMIN_PASSWORD (the same values auth-service started with)
# to also check that an ADMIN can reach the admin endpoint.
#
# Needs only bash and curl. Exit code is 0 when every check passes.

set -u

GATEWAY_URL="${GATEWAY_URL:-http://localhost:8080}"
PASSWORD="Password123"
EMAIL="smoke-$(date +%s)-$RANDOM@example.com"

PASS=0
FAIL=0

# check <description> <expected-status> <actual-status>
check() {
  if [ "$2" = "$3" ]; then
    echo "  PASS  $1 (HTTP $3)"
    PASS=$((PASS + 1))
  else
    echo "  FAIL  $1 (expected HTTP $2, got $3)"
    FAIL=$((FAIL + 1))
  fi
}

# status <curl args...>  -> prints only the HTTP status code
status() {
  curl -s -o /dev/null -w '%{http_code}' "$@"
}

# json_field <field> <json>  -> prints a top-level string field value (no jq needed)
json_field() {
  printf '%s' "$2" | sed -n -E "s/.*\"$1\":\"([^\"]*)\".*/\1/p"
}

echo "Smoke test against $GATEWAY_URL"
echo

echo "1. Public endpoints"
check "register" 201 "$(status -X POST "$GATEWAY_URL/api/auth/register" \
  -H 'Content-Type: application/json' -d "{\"email\":\"$EMAIL\",\"password\":\"$PASSWORD\"}")"
check "register same email again is rejected" 409 "$(status -X POST "$GATEWAY_URL/api/auth/register" \
  -H 'Content-Type: application/json' -d "{\"email\":\"$EMAIL\",\"password\":\"$PASSWORD\"}")"
check "register with invalid input" 400 "$(status -X POST "$GATEWAY_URL/api/auth/register" \
  -H 'Content-Type: application/json' -d '{"email":"nope","password":"x"}')"
check "login with wrong password" 401 "$(status -X POST "$GATEWAY_URL/api/auth/login" \
  -H 'Content-Type: application/json' -d "{\"email\":\"$EMAIL\",\"password\":\"WrongPassword1\"}")"

LOGIN_BODY="$(curl -s -X POST "$GATEWAY_URL/api/auth/login" \
  -H 'Content-Type: application/json' -d "{\"email\":\"$EMAIL\",\"password\":\"$PASSWORD\"}")"
ACCESS_TOKEN="$(json_field accessToken "$LOGIN_BODY")"
REFRESH_TOKEN="$(json_field refreshToken "$LOGIN_BODY")"
if [ -n "$ACCESS_TOKEN" ] && [ -n "$REFRESH_TOKEN" ]; then
  echo "  PASS  login returned an access token and a refresh token"
  PASS=$((PASS + 1))
else
  echo "  FAIL  login did not return tokens. Response: $LOGIN_BODY"
  FAIL=$((FAIL + 1))
fi

echo
echo "2. Protected endpoints through the gateway"
check "/me without a token" 401 "$(status "$GATEWAY_URL/api/auth/me")"
check "/me with a garbage token" 401 "$(status "$GATEWAY_URL/api/auth/me" -H 'Authorization: Bearer garbage')"
check "/me with a valid token" 200 "$(status "$GATEWAY_URL/api/auth/me" -H "Authorization: Bearer $ACCESS_TOKEN")"
check "admin endpoint as a CUSTOMER is forbidden" 403 "$(status "$GATEWAY_URL/api/auth/admin/ping" \
  -H "Authorization: Bearer $ACCESS_TOKEN")"

echo
echo "3. Refresh token rotation"
REFRESH_BODY="$(curl -s -X POST "$GATEWAY_URL/api/auth/refresh" \
  -H 'Content-Type: application/json' -d "{\"refreshToken\":\"$REFRESH_TOKEN\"}")"
NEW_REFRESH_TOKEN="$(json_field refreshToken "$REFRESH_BODY")"
if [ -n "$NEW_REFRESH_TOKEN" ] && [ "$NEW_REFRESH_TOKEN" != "$REFRESH_TOKEN" ]; then
  echo "  PASS  refresh returned a new, different refresh token"
  PASS=$((PASS + 1))
else
  echo "  FAIL  refresh did not rotate the token. Response: $REFRESH_BODY"
  FAIL=$((FAIL + 1))
fi
check "reusing the old refresh token is rejected" 401 "$(status -X POST "$GATEWAY_URL/api/auth/refresh" \
  -H 'Content-Type: application/json' -d "{\"refreshToken\":\"$REFRESH_TOKEN\"}")"
check "after reuse, the newer refresh token is revoked too" 401 "$(status -X POST "$GATEWAY_URL/api/auth/refresh" \
  -H 'Content-Type: application/json' -d "{\"refreshToken\":\"$NEW_REFRESH_TOKEN\"}")"

echo
echo "4. Admin (optional)"
if [ -n "${ADMIN_EMAIL:-}" ] && [ -n "${ADMIN_PASSWORD:-}" ]; then
  ADMIN_BODY="$(curl -s -X POST "$GATEWAY_URL/api/auth/login" \
    -H 'Content-Type: application/json' -d "{\"email\":\"$ADMIN_EMAIL\",\"password\":\"$ADMIN_PASSWORD\"}")"
  ADMIN_TOKEN="$(json_field accessToken "$ADMIN_BODY")"
  check "admin endpoint as ADMIN" 200 "$(status "$GATEWAY_URL/api/auth/admin/ping" -H "Authorization: Bearer $ADMIN_TOKEN")"
else
  echo "  SKIP  set ADMIN_EMAIL and ADMIN_PASSWORD to test the admin endpoint"
fi

echo
echo "Result: $PASS passed, $FAIL failed"
[ "$FAIL" -eq 0 ]
