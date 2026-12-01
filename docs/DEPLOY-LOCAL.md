# Deploy Locally (Docker Compose and kind)

This guide is self-contained. It assumes you have never run this project before.
It covers both local options:

- **Docker Compose** — fastest; six containers, every port published on localhost.
- **kind (Kubernetes in Docker)** — a real single-node Kubernetes cluster; only the
  gateway is exposed on the host.

Nothing here needs a cloud account. You do need Docker and JDK 21.

---

## 1. What runs and on which port

| Service | Container/K8s name | Port | Purpose |
|---|---|---|---|
| discovery-service | discovery-service | 8761 | Eureka registry |
| gateway-service | gateway-service | 8080 | Public entry point |
| user-service | user-service | 8081 | Users (PostgreSQL `userdb`) |
| order-service | order-service | 8082 | Orders + Feign to user-service (`orderdb`) |
| batch-service | batch-service | 8083 | CSV batch jobs (`batchdb`) |
| PostgreSQL | postgres / ms-postgres | 5432 | One server, three databases |

Databases are created automatically by `docker/postgres/init/01-create-dbs.sh`:
`userdb`, `orderdb`, `batchdb`.

---

## 2. Install the tools

### macOS (Homebrew)

```bash
brew install --cask docker
open -a Docker                      # wait until Docker Desktop says "Engine running"
brew install openjdk@21 kind kubectl jq
```

Set JDK 21 for the current shell:

```bash
export JAVA_HOME=$(/usr/libexec/java_home -v 21)
export PATH="$JAVA_HOME/bin:$PATH"
java -version                       # must print 21.x
```

If `java -version` still prints 24/25, fix `JAVA_HOME` before continuing. Lombok
1.18.36 fails on JDK 24+ with `TypeTag :: UNKNOWN`.

### Ubuntu / Debian

```bash
sudo apt-get update
sudo apt-get install -y openjdk-21-jdk jq curl
# Docker Engine + Compose plugin (official repo):
sudo install -m 0755 -d /etc/apt/keyrings
curl -fsSL https://download.docker.com/linux/ubuntu/gpg | sudo gpg --dearmor -o /etc/apt/keyrings/docker.gpg
echo "deb [arch=$(dpkg --print-architecture) signed-by=/etc/apt/keyrings/docker.gpg] https://download.docker.com/linux/ubuntu $(. /etc/os-release && echo $VERSION_CODENAME) stable" | sudo tee /etc/apt/sources.list.d/docker.list >/dev/null
sudo apt-get update
sudo apt-get install -y docker-ce docker-ce-cli containerd.io docker-buildx-plugin docker-compose-plugin
sudo usermod -aG docker "$USER"
newgrp docker

export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64
export PATH="$JAVA_HOME/bin:$PATH"
```

Install kind and kubectl (Linux amd64):

```bash
curl -Lo ./kind https://kind.sigs.k8s.io/dl/v0.32.0/kind-linux-amd64
chmod +x ./kind && sudo mv ./kind /usr/local/bin/kind

curl -LO "https://dl.k8s.io/release/$(curl -L -s https://dl.k8s.io/release/stable.txt)/bin/linux/amd64/kubectl"
chmod +x kubectl && sudo mv kubectl /usr/local/bin/kubectl
```

Windows users must run the same commands inside WSL2 with Docker Desktop's WSL
integration enabled.

Verify everything:

```bash
java -version
./mvnw -version
docker version
docker compose version
jq --version
kind version
kubectl version --client
```

Docker Desktop needs at least **4 GB RAM** allocated (Settings > Resources).

---

## 3. Get the code

```bash
git clone <YOUR_REPO_URL> spring-microservices-lab
cd spring-microservices-lab
```

If you do not have a repository yet, create one:

```bash
git init
git add .
git commit -m "initial commit"
# GitHub UI: https://github.com/new  -> create empty repo
git remote add origin https://github.com/<OWNER>/<REPO>.git
git branch -M main
git push -u origin main
```

