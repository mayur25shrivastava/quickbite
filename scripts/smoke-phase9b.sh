#!/usr/bin/env bash
# Smoke test for Phase 9b: support tickets, AI triage and hand-off to a human, through the gateway.
#
#   docker compose --profile apps up -d --build
#   ./scripts/smoke-phase9b.sh
#
# Optional: GATEWAY_URL (default http://localhost:8080). Optional: SMOKE_ADMIN_EMAIL and SMOKE_ADMIN_PASSWORD (the bootstrap admin
# of auth-service, see .env.example) to also check the admin queue; without them those checks are skipped.
# Needs bash and curl. Exit code 0 = all checks passed. Uses the default MOCK model.

set -u

GATEWAY_URL="${GATEWAY_URL:-http://localhost:8080}"
PASSWORD="Password123"
STAMP="$(date +%s)-$RANDOM"
PASS=0
FAIL=0

ok()   { echo "  PASS  $1"; PASS=$((PASS + 1)); }
bad()  { echo "  FAIL  $1"; FAIL=$((FAIL + 1)); }
check() { if [ "$2" = "$3" ]; then ok "$1 ($3)"; else bad "$1 (expected $2, got $3)"; fi; }
contains() { case "$3" in *"$2"*) ok "$1";; *) bad "$1 (not found: $2)";; esac; }
json_field() { printf '%s' "$2" | sed -n -E "s/.*\"$1\":\"([^\"]*)\".*/\1/p" | head -n 1; }
status() { curl -s -o /dev/null -w '%{http_code}' "$@"; }
register_and_login() {
  curl -s -o /dev/null -X POST "$GATEWAY_URL/api/auth/register" -H 'Content-Type: application/json' \
    -d "{\"email\":\"$1\",\"password\":\"$PASSWORD\",\"role\":\"CUSTOMER\"}"
  json_field accessToken "$(curl -s -X POST "$GATEWAY_URL/api/auth/login" -H 'Content-Type: application/json' \
    -d "{\"email\":\"$1\",\"password\":\"$PASSWORD\"}")"
}

echo "Smoke test: gateway $GATEWAY_URL"
ALICE="$(register_and_login "alice9b-$STAMP@example.com")"
BOB="$(register_and_login "bob9b-$STAMP@example.com")"
if [ -z "$ALICE" ] || [ -z "$BOB" ]; then echo "  FAIL  could not log in through the gateway. Is the stack up?"; exit 1; fi

open_ticket() { # <token> <text> -> prints the ticket id
  json_field id "$(curl -s -X POST "$GATEWAY_URL/api/ai/tickets" -H "Authorization: Bearer $1" \
    -H 'Content-Type: application/json' -d "{\"text\":\"$2\"}")"
}
ticket() { curl -s "$GATEWAY_URL/api/ai/tickets/$2" -H "Authorization: Bearer $1"; }
wait_triaged() { # <token> <id> -> prints the ticket JSON once it left OPEN
  local i body
  for i in $(seq 1 40); do
    body="$(ticket "$1" "$2")"
    if [ -n "$body" ] && [ "$(json_field status "$body")" != "OPEN" ]; then printf '%s' "$body"; return 0; fi
    sleep 2
  done
  printf '%s' "$body"; return 1
}

echo
echo "1. A simple question is answered by the AI"
T1="$(open_ticket "$ALICE" "Where is my order? I want to track it")"
[ -n "$T1" ] && ok "ticket opened ($T1)" || bad "ticket not opened"
B1="$(wait_triaged "$ALICE" "$T1")"
check "status" AUTO_REPLIED "$(json_field status "$B1")"
check "category" ORDER_STATUS "$(json_field category "$B1")"
contains "an automatic reply is present" '"autoReply":"' "$B1"

echo
echo "2. Sensitive text goes to a human, whatever the model says"
T2="$(open_ticket "$ALICE" "Someone used my card, this is fraud")"
B2="$(wait_triaged "$ALICE" "$T2")"
check "status" HANDED_OFF "$(json_field status "$B2")"
check "reason" SENSITIVE "$(json_field handoffReason "$B2")"
check "priority" HIGH "$(json_field priority "$B2")"
contains "no automatic reply" '"autoReply":null' "$B2"

echo
echo "3. A customer who asks for a person gets one"
T3="$(open_ticket "$ALICE" "I want to talk to a human about my account")"
check "reason" USER_REQUESTED "$(json_field handoffReason "$(wait_triaged "$ALICE" "$T3")")"

echo
echo "4. Delivery problems and unclear tickets are not answered automatically"
T4="$(open_ticket "$ALICE" "My order is very late")"
check "delivery issue" HIGH_RISK_CATEGORY "$(json_field handoffReason "$(wait_triaged "$ALICE" "$T4")")"
T5="$(open_ticket "$ALICE" "hello there")"
check "unclear" LOW_CONFIDENCE "$(json_field handoffReason "$(wait_triaged "$ALICE" "$T5")")"

echo
echo "5. Tickets are private"
check "other customer cannot read it" 404 "$(status "$GATEWAY_URL/api/ai/tickets/$T1" -H "Authorization: Bearer $BOB")"
check "no token" 401 "$(status "$GATEWAY_URL/api/ai/tickets/$T1")"
check "empty text" 400 "$(status -X POST "$GATEWAY_URL/api/ai/tickets" -H "Authorization: Bearer $ALICE" -H 'Content-Type: application/json' -d '{"text":"  "}')"
check "customers cannot use the admin queue" 403 "$(status "$GATEWAY_URL/api/ai/admin/tickets" -H "Authorization: Bearer $ALICE")"

echo
echo "6. The human queue (needs SMOKE_ADMIN_EMAIL / SMOKE_ADMIN_PASSWORD)"
if [ -n "${SMOKE_ADMIN_EMAIL:-}" ] && [ -n "${SMOKE_ADMIN_PASSWORD:-}" ]; then
  ADMIN="$(json_field accessToken "$(curl -s -X POST "$GATEWAY_URL/api/auth/login" -H 'Content-Type: application/json' \
    -d "{\"email\":\"$SMOKE_ADMIN_EMAIL\",\"password\":\"$SMOKE_ADMIN_PASSWORD\"}")")"
  if [ -z "$ADMIN" ]; then
    bad "admin login failed"
  else
    contains "the fraud ticket is in the queue" "$T2" "$(curl -s "$GATEWAY_URL/api/ai/admin/tickets" -H "Authorization: Bearer $ADMIN")"
    CLOSED="$(curl -s -X POST "$GATEWAY_URL/api/ai/admin/tickets/$T2/close" -H "Authorization: Bearer $ADMIN" \
      -H 'Content-Type: application/json' -d '{"resolution":"Called the customer and blocked the card."}')"
    check "closed" CLOSED "$(json_field status "$CLOSED")"
    check "closing twice" 409 "$(status -X POST "$GATEWAY_URL/api/ai/admin/tickets/$T2/close" -H "Authorization: Bearer $ADMIN" \
      -H 'Content-Type: application/json' -d '{"resolution":"again"}')"
    check "the customer sees it closed" CLOSED "$(json_field status "$(ticket "$ALICE" "$T2")")"
  fi
else
  echo "  SKIP  set SMOKE_ADMIN_EMAIL and SMOKE_ADMIN_PASSWORD to check the admin queue"
fi

echo
echo "Result: $PASS passed, $FAIL failed"
[ "$FAIL" = "0" ]
