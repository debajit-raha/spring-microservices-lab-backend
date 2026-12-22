# Complete Manual Smoke Test — Oracle Cloud

Copy-paste these blocks in order. Every step prints what to look for so you can verify by eye.

---

## 0. Set up variables (run once in your Mac terminal)

```bash
export GATEWAY=http://80.225.238.148:8080
export USER_DIRECT=http://80.225.238.148:8081
export ORDER_DIRECT=http://80.225.238.148:8082
export BATCH_DIRECT=http://80.225.238.148:8083
export EUREKA=http://80.225.238.148:8761

STAMP=$(date +%s)
export USERNAME="smoke_$STAMP"
export EMAIL="smoke_$STAMP@example.com"
export PASSWORD="Password123"

echo "GATEWAY=$GATEWAY"
echo "USERNAME=$USERNAME"
echo "EMAIL=$EMAIL"
```

---

## 1. Readiness checks

### 1.1 Gateway health

```bash
curl -s "$GATEWAY/actuator/health" | jq '{status, services: .components.discoveryComposite.components.eureka.details.applications}'
```

**Expect:** `"status": "UP"` and all four services with `1` instance:
```json
{
  "status": "UP",
  "services": {
    "ORDER-SERVICE": 1,
    "GATEWAY-SERVICE": 1,
    "BATCH-SERVICE": 1,
    "USER-SERVICE": 1
  }
}
```

### 1.2 Direct service health (all three)

```bash
for svc in "$USER_DIRECT" "$ORDER_DIRECT" "$BATCH_DIRECT"; do
  echo "=== $svc ==="
  curl -s "$svc/actuator/health" | jq '{status}'
done
```

**Expect:** each prints `{"status": "UP"}`.

### 1.3 Eureka dashboard (registered instances)

```bash
curl -s -H "Accept: application/json" "$EUREKA/eureka/apps" \
  | jq '.applications.application[] | {name, instances: (.instance | length)}'
```

**Expect:** 4 entries — `GATEWAY-SERVICE`, `USER-SERVICE`, `ORDER-SERVICE`, `BATCH-SERVICE`, each with `instances: 1`.

### 1.4 Wait for gateway routing (Eureka propagation)

A healthy actuator does **not** mean the gateway can route yet. Poll a real routed endpoint until it returns `200`:

```bash
for i in $(seq 1 90); do
  code=$(curl -s -o /dev/null -w "%{http_code}" "$GATEWAY/api/v1/users")
  echo "attempt $i -> HTTP $code"
  [ "$code" = "200" ] && break
  sleep 2
done
```

**Expect:** within 30–60s, `attempt N -> HTTP 200`. If it stays `500`, Eureka hasn't propagated — wait longer, or re-check 1.3.

---

## 2. User flow (via gateway)

### 2.1 Create user

```bash
USER_RESP=$(curl -s -w "\n%{http_code}" -X POST "$GATEWAY/api/v1/users" \
  -H 'Content-Type: application/json' \
  -d "{\"username\":\"$USERNAME\",\"email\":\"$EMAIL\",\"password\":\"$PASSWORD\"}")

USER_CODE=$(echo "$USER_RESP" | tail -1)
USER_BODY=$(echo "$USER_RESP" | sed '$d')

echo "HTTP $USER_CODE"
echo "$USER_BODY" | jq .

export USER_ID=$(echo "$USER_BODY" | jq -r '.id // empty')
echo "USER_ID=$USER_ID"
```

**Expect:** `HTTP 201`, JSON body contains `"id": "<uuid>"`, `USER_ID` is non-empty.

### 2.2 Get user by ID

```bash
curl -s -w "\nHTTP %{http_code}\n" "$GATEWAY/api/v1/users/$USER_ID" | jq -s '.[0]'
```

**Expect:** `HTTP 200`, body has `"username": "smoke_<stamp>"`.

### 2.3 List users