---

## 4. Build the jars and run all tests

```bash
export JAVA_HOME=$(/usr/libexec/java_home -v 21)   # macOS
./mvnw -B clean verify
```

Expected:

```
Tests run: 33, Failures: 0, Errors: 0, Skipped: 0
BUILD SUCCESS
```

Per module: Discovery 1, Gateway 3, User 12, Order 13, Batch 4.

Build jars without tests (needed before any `docker build`):

```bash
./mvnw -B clean package -DskipTests
```

Every Dockerfile copies `target/*.jar`, so this step is mandatory. `target/` is
gitignored; a fresh clone has no jars until you build.

---

## 5. Build the five images manually

Run from the repository root:

```bash
for s in discovery-service gateway-service user-service order-service batch-service; do
  docker build -t "microservices/${s}:latest" "./${s}"
done
```

Verify:

```bash
docker images | grep microservices/
```

The batch image also contains `/app/data/imports/customers.csv` because its
Dockerfile runs `COPY data /app/data`. Compose and kind override that path with a
volume/ConfigMap.

**Values to replace:** none. There are no cloud credentials in the local path.

---

## 6. Option A — Docker Compose

### 6.1 Create the env file

Compose does **not** auto-load `.env.aws`; you must pass `--env-file`. Generate a
password (any non-empty value works locally):

```bash
DB_PASSWORD=$(openssl rand -base64 24 | tr -d '/+=' | head -c 24)
cat > .env.aws <<EOF
DB_USER=postgres
DB_PASSWORD=${DB_PASSWORD}
EOF
chmod 600 .env.aws
```

If `DB_PASSWORD` is empty or missing, Compose stops with:

```
DB_PASSWORD is required - pass --env-file .env.aws
```

(This is deliberate. Postgres otherwise exits with
`Database is uninitialized and superuser password is not specified.`)

### 6.2 Start the stack

```bash
docker compose --env-file .env.aws -f docker-compose.aws.yml up -d --build
docker compose --env-file .env.aws -f docker-compose.aws.yml ps
```

Expected: `ms-postgres` is `healthy`; five services are `Up`. Ports published:
8761, 8080, 8081, 8082, 8083.

Watch startup if needed:

```bash
docker compose --env-file .env.aws -f docker-compose.aws.yml logs -f gateway-service
```

The first start can take ~30 seconds before Eureka routes are ready. A manual
`curl` during that window can return HTTP 500; the smoke test waits for this.

### 6.3 Run the end-to-end smoke test

```bash
./scripts/smoke-test.sh http://localhost:8080
```

Expected exactly:

```
PASSED: 17   FAILED: 0
```

The 17 checks are: readiness (gateway + 3 direct services + gateway routing),
user create/get/list, order create/list/with-user (Feign), and batch
import/executions/staging.

What it proves:
- gateway routes `/api/v1/users`, `/api/v1/orders`, `/api/v1/batch`
- order-service calls user-service through Eureka + Feign
- batch-service reads the CSV and writes staging rows
- `X-Correlation-ID` is generated and forwarded

### 6.4 Manual checks

```bash
curl -s http://localhost:8080/actuator/health

curl -s -X POST http://localhost:8080/api/v1/users \
  -H 'Content-Type: application/json' \
  -d '{"username":"alice","email":"alice@example.com","password":"Password123"}'

curl -s http://localhost:8080/api/v1/users

curl -s -D - -o /dev/null http://localhost:8080/api/v1/users | grep -i x-correlation-id
curl -s http://localhost:8080/actuator/prometheus | head
```

### 6.5 Inspect the databases

