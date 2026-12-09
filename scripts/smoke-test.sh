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

#Bash parameter expansion
GATEWAY_URL="${1:-http://localhost:8080}"
USER_URL="$GATEWAY_URL/api/v1/users"
ORDER_URL="$GATEWAY_URL/api/v1/orders"
BATCH_URL="$GATEWAY_URL/api/v1/batch"

# Derive scheme+host from the gateway URL so the optional direct-port checks
# look at the same machine you are testing (localhost, kind, or a remote VM).
#GATEWAY_URL = "http://192.168.1.6:8080/api"

SCHEME="${GATEWAY_URL%%://*}"
# SCHEME = "http"
HOSTPORT="${GATEWAY_URL#*://}"
#HOSTPORT = 192.168.1.6:8080/api
HOST="${HOSTPORT%%/*}"
#HOST = 192.168.1.6:8080
HOST="${HOST%%:*}"
# HOST = 192.168.1.6

PASS=0
FAIL=0

pass() { echo "  [PASS] $1"; PASS=$((PASS+1)); }
fail() { echo "  [FAIL] $1"; FAIL=$((FAIL+1)); }

# assert_http <method> <url> <expected> <json-body-or-empty> <label> [retries]
# retries defaults to 1. Use it for the first cross-service call: order-service
# has its own Eureka client cache, which can lag a few seconds behind the
# gateway even after the gateway can route to user-service.
assert_http() {
  local method="$1" url="$2" expected="$3" body="$4" label="$5" retries="${6:-1}"
  local code attempt
  for attempt in $(seq 1 "$retries"); do
    if [ -n "$body" ]; then
      code=$(curl -s --max-time 15 -o /tmp/smoke_body.$$ -w "%{http_code}" -X "$method" -H 'Content-Type: application/json' -d "$body" "$url")
    else
      code=$(curl -s --max-time 15 -o /tmp/smoke_body.$$ -w "%{http_code}" -X "$method" "$url")
    fi
    if [ "$code" = "$expected" ]; then
      pass "$label (HTTP $code)"
      return 0
    fi
    if [ "$attempt" -lt "$retries" ]; then sleep 2; fi
  done
  fail "$label (expected $expected, got $code) body=$(cat /tmp/smoke_body.$$ 2>/dev/null)"
  return 1
}

# Required readiness: must come up or the test fails.
wait_for_required() {
  local url="$1" label="$2" tries=60
  echo "Waiting for $label at $url ..."
  for _ in $(seq 1 $tries); do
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
  local url="$1" label="$2" tries=5
  echo "Checking $label at $url ..."
  for _ in $(seq 1 $tries); do
    if curl -sf --max-time 2 "$url" >/dev/null 2>&1; then
      pass "$label is up"
      return 0
    fi
    sleep 2
  done
  echo "  [SKIP] $label not directly reachable (expected in kind/Azure/Oracle; only gateway is exposed)"
  return 0
}

# Actuator health on the gateway does NOT mean Eureka has already propagated
# the routes. Without this wait, the first real request can return 500 for
# ~30 seconds after startup. Poll a real routed endpoint instead.
wait_for_gateway_route() {
  local url="$1" tries=90 code
  echo "Waiting for gateway routing (Eureka registration) at $url ..."
  for _ in $(seq 1 $tries); do
    code=$(curl -s --max-time 3 -o /dev/null -w "%{http_code}" "$url" || true)
    if [ "$code" = "200" ]; then
      pass "gateway routing is ready"
      return 0
    fi
    sleep 2
  done
  fail "gateway routing did not become ready in time"
  return 1
}

echo "=== 1. Readiness ==="
wait_for_required "$GATEWAY_URL/actuator/health" "gateway-service"

# Direct service readiness: published ports in docker-compose, ClusterIP-only in
# kind/Azure/Oracle. Non-fatal so the same script works everywhere.
wait_for_optional "$SCHEME://$HOST:8081/actuator/health" "user-service"
wait_for_optional "$SCHEME://$HOST:8082/actuator/health" "order-service"
wait_for_optional "$SCHEME://$HOST:8083/actuator/health" "batch-service"

# Wait for Eureka propagation before asserting real business flows.
wait_for_gateway_route "$USER_URL" || true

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
assert_http POST "$ORDER_URL" 201 "$ORDER_BODY" "create order" 30
ORDER_ID=$(jq -r '.id // empty' /tmp/smoke_body.$$ 2>/dev/null || true)
if [ -n "$ORDER_ID" ] && [ "$ORDER_ID" != "null" ]; then pass "order id returned: $ORDER_ID"; else fail "order id missing"; fi

assert_http GET "$ORDER_URL" 200 "" "list orders"
assert_http GET "$ORDER_URL/$ORDER_ID/with-user" 200 "" "order with-user (Feign cross-service)"
FEIGN_USER=$(jq -r '.user.username // empty' /tmp/smoke_body.$$ 2>/dev/null || true)
if [ "$FEIGN_USER" = "$USERNAME" ]; then pass "Feign returned correct user ($FEIGN_USER)"; else fail "Feign user mismatch (got '$FEIGN_USER', expected '$USERNAME')"; fi

# ---- Batch flow ----
echo "=== 4. Batch service (via gateway) ==="
assert_http POST "$BATCH_URL/import-customers" 202 "" "trigger csv import job" 15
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