```bash
curl -s -w "\nHTTP %{http_code}\n" "$GATEWAY/api/v1/users" \
  | head -c 500
echo
```

**Expect:** `HTTP 200`, array contains the user you created.

### 2.4 Confirm user persisted in Postgres (optional deep check)

SSH into the Oracle VM and run:

```bash
docker exec ms-postgres psql -U postgres -d userdb -c "SELECT id, username, email FROM users ORDER BY created_at DESC LIMIT 5;"
```

**Expect:** your `smoke_<stamp>` row is present.

---

## 3. Order flow (via gateway, Feign → user-service)

### 3.1 Create order (retry on 500 — Eureka lag is normal here)

```bash
ORDER_ID=""
for i in $(seq 1 30); do
  ORDER_RESP=$(curl -s -w "\n%{http_code}" -X POST "$GATEWAY/api/v1/orders" \
    -H 'Content-Type: application/json' \
    -d "{\"userId\":\"$USER_ID\",\"product\":\"Smoke Widget\",\"amount\":19.99}")
  ORDER_CODE=$(echo "$ORDER_RESP" | tail -1)
  ORDER_BODY=$(echo "$ORDER_RESP" | sed '$d')
  echo "attempt $i -> HTTP $ORDER_CODE"
  if [ "$ORDER_CODE" = "201" ]; then
    export ORDER_ID=$(echo "$ORDER_BODY" | jq -r '.id // empty')
    break
  fi
  sleep 2
done

echo "HTTP $ORDER_CODE"
echo "$ORDER_BODY" | jq .
echo "ORDER_ID=$ORDER_ID"
```

**Expect:** `HTTP 201` (may need 1–10 retries on cold start), body has `"id"`, `ORDER_ID` non-empty.

### 3.2 List orders

```bash
curl -s -o /tmp/orders.json -w "HTTP %{http_code}\n" "$GATEWAY/api/v1/orders"
jq '.[0:3]' /tmp/orders.json 2>/dev/null || jq '.content[0:3]' /tmp/orders.json
```

**Expect:** `HTTP 200`, list includes your new order.

### 3.3 Feign cross-service call — order with user

```bash
curl -s -w "\nHTTP %{http_code}\n" "$GATEWAY/api/v1/orders/$ORDER_ID/with-user" \
  | tee /tmp/withuser.txt | jq -s '.[0]'
```

**Expect:** `HTTP 200`, JSON has nested `.user`:

```json
{
  "id": "<order-uuid>",
  "userId": "<user-uuid>",
  "product": "Smoke Widget",
  "amount": 19.99,
  "user": {
    "id": "<user-uuid>",
    "username": "smoke_<stamp>",
    "email": "smoke_<stamp>@example.com"
  }
}
```

### 3.4 Verify Feign returned the right user

```bash
FEIGN_USER=$(curl -s "$GATEWAY/api/v1/orders/$ORDER_ID/with-user" | jq -r '.user.username // empty')
if [ "$FEIGN_USER" = "$USERNAME" ]; then
  echo "PASS: Feign returned correct user ($FEIGN_USER)"
else
  echo "FAIL: expected '$USERNAME', got '$FEIGN_USER'"
fi
```

**Expect:** `PASS: Feign returned correct user (smoke_<stamp>)`.

---

## 4. Batch flow (via gateway)

### 4.1 Trigger CSV import

```bash
curl -s -w "\nHTTP %{http_code}\n" -X POST "$GATEWAY/api/v1/batch/import-customers"
```

**Expect:** `HTTP 202` (Accepted). Body may be empty or contain a job id.

### 4.2 List batch executions

```bash
curl -s -w "\nHTTP %{http_code}\n" "$GATEWAY/api/v1/batch/executions" | tee /tmp/exec.json | head -c 800
echo
```

**Expect:** `HTTP 200`, JSON array of execution records — at least one recent one in `STARTED`/`COMPLETED` state.