```bash
docker exec ms-postgres psql -U postgres -d userdb  -c "SELECT count(*) FROM users;"
docker exec ms-postgres psql -U postgres -d orderdb -c "SELECT count(*) FROM orders;"
docker exec ms-postgres psql -U postgres -d batchdb -c "SELECT count(*) FROM customer_staging;"
docker exec ms-postgres psql -U postgres -d batchdb \
  -c "SELECT job_execution_id,status,exit_code FROM batch_job_execution ORDER BY job_execution_id DESC LIMIT 5;"
```

Expected: staging rows exist (the sample CSV has 7 rows) and executions are
`COMPLETED`. The daily `parameterizedImportJob` runs at 03:00, not every minute.

### 6.6 Stop

```bash
docker compose --env-file .env.aws -f docker-compose.aws.yml down
# also delete the database volume:
docker compose --env-file .env.aws -f docker-compose.aws.yml down -v
```

---

## 7. Option B — kind (local Kubernetes)

Only the gateway is exposed on the host: NodePort `30080` is mapped to host
`8080` by `k8s/kind-config.yaml`. The other services are ClusterIP-internal.

### 7.1 One command

```bash
export JAVA_HOME=$(/usr/libexec/java_home -v 21)
./scripts/deploy-kind.sh
```

The script:
1. verifies `java` is major version 21 (else exits with a clear error),
2. `cd`s to the repository root,
3. runs `./mvnw -B clean package -DskipTests`,
4. deletes any existing cluster with the same name and recreates it,
5. selects context `kind-microservices`,
6. builds `microservices/<service>:latest` for all five services,
7. loads each image into the node,
8. applies all `k8s/*.yaml`,
9. waits for all six pods to be Ready.

### 7.2 The same steps manually

```bash
export JAVA_HOME=$(/usr/libexec/java_home -v 21)

# 1. jars
./mvnw -B clean package -DskipTests

# 2. cluster (config has name: microservices)
kind delete cluster --name microservices >/dev/null 2>&1 || true
kind create cluster --config k8s/kind-config.yaml

# 3. context
kubectl config use-context kind-microservices
kubectl get nodes                     # microservices-control-plane Ready

# 4. images
for s in discovery-service gateway-service user-service order-service batch-service; do
  docker build -t "microservices/${s}:latest" "./${s}"
done

# 5. load into the node (quote the tag!)
for s in discovery-service gateway-service user-service order-service batch-service; do
  kind load docker-image "microservices/${s}:latest" --name microservices
done

# 6. manifests (order matters)
kubectl apply -f k8s/00-namespace.yaml
kubectl apply -f k8s/01-postgres.yaml
kubectl apply -f k8s/02-discovery.yaml
kubectl apply -f k8s/03-gateway.yaml
kubectl apply -f k8s/04-user.yaml
kubectl apply -f k8s/05-order.yaml
kubectl apply -f k8s/06-batch.yaml

# 7. wait
kubectl wait --for=condition=ready pod -l app=postgres          -n microservices --timeout=180s
kubectl wait --for=condition=ready pod -l app=discovery-service -n microservices --timeout=180s
kubectl wait --for=condition=ready pod -l app=gateway-service   -n microservices --timeout=180s
kubectl wait --for=condition=ready pod -l app=user-service      -n microservices --timeout=240s
kubectl wait --for=condition=ready pod -l app=order-service     -n microservices --timeout=240s
kubectl wait --for=condition=ready pod -l app=batch-service     -n microservices --timeout=240s
```

The user/order/batch deployments contain a `wait-for-postgres` init container, so
they no longer restart while Postgres initializes.

### 7.3 Verify kind

```bash
kubectl get pods -n microservices
```

Expected: six pods `Running 1/1`, **RESTARTS 0**.

```bash
./scripts/smoke-test.sh http://localhost:8080
```

Expected:

```
PASSED: 14   FAILED: 0
```

The three direct-port checks (`localhost:8081-8083`) show `[SKIP]` because only
the gateway is exposed. That is correct.

Inspect the batch database:

