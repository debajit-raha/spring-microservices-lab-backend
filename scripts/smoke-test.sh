#!/usr/bin/env bash
# End-to-end smoke test for the Spring Microservices Lab.
# Exercises the REAL request flow through the gateway:
#   user create -> user get -> order create -> order get
#   -> order with-user (Feign cross-service call)
#   -> batch import trigger -> batch executions -> batch staging
#
# Usage: ./scripts/smoke-test.sh [GATEWAY_URL]
#   GATEWAY_URL defaults to http://localhost:8080
set -euo pipefail

GATEWAY_URL="${1:-http://localhost:8080}"
USER_URL="$GATEWAY_URL/api/v1/users"
ORDER_URL="$GATEWAY_URL/api/v1/orders"
BATCH_URL="$GATEWAY_URL/api/v1/batch"

PASS=0
FAIL=0

pass() { echo "  [PASS] $1"; PASS=$((PASS+1)); }
fail() { echo "  [FAIL] $1"; FAIL=$((FAIL+1)); }

# assert_http <method> <url> <expected> <json-body-or-empty> <label>
assert_http() {
  local method="$1" url="$2" expected="$3" body="$4" label="$5" code
  if [ -n "$body" ]; then
    code=$(curl -s -o /tmp/smoke_body.$$ -w "%{http_code}" -X "$method" -H 'Content-Type: application/json' -d "$body" "$url")
  else
    code=$(curl -s -o /tmp/smoke_body.$$ -w "%{http_code}" -X "$method" "$url")
  fi
  if [ "$code" = "$expected" ]; then
    pass "$label (HTTP $code)"
  else
    fail "$label (expected $expected, got $code) body=$(cat /tmp/smoke_body.$$ 2>/dev/null)"
  fi
}

# Required readiness: must come up or the test fails.
wait_for_required() {
  local url="$1" label="$2" tries=60
  echo "Waiting for $label at $url ..."
  for i in $(seq 1 $tries); do
    if curl -sf --max-time 3 "$url" >/dev/null 2>&1; then
      pass "$label is up"
      return 0
    fi
    sleep 2
  done
  fail "$label did not become ready in time"
  return 1
}

# Optional readiness: direct service ports are only reachable when running
# docker-compose locally (they are published). In Kubernetes/kind only the
# gateway is exposed (NodePort), so these are SKIPPED rather than failed.
wait_for_optional() {
  local url="$1" label="$2" tries=15
  echo "Checking $label at $url ..."
  for i in $(seq 1 $tries); do
    if curl -sf --max-time 2 "$url" >/dev/null 2>&1; then
      pass "$label is up"
      return 0
    fi
    sleep 2
  done
  echo "  [SKIP] $label not directly reachable (expected in kind; only gateway is exposed)"
  return 0
}

echo "=== 1. Readiness ==="
wait_for_required "$GATEWAY_URL/actuator/health" "gateway-service"

# Direct service readiness: published ports in docker-compose, ClusterIP-only in
# kind. Non-fatal so the same script works in both environments.
wait_for_optional "http://localhost:8081/actuator/health" "user-service"
wait_for_optional "http://localhost:8082/actuator/health" "order-service"
wait_for_optional "http://localhost:8083/actuator/health" "batch-service"

STAMP=$(date +%s)
USERNAME="smokeuser_$STAMP"
EMAIL="smoke_$STAMP@example.com"

# ---- User flow ----
echo "=== 2. User service (via gateway) ==="
USER_BODY="{\"username\":\"$USERNAME\",\"email\":\"$EMAIL\",\"password\":\"Password123\"}"
assert_http POST "$USER_URL" 201 "$USER_BODY" "create user"
USER_ID=$(jq -r '.id // empty' /tmp/smoke_body.$$ 2>/dev/null || true)
if [ -n "$USER_ID" ] && [ "$USER_ID" != "null" ]; then pass "user id returned: $USER_ID"; else fail "user id missing"; fi

assert_http GET "$USER_URL/$USER_ID" 200 "" "get user by id"
assert_http GET "$USER_URL" 200 "" "list users"

# ---- Order flow (includes Feign call to user-service) ----
echo "=== 3. Order service (via gateway, Feign -> user-service) ==="
ORDER_BODY="{\"userId\":\"$USER_ID\",\"product\":\"Smoke Widget\",\"amount\":19.99}"
assert_http POST "$ORDER_URL" 201 "$ORDER_BODY" "create order"
ORDER_ID=$(jq -r '.id // empty' /tmp/smoke_body.$$ 2>/dev/null || true)
if [ -n "$ORDER_ID" ] && [ "$ORDER_ID" != "null" ]; then pass "order id returned: $ORDER_ID"; else fail "order id missing"; fi

assert_http GET "$ORDER_URL" 200 "" "list orders"
assert_http GET "$ORDER_URL/$ORDER_ID/with-user" 200 "" "order with-user (Feign cross-service)"
FEIGN_USER=$(jq -r '.user.username // empty' /tmp/smoke_body.$$ 2>/dev/null || true)
if [ "$FEIGN_USER" = "$USERNAME" ]; then pass "Feign returned correct user ($FEIGN_USER)"; else fail "Feign user mismatch (got '$FEIGN_USER', expected '$USERNAME')"; fi

# ---- Batch flow ----
echo "=== 4. Batch service (via gateway) ==="
assert_http POST "$BATCH_URL/import-customers" 202 "" "trigger csv import job"
assert_http GET "$BATCH_URL/executions" 200 "" "list batch executions"
# allow the job a moment, then check staging
sleep 3
assert_http GET "$BATCH_URL/staging?limit=10" 200 "" "list staging records"

rm -f /tmp/smoke_body.$$

echo ""
echo "================ RESULT ================"
echo "PASSED: $PASS   FAILED: $FAIL"
echo "========================================"
if [ "$FAIL" -gt 0 ]; then exit 1; fi