### 4.3 Wait for job to finish, then check staging

```bash
sleep 5
curl -s -w "\nHTTP %{http_code}\n" "$GATEWAY/api/v1/batch/staging?limit=10" | tee /tmp/staging.json | head -c 800
echo
```

**Expect:** `HTTP 200`, array of staged rows (or empty array if the import CSV is empty — that's still a valid response).

### 4.4 Confirm staging rows in Postgres (optional)

SSH into the Oracle VM:

```bash
docker exec ms-postgres psql -U postgres -d batchdb -c "SELECT COUNT(*) FROM staging_customers;"
```

**Expect:** count > 0 if the import ran.

---

## 5. Negative / edge checks (bonus)

These verify the gateway returns sane errors, not 500s from mis-routing.

### 5.1 Unknown user ID

```bash
curl -s -o /dev/null -w "unknown user -> HTTP %{http_code}\n" \
  "$GATEWAY/api/v1/users/00000000-0000-0000-0000-000000000000"
```

**Expect:** `404` (not `500`).

### 5.2 Unknown order ID with-user

```bash
curl -s -o /dev/null -w "unknown order -> HTTP %{http_code}\n" \
  "$GATEWAY/api/v1/orders/00000000-0000-0000-0000-000000000000/with-user"
```

**Expect:** `404`.

### 5.3 Malformed user create

```bash
curl -s -w "\nHTTP %{http_code}\n" -X POST "$GATEWAY/api/v1/users" \
  -H 'Content-Type: application/json' \
  -d '{"username":"ab"}'
```

**Expect:** `400` with a validation error body.

### 5.4 Duplicate user

```bash
curl -s -w "\nHTTP %{http_code}\n" -X POST "$GATEWAY/api/v1/users" \
  -H 'Content-Type: application/json' \
  -d "{\"username\":\"$USERNAME\",\"email\":\"$EMAIL\",\"password\":\"$PASSWORD\"}"
```

**Expect:** `409` (Conflict) or `400`.

---

## 6. Summary scorecard

Run this at the end to print a clean PASS/FAIL table:

```bash
echo "========= SMOKE TEST SUMMARY ========="
check() {
  local name="$1" url="$2" expected="$3"
  local code=$(curl -s -o /dev/null -w "%{http_code}" "$url")
  if [ "$code" = "$expected" ]; then
    echo "  [PASS] $name (HTTP $code)"
  else
    echo "  [FAIL] $name (expected $expected, got $code)"
  fi
}

check "users list"                 "$GATEWAY/api/v1/users"                      200
check "get user"                   "$GATEWAY/api/v1/users/$USER_ID"             200
check "orders list"                "$GATEWAY/api/v1/orders"                     200
check "order with-user (Feign)"    "$GATEWAY/api/v1/orders/$ORDER_ID/with-user" 200
check "batch executions"           "$GATEWAY/api/v1/batch/executions"            200
check "batch staging"              "$GATEWAY/api/v1/batch/staging?limit=10"      200
echo "======================================"
```

**Expect:** all six `[PASS]`.

---

## 7. Live log monitoring (if something fails)

SSH into the Oracle VM in a second terminal while running the steps above:

```bash
# Tail all four services at once
docker logs -f --tail 50 gateway-service &
docker logs -f --tail 50 user-service &
docker logs -f --tail 50 order-service &
docker logs -f --tail 50 batch-service &

# Stop all tails with: kill %1 %2 %3 %4
```

Or focus on the failing service:

```bash
docker logs --tail 200 order-service | grep -iE "feign|error|exception"
```

---

## 8. Cleanup (optional)

Delete the test records after a successful run:

```bash
# Direct DB cleanup on Oracle VM
docker exec ms-postgres psql -U postgres -d userdb  -c "DELETE FROM users WHERE username LIKE 'smoke_%';"
docker exec ms-postgres psql -U postgres -d orderdb -c "DELETE FROM orders WHERE product = 'Smoke Widget';"
docker exec ms-postgres psql -U postgres -d batchdb -c "DELETE FROM staging_customers WHERE 1=1;"
```

---

## Quick copy-all (paste the whole block at once)

If you want it one-shot, this runs the full happy path and prints a summary:

```bash
set -e
GATEWAY=http://80.225.238.148:8080
STAMP=$(date +%s)
USERNAME="smoke_$STAMP"; EMAIL="smoke_$STAMP@example.com"; PASSWORD="Password123"

echo "=== 1. Wait for gateway routing ==="
for i in $(seq 1 90); do
  code=$(curl -s -o /dev/null -w "%{http_code}" "$GATEWAY/api/v1/users" || echo 000)
  [ "$code" = "200" ] && { echo "routing ready after $((i*2))s"; break; }
  echo "  attempt $i -> $code"; sleep 2
done

echo "=== 2. Create user ==="
USER_ID=$(curl -s -X POST "$GATEWAY/api/v1/users" \
  -H 'Content-Type: application/json' \
  -d "{\"username\":\"$USERNAME\",\"email\":\"$EMAIL\",\"password\":\"$PASSWORD\"}" \
  | jq -r .id)
echo "USER_ID=$USER_ID"

echo "=== 3. Get + list user ==="
curl -s -o /dev/null -w "  get user:  HTTP %{http_code}\n" "$GATEWAY/api/v1/users/$USER_ID"
curl -s -o /dev/null -w "  list user: HTTP %{http_code}\n" "$GATEWAY/api/v1/users"

echo "=== 4. Create order (with retry) ==="
for i in $(seq 1 30); do
  ORDER_RESP=$(curl -s -w "\n%{http_code}" -X POST "$GATEWAY/api/v1/orders" \
    -H 'Content-Type: application/json' \
    -d "{\"userId\":\"$USER_ID\",\"product\":\"Smoke Widget\",\"amount\":19.99}")
  code=$(echo "$ORDER_RESP" | tail -1)
  echo "  attempt $i -> $code"
  [ "$code" = "201" ] && { ORDER_ID=$(echo "$ORDER_RESP" | sed '$d' | jq -r .id); break; }
  sleep 2
done
echo "ORDER_ID=$ORDER_ID"

echo "=== 5. Order checks ==="
curl -s -o /dev/null -w "  list orders:  HTTP %{http_code}\n" "$GATEWAY/api/v1/orders"
curl -s -o /dev/null -w "  with-user:    HTTP %{http_code}\n" "$GATEWAY/api/v1/orders/$ORDER_ID/with-user"
FEIGN_USER=$(curl -s "$GATEWAY/api/v1/orders/$ORDER_ID/with-user" | jq -r '.user.username // empty')
[ "$FEIGN_USER" = "$USERNAME" ] && echo "  Feign user: PASS ($FEIGN_USER)" || echo "  Feign user: FAIL (got '$FEIGN_USER')"

echo "=== 6. Batch checks ==="
curl -s -o /dev/null -w "  trigger:      HTTP %{http_code}\n" -X POST "$GATEWAY/api/v1/batch/import-customers"
curl -s -o /dev/null -w "  executions:   HTTP %{http_code}\n" "$GATEWAY/api/v1/batch/executions"
sleep 3
curl -s -o /dev/null -w "  staging:      HTTP %{http_code}\n" "$GATEWAY/api/v1/batch/staging?limit=10"

echo "=== DONE ==="
echo "USER_ID=$USER_ID  ORDER_ID=$ORDER_ID  USERNAME=$USERNAME"
```

Run that one-shot, and you'll see every step's HTTP code and the Feign verification right in the terminal.

If any single step shows something unexpected (a `500` that never resolves to `201`, a `404` on a freshly created ID, a Feign mismatch), paste the exact line plus the corresponding service's log tail from step 7 and I'll pinpoint the hop.