```bash
kubectl exec -n microservices deploy/postgres -- \
  psql -U postgres -d batchdb -c "SELECT count(*) FROM customer_staging;"

kubectl exec -n microservices deploy/postgres -- \
  psql -U postgres -d batchdb -c \
  "SELECT job_execution_id,status,exit_code FROM batch_job_execution ORDER BY job_execution_id DESC LIMIT 5;"
```

Inspect discovery and metrics:

```bash
kubectl port-forward -n microservices svc/discovery-service 8761:8761 &
curl -s http://localhost:8761/eureka/apps | head
kubectl port-forward -n microservices svc/gateway-service 8080:8080 &
curl -s http://localhost:8080/actuator/prometheus | head
```

Logs:

```bash
kubectl logs -n microservices deploy/gateway-service -f
kubectl logs -n microservices deploy/batch-service --tail=100
```

### 7.4 zsh image-tag warning

In zsh, an unquoted `$s:latest` is treated as a parameter modifier and silently
produces a wrong tag such as `microservices/discovery-serviceatest:latest`.
Always quote: `docker build -t "microservices/${s}:latest" "./${s}"`.

### 7.5 Delete the cluster

```bash
kind delete cluster --name microservices
```

---

## 8. Credential/value replacement matrix

| File | Key | Replace with | Where to get it | Command |
|---|---|---|---|---|
| `.env.aws` (Compose) | `DB_USER` | `postgres` (or your choice) | You choose | literal |
| `.env.aws` (Compose) | `DB_PASSWORD` | any non-empty password | Generate locally | `openssl rand -base64 24 \| tr -d '/+=' \| head -c 24` |
| `k8s/00-namespace.yaml` | `DB_PASSWORD` | local demo password | Already `smoketest123`; change if you want | edit the Secret |
| `k8s/06-batch.yaml` | `customers.csv` | sample data | Edit the ConfigMap inline | literal |

There are **no cloud secrets** in the local path. `.env.aws` is gitignored.

---

## 9. Troubleshooting

| Symptom | Cause | Fix |
|---|---|---|
| `TypeTag :: UNKNOWN` | JDK 24/25 | Use JDK 21 and set `JAVA_HOME` |
| `DB_PASSWORD is required` | Compose did not load `.env.aws` | Add `--env-file .env.aws` |
| Postgres exits: "superuser password is not specified" | empty `DB_PASSWORD` | Put a non-empty value in `.env.aws` |
| `no source files were specified` during docker build | jars missing | `./mvnw -B clean package -DskipTests` |
| Compose gateway fails: "port 8080 already allocated" | another process/kind cluster uses 8080 | `kind delete cluster --name microservices` or stop the other process |
| kind pods `ImagePullBackOff` | wrong kubectl context or images not loaded | `kubectl config use-context kind-microservices`, then `kind load docker-image` |
| kind not ready / wrong cluster | stale context | `kubectl config use-context kind-microservices` |
| smoke test returns 500 right after startup | Eureka has not propagated yet | wait; the script polls automatically |
| batch import 202 but no rows | CSV missing | Compose mounts `batch-service/data`; kind uses ConfigMap `batch-csv`; the image also bakes the CSV |
| direct-port checks `[SKIP]` | kind only exposes the gateway | expected; not a failure |
| `docker compose` warns `.env` not found | you used no `--env-file` | add the flag |

---

## 10. What to record for a demo

1. `java -version` and `docker version`.
2. `./mvnw -B clean verify` ending in `BUILD SUCCESS` with 33 tests.
3. `docker compose ... up -d --build` and `ps` showing six containers.
4. `./scripts/smoke-test.sh http://localhost:8080` ending in `PASSED: 17 FAILED: 0`.
5. `psql` showing 7 staging rows and `COMPLETED` job executions.
6. `./scripts/deploy-kind.sh`, `kubectl get pods` (six Running, 0 restarts).
7. `./scripts/smoke-test.sh` ending in `PASSED: 14 FAILED: 0`.
8. `kind delete cluster --name microservices`.
