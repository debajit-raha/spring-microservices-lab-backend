# Spring Microservices Lab

Five Spring Boot 3.5 services (Discovery, Gateway, User, Order, Batch) behind a
Spring Cloud Gateway, with PostgreSQL, Flyway migrations, Eureka discovery, Feign
cross-service calls, Spring Batch jobs, and full CI/CD.

| Service | Port | Purpose |
|---------|------|---------|
| discovery-service | 8761 | Eureka service registry |
| gateway-service | 8080 | Single public entry point, routes to services |
| user-service | 8081 | User CRUD (PostgreSQL userdb) |
| order-service | 8082 | Orders + Feign call to user-service (PostgreSQL orderdb) |
| batch-service | 8083 | CSV import batch jobs (PostgreSQL batchdb) |

Target runtime: Java 21. The Maven wrapper (./mvnw) pins Maven 3.9.10.

---

## 0. Prerequisites

- JDK 21 (required). Newer JDKs 24/25 break Lombok 1.18.36 with ExceptionInInitializerError TypeTag UNKNOWN.
- Docker and Docker Compose v2.
- jq (used by the smoke test to read JSON responses).
- kind and kubectl (only for the Kubernetes section).

Verify your tools:

~~~bash
java -version          # must say 21.x
./mvnw -version
docker version
docker compose version
jq --version
kind version
kubectl version --client
~~~

If you have several JDKs, point JAVA_HOME at 21. Find it first:

~~~bash
/usr/libexec/java_home -v 21          # macOS
# Linux: update-alternatives --list java, or ls /usr/lib/jvm
export JAVA_HOME=$(/usr/libexec/java_home -v 21)   # macOS
export PATH="$JAVA_HOME/bin:$PATH"
~~~

The commands in this README assume JDK 21 is the default `java`. `scripts/deploy-kind.sh`
checks this and refuses to run on another major version.

---

## 1. Run locally with Docker Compose (fastest full stack)

Docker Compose only auto-loads a file named `.env`, NOT `.env.aws`. Use
`--env-file` explicitly (the CI/CD workflows do the same):

~~~bash
cat > .env.aws <<'EOF'
DB_USER=postgres
DB_PASSWORD=smoketest123
EOF

docker compose --env-file .env.aws -f docker-compose.aws.yml up -d --build
docker compose --env-file .env.aws -f docker-compose.aws.yml ps
~~~

If `DB_PASSWORD` is missing, Compose now stops immediately with
`DB_PASSWORD is required - pass --env-file .env.aws` instead of starting a
Postgres container that exits with "superuser password is not specified".

Wait until postgres shows healthy and all five services are Up. Then run the
end-to-end smoke test (creates a user, an order, calls the Feign endpoint, and
triggers the batch job):

~~~bash
./scripts/smoke-test.sh http://localhost:8080
~~~

Expected result:

~~~
PASSED: 17   FAILED: 0
~~~

Manual checks (payload files live in examples/):

~~~bash
curl -s http://localhost:8080/actuator/health
curl -s -X POST http://localhost:8080/api/v1/users -H "Content-Type: application/json" -d @examples/create-user.json
curl -s http://localhost:8080/api/v1/users
~~~

Stop and remove everything, including the database volume:

~~~bash
docker compose --env-file .env.aws -f docker-compose.aws.yml down -v
~~~

Note: the Postgres init scripts create userdb, orderdb and batchdb. Always set
DB_PASSWORD to a non-empty value; an empty password is rejected by Postgres.

The smoke test waits for Eureka to propagate routes before asserting business
flows. Right after `up`, an immediate manual `curl` can still return HTTP 500 for
roughly 30 seconds; that is Eureka registration lag, not a broken service.

---

## 2. Build and run the automated tests

Unit + integration tests run the same way in CI and locally.

~~~bash
./mvnw -B clean verify
~~~

Expected: **33 tests, 0 failures, BUILD SUCCESS**
(Discovery 1, Gateway 3, User 12, Order 13, Batch 4). This was verified on
JDK 21.0.13.

Run a single module:

~~~bash
./mvnw -B -pl user-service test
~~~

---

## 3. Deploy to local Kubernetes (kind)

> Full standalone guide for both Compose and kind, including every manual step:
> **[docs/DEPLOY-LOCAL.md](docs/DEPLOY-LOCAL.md)**.

Kind runs a real Kubernetes node inside Docker. Only the gateway is exposed on
the host at http://localhost:8080 (via NodePort 30080 mapped to host port 8080).
The other services stay ClusterIP-internal, which mirrors production.

### 3.1 One command (recommended)

~~~bash
./scripts/deploy-kind.sh
~~~

That script performs every manual step below. Read the manual steps to understand
what it does.

### 3.2 Manual steps

Step 1 - Build all jars (JDK 21):

~~~bash
./mvnw -B clean package -DskipTests
~~~

Step 2 - Create the kind cluster with the gateway port mapping:

~~~bash
kind create cluster --config k8s/kind-config.yaml
~~~

Step 3 - Select the correct cluster context. This is critical: an unset or stale
context makes kubectl target the wrong cluster, and pods stay in ImagePullBackOff.

~~~bash
kubectl config use-context kind-microservices
kubectl get nodes
~~~

Expected node name: microservices-control-plane, status Ready.

Step 4 - Build one image per service (quote the tag; see the zsh warning below):

~~~bash
docker build -t microservices/discovery-service:latest ./discovery-service
docker build -t microservices/gateway-service:latest ./gateway-service
docker build -t microservices/user-service:latest ./user-service
docker build -t microservices/order-service:latest ./order-service
docker build -t microservices/batch-service:latest ./batch-service
~~~

Step 5 - Load the images into the kind node (they are local, not in a registry):

~~~bash
kind load docker-image microservices/discovery-service:latest --name microservices
kind load docker-image microservices/gateway-service:latest --name microservices
kind load docker-image microservices/user-service:latest --name microservices
kind load docker-image microservices/order-service:latest --name microservices
kind load docker-image microservices/batch-service:latest --name microservices
~~~

Step 6 - Apply the manifests in order:

~~~bash
kubectl apply -f k8s/00-namespace.yaml
kubectl apply -f k8s/01-postgres.yaml
kubectl apply -f k8s/02-discovery.yaml
kubectl apply -f k8s/03-gateway.yaml
kubectl apply -f k8s/04-user.yaml
kubectl apply -f k8s/05-order.yaml
kubectl apply -f k8s/06-batch.yaml
~~~

Step 7 - Wait for pods to become ready:

~~~bash
kubectl wait --for=condition=ready pod -l app=postgres -n microservices --timeout=180s
kubectl wait --for=condition=ready pod -l app=discovery-service -n microservices --timeout=180s
kubectl wait --for=condition=ready pod -l app=gateway-service -n microservices --timeout=180s
kubectl wait --for=condition=ready pod -l app=user-service -n microservices --timeout=240s
kubectl wait --for=condition=ready pod -l app=order-service -n microservices --timeout=240s
kubectl wait --for=condition=ready pod -l app=batch-service -n microservices --timeout=240s
~~~

### 3.3 WARNING about zsh and image tags

In zsh, an unquoted $s:latest is parsed as a :l parameter modifier and silently
produces a wrong tag such as microservices/discovery-serviceatest:latest. Always
quote the tag: docker build -t "microservices/${s}:latest" ./$s. The deploy-kind.sh
script already quotes correctly.

### 3.4 Verify the kind deployment

~~~bash
kubectl get pods -n microservices
~~~

All pods should be Running 1/1 with 0 restarts. The user/order/batch
deployments have a `wait-for-postgres` init container, so Flyway no longer races
Postgres startup (the previous manifests allowed 1-3 restarts).

Run the smoke test through the gateway:

~~~bash
./scripts/smoke-test.sh http://localhost:8080
~~~

Expected: PASSED: 14 FAILED: 0. The three direct-port checks for user (8081),
order (8082) and batch (8083) show [SKIP] in kind because only the gateway is
exposed. This is correct and expected.

Inspect the batch result directly in Postgres:

~~~bash
kubectl exec -n microservices deploy/postgres -- psql -U postgres -d batchdb -c "SELECT count(*) FROM customer_staging;"
kubectl exec -n microservices deploy/postgres -- psql -U postgres -d batchdb -c "SELECT status, exit_code FROM batch_job_execution ORDER BY job_execution_id DESC LIMIT 2;"
~~~

Expected: a non-zero staging count and executions COMPLETED.

### 3.5 Useful kind commands

~~~bash
kubectl logs -n microservices deploy/gateway-service -f
kubectl port-forward -n microservices svc/user-service 8081:8081
kubectl get svc -n microservices
kind delete cluster --name microservices
~~~

---

## 4. Deploy to AWS (EC2 + Docker Compose, via GitHub Actions)

> Full standalone guide with registration, IAM/OIDC, EC2 console fields,
> credential lookup commands, image build, secrets and verification:
> **[docs/DEPLOY-AWS.md](docs/DEPLOY-AWS.md)**.

Workflow file: .github/workflows/deploy-aws.yml. It runs the tests, then deploys
over AWS Systems Manager (SSM) to an EC2 instance tagged Role=microservices-backend.

### 4.1 One-time AWS setup

1. Launch an EC2 instance (Amazon Linux 2023). For a real run of all five JVMs
   plus Postgres use t3.medium (4 GB); t3.small (2 GB) is the practical minimum. **Free-tier honesty:** the
   free-tier t3.micro/t2.micro has 1 GB RAM and will not comfortably run this
   full stack. The stack fits comfortably in the Oracle Always Free Ampere VM or
   locally in kind.
2. Tag it: key Role, value microservices-backend.
3. Attach an IAM instance profile with the AmazonSSMManagedInstanceCore policy.
4. Install Docker and the Compose plugin on the instance:

~~~bash
sudo dnf install -y docker git unzip java-21-amazon-corretto-devel
sudo systemctl enable --now docker
sudo usermod -aG docker ec2-user
sudo mkdir -p /usr/libexec/docker/cli-plugins
sudo curl -SL https://github.com/docker/compose/releases/latest/download/docker-compose-linux-x86_64 -o /usr/libexec/docker/cli-plugins/docker-compose
sudo chmod +x /usr/libexec/docker/cli-plugins/docker-compose
~~~

JDK 21 is required on the instance because the repository does not commit
`target/` jars. The deploy workflow builds the jars on the instance before
`docker compose --build` runs.

5. Clone the repo on the instance:

~~~bash
sudo mkdir -p /opt/spring-microservices-lab
sudo chown ec2-user:ec2-user /opt/spring-microservices-lab
git clone <YOUR_REPO_URL> /opt/spring-microservices-lab
~~~

6. Create the environment file with real values. It must NOT be committed:

~~~bash
cat > /opt/spring-microservices-lab/.env.aws <<'EOF'
DB_USER=postgres
DB_PASSWORD=ChangeMeStrongPassword
EOF
chmod 600 /opt/spring-microservices-lab/.env.aws
~~~

7. Create an IAM OIDC provider for GitHub and an IAM role GitHubActionsDeployRole
   trusted by token.actions.githubusercontent.com. Attach a policy allowing
   ssm:SendCommand and ssm:GetCommandInvocation.

### 4.2 Required GitHub configuration

| Type | Name | Value |
|------|------|-------|
| Variable | AWS_DEPLOY_ROLE_ARN | arn:aws:iam::YOUR_ACCOUNT_ID:role/GitHubActionsDeployRole |
| Variable | AWS_REGION (optional) | e.g. us-east-1 |

Do NOT hardcode the ARN in the workflow. The old file had a literal placeholder
arn:aws:iam::<ACCOUNT_ID>:role/... which can never authenticate. It now reads
vars.AWS_DEPLOY_ROLE_ARN.

### 4.3 Deploy

Push to main, or run the workflow manually from the Actions tab. The workflow:

1. Runs ./mvnw -B clean verify (tests gate deployment).
2. Assumes the AWS role via OIDC.
3. Sends an SSM command that runs these on the instance:

~~~bash
cd /opt/spring-microservices-lab
git -c safe.directory=/opt/spring-microservices-lab pull origin main
./mvnw -B clean package -DskipTests
docker compose --env-file .env.aws -f docker-compose.aws.yml up -d --build
docker image prune -f
~~~

The workflow now waits for the SSM command to finish and fails (with the remote
stdout/stderr) if the deployment fails. Before the fix it returned success as
soon as the command was sent.

### 4.4 Verify on the instance

~~~bash
docker compose --env-file .env.aws -f docker-compose.aws.yml ps
curl -s http://localhost:8080/actuator/health
~~~

Open port 8080 in the instance security group if you want external access.

---

## 5. Deploy to Azure (Container Apps, via GitHub Actions)

> Full standalone guide with registration, service principal + federated
> credential, GHCR token, image build/push, every portal field, secrets and
> verification: **[docs/DEPLOY-AZURE.md](docs/DEPLOY-AZURE.md)**.

Workflow file: .github/workflows/deploy-azure.yml. It builds four service images
(gateway, user, order, batch), pushes them to GHCR, and rolls them onto the
Container Apps created by azure/deploy-azure.sh.

Azure uses the **managed Eureka Server for Spring** Java component instead of
running the discovery-service image. This removes one always-on container and
is the Azure-native, documented way to provide service discovery. All four apps
are connected to it with `--bind`, which injects
`eureka.client.service-url.defaultZone` automatically. (A manually typed
`http://eureka-component:8761/eureka/` environment variable is not guaranteed to
work and was removed.)

The database is an Azure PostgreSQL Flexible Server (Burstable B1MS, 32 GB,
12-month free offer) with three databases: userdb, orderdb, batchdb.

### 5.1 One-time Azure setup

1. Create an account at https://azure.microsoft.com/free, install the Azure CLI,
   then log in:

~~~bash
az login
az account set --subscription <YOUR_SUBSCRIPTION_ID>
az account show --query "{name:name, id:id, tenant:tenantId}" -o table
~~~

2. Create a service principal for GitHub OIDC (no client secret is stored) and
   grant it Contributor on the subscription:

~~~bash
az ad sp create-for-rbac \
  --name github-actions-aca \
  --role Contributor \
  --scopes /subscriptions/<YOUR_SUBSCRIPTION_ID> \
  --create-password false
~~~

`--create-password false` means no client secret is created at all. The output
contains `appId` (client id) and `tenant`; those are the only values you need.
Create a federated credential trusted by this repository's main branch:

~~~bash
cat > gh-oidc.json <<'EOF'
{
  "name": "github-main",
  "issuer": "https://token.actions.githubusercontent.com",
  "subject": "repo:OWNER/REPO:ref:refs/heads/main",
  "audiences": ["api://AzureADTokenExchange"]
}
EOF
az ad app federated-credential create \
  --id <APP_ID_FROM_PREVIOUS_COMMAND> \
  --parameters gh-oidc.json
rm -f gh-oidc.json
~~~

Store `appId` as AZURE_CLIENT_ID, `tenant` as AZURE_TENANT_ID, and your
subscription id as AZURE_SUBSCRIPTION_ID in GitHub repository secrets.

3. Create the infrastructure. The Container Apps reference the GHCR image names
   immediately; the first revisions cannot pull until the first workflow push
   completes, which is expected. Then push to main (or run the workflow) to
   build/push the images and roll them onto the apps:

~~~bash
export DB_PASSWORD='<strong-password>'
export GITHUB_REPO='owner/repo'          # same value as github.repository
export GITHUB_TOKEN='<ghcr-token>'       # needs read:packages
export GITHUB_ACTOR='<github-username>'
./azure/deploy-azure.sh
~~~

`GITHUB_TOKEN` must be a classic PAT with `read:packages` (or a fine-grained
token with Packages read access) because GHCR packages are private by default.
The script passes these registry credentials to each Container App so the apps
can pull the images on their own.

### 5.2 Required GitHub secrets

| Type | Name |
|------|------|
| Secret | AZURE_CLIENT_ID |
| Secret | AZURE_TENANT_ID |
| Secret | AZURE_SUBSCRIPTION_ID |

### 5.3 Correct ports (critical)

`deploy-azure.sh` creates each app with its real port:

| Service | target-port | Ingress |
|---------|-------------|---------|
| user-service | 8081 | internal |
| order-service | 8082 | internal |
| batch-service | 8083 | internal |
| gateway-service | 8080 | external |

The managed Eureka component listens on its own managed endpoint; discovery-service
is not deployed as a container app on Azure.

An earlier version forced every internal service to `--target-port 8080`, which
broke the Container Apps health probes. It also passed
`--scale-rule-http-concurrency`/`--min-replicas`/`--max-replicas` to
`az containerapp up`, which does not accept those flags. The workflow now uses
`az containerapp update --image`, which keeps the ports, env vars, Eureka binding
and registry credentials created by the script.

### 5.4 Deploy and verify

Push to main or run the workflow. The workflow fails clearly if the
infrastructure does not exist yet (run `azure/deploy-azure.sh` once first).

~~~bash
gh workflow run "Deploy Backend to Azure Container Apps"
gh run list --workflow "Deploy Backend to Azure Container Apps" --limit 1
gh run watch
~~~

Get the public gateway URL and run the smoke test:

~~~bash
az containerapp show --name gateway-service --resource-group rg-microservices-prod \
  --query properties.configuration.ingress.fqdn -o tsv

./scripts/smoke-test.sh https://<GATEWAY_FQDN>
~~~

In Azure only the gateway has external ingress, so the three direct-port checks
show [SKIP]; the 13 functional checks through the gateway still pass.

**Free-tier honesty:** the managed Eureka component is always-on. Container Apps
has a monthly free grant, but keeping four apps at min-replicas 0 plus the Eureka
component may still consume part of it. The PostgreSQL B1MS is free for 12
months, not forever. Delete the resource group when you finish:

~~~bash
az group delete --name rg-microservices-prod --yes --no-wait
~~~

---

## 6. Deploy to Oracle Cloud (Always Free VM, via GitHub Actions)

> Full standalone guide with registration, Ampere VM fields, VCN + OS firewall
> rules, SSH keys, ARM64 builds, secrets and verification:
> **[docs/DEPLOY-ORACLE.md](docs/DEPLOY-ORACLE.md)**.

Workflow file: .github/workflows/deploy-oracle.yml. It runs on an Always Free
Ampere A1 (ARM64) VM and uses docker-compose.oracle.yml.

**Architecture matters:** the Ampere A1 VM is linux/arm64. The workflow therefore
builds images with `platforms: linux/arm64` (using QEMU/Buildx). Images built for
the default amd64 runner architecture would fail on the VM with
`exec format error`.

### 6.1 One-time Oracle setup

1. Create an Always Free Ampere A1 VM (Ubuntu). 4 OCPU / 24 GB (the full free
   allowance) is enough for the five JVMs plus Postgres.
2. Open ingress in the VCN security list for port 8080 (optionally 8081-8083).
3. Install Docker and the Compose plugin on the VM:

~~~bash
sudo apt-get update
sudo apt-get install -y docker.io docker-compose-plugin git
sudo systemctl enable --now docker
sudo usermod -aG docker ubuntu
~~~

4. Clone the repo and create the env file:

~~~bash
cd ~
git clone <YOUR_REPO_URL> spring-microservices-lab
cd spring-microservices-lab
cat > .env.oracle <<'EOF'
DB_USER=postgres
DB_PASSWORD=ChangeMeStrongPassword
EOF
chmod 600 .env.oracle
~~~

5. Add your SSH public key to ~/.ssh/authorized_keys if not already done.

### 6.2 Required GitHub secrets

| Type | Name | Value |
|------|------|-------|
| Secret | ORACLE_VM_IP | Public IP of the VM |
| Secret | ORACLE_SSH_KEY | Private SSH key matching the VM |

### 6.3 Deploy

Push to main or run the workflow. It builds and pushes images to GHCR, then SSHs
into the VM and runs:

~~~bash
cd ~/spring-microservices-lab
git fetch origin main
git reset --hard origin/main
test -f .env.oracle
export GHCR_IMAGE_PREFIX=<owner>/<repo>     # lowercase github.repository
echo "$GITHUB_TOKEN" | docker login ghcr.io -u "$GITHUB_ACTOR" --password-stdin
docker compose --env-file .env.oracle -f docker-compose.oracle.yml pull
docker compose --env-file .env.oracle -f docker-compose.oracle.yml up -d --remove-orphans
docker image prune -f
~~~

Why `GHCR_IMAGE_PREFIX` is needed: docker-compose.oracle.yml now has both
`build:` (for local use) and `image: ghcr.io/${GHCR_IMAGE_PREFIX}/...:latest`.
Without the image names, `docker compose pull` tried to pull nonexistent
`microservices-oracle-*` images and the deploy failed.

The deploy job has `permissions: packages: read` so its GITHUB_TOKEN can log in
to GHCR and pull the private packages.

### 6.4 Verify

~~~bash
ssh ubuntu@<ORACLE_VM_IP> \
  "cd ~/spring-microservices-lab && docker compose --env-file .env.oracle -f docker-compose.oracle.yml ps"
./scripts/smoke-test.sh http://<ORACLE_VM_IP>:8080
~~~

---

## 7. CI/CD overview

| Workflow | Trigger | What it does |
|----------|---------|--------------|
| .github/workflows/ci.yml | push/PR to main or develop | Sets up JDK 21, runs ./mvnw -B clean verify (all 33 tests), uploads surefire reports, then builds a Docker image for each of the five services |
| .github/workflows/deploy-aws.yml | push to main | Runs tests, assumes AWS role via OIDC, runs an SSM command that builds the jars on EC2 and runs docker compose with `--env-file .env.aws`; waits for success or fails |
| .github/workflows/deploy-azure.yml | push to main | Runs tests, builds/pushes four images to GHCR, then `az containerapp update --image` (keeps infra config) |
| .github/workflows/deploy-oracle.yml | push to main | Runs tests, builds/pushes linux/arm64 images to GHCR, SSHs into the Oracle VM and pulls/runs compose with `--env-file .env.oracle` |

Every deploy workflow has a test job, and the deploy job declares needs: test, so
broken code is never deployed. All workflows pin java-version 21 because the build
requires it.

---

## 8. What is Splunk and why use it?

Splunk is a platform for collecting, indexing, searching, and visualising machine
data such as logs, metrics, and events in one place. Instead of opening five
terminals and grepping each container, you ship all logs to Splunk and query them
from a single search bar.

Why it matters for this lab:

- Centralised logs: gateway, user, order, batch, and Postgres logs all land in one
  searchable index. Correlating a failed order across gateway, order-service, and
  user-service becomes one search instead of five.
- Distributed tracing: the code propagates the X-Correlation-ID header through
  FeignConfig. Splunk can search that ID and show the full request path across
  services.
- Alerting: for example, alert when FATAL: database appears, when FeignException
  spikes, or when a batch job exits with a non-zero code.
- Dashboards: error rate per service, request latency, batch job success/failure.
- Audit and troubleshooting: post-incident investigation using indexed history.

How you would wire it up for this lab:

1. Run a Splunk instance (Splunk Free allows limited daily ingest, single user).
2. Enable the HTTP Event Collector (HEC) in Splunk settings and copy the token.
3. Add a logging driver or a forwarder (Fluent Bit / Splunk Connect for Docker) to
   each container so stdout is shipped to Splunk.
4. Search in Splunk with queries such as:

~~~
index=main sourcetype=docker "FATAL: database"
index=main "X-Correlation-ID" "FeignException"
index=main "Starting stale order cleanup"
~~~

Free / low-cost alternatives students can use instead of Splunk: Splunk Free,
Splunk Observability free trial, open-source ELK or OpenSearch (Elasticsearch plus
Logstash or Fluent Bit plus Kibana), Grafana Loki with Grafana, or Graylog.

In short: Splunk turns scattered container logs into searchable, alertable
operational intelligence, which is exactly what you need once five services run in
production and a single request spans several of them.

---

## 9. Secrets

`.env.aws` and `.env.oracle` are **no longer tracked** (they were removed with
`git rm --cached` and added to .gitignore). Keep them only on the machine that
runs the deployment, with permissions `600`.

If either file ever contained a real password before it was untracked, rotate
that password now: it remains in the git history. This repository only ever
contained the literal placeholder `<strong-password>`, but check your fork.

Supply real values through:
- AWS: the `/opt/spring-microservices-lab/.env.aws` file read with `--env-file`.
- Azure: GitHub secrets for OIDC + the DB password is stored as a Container App
  secret (`secretref:db-password`).
- Oracle: `~/spring-microservices-lab/.env.oracle` read with `--env-file`.

The AWS and Oracle deploy jobs fail fast if the env file is missing rather than
starting Postgres with an empty password.

---

## 10. Troubleshooting

| Symptom | Cause | Fix |
|---------|-------|-----|
| Build fails with TypeTag UNKNOWN | Using JDK 24 or 25 | Install and select JDK 21; set JAVA_HOME to the 21 path |
| Services crash with database userdb does not exist | Postgres init script did not run because Alpine has no bash | Fixed in repo: init scripts use #!/bin/sh and are idempotent |
| kind pods stuck in ImagePullBackOff | Wrong kubectl context, or images not loaded into the node | Run kubectl config use-context kind-microservices; then kind load docker-image for each service |
| Smoke test hangs at 8081 in kind | Direct service ports are ClusterIP-only in kind | Fixed: smoke test SKIPs unreachable direct ports; only gateway is required |
| Azure Container Apps fail health probes | Internal services were forced to target-port 8080 | Fixed: ports are 8081, 8082, 8083 and 8080 for the gateway |
| AWS deploy cannot assume role | Hardcoded placeholder ARN | Create repository variable AWS_DEPLOY_ROLE_ARN |
| Batch import returns 202 but staging stays empty | CSV file missing at CSV_PATH | Compose mounts batch-service/data; kind uses the batch-csv ConfigMap; the Docker image now also bakes the CSV into /app/data for Azure |
| docker build produces wrong tag like serviceatest | Unquoted $s:latest in zsh | Quote the tag: docker build -t "microservices/${s}:latest" ./$s |
| Compose exits with "DB_PASSWORD is required" | Compose does not auto-load .env.aws | Add `--env-file .env.aws` (AWS) or `--env-file .env.oracle` (Oracle) |
| AWS deploy fails with "no source files were specified" | target/ is gitignored, so a fresh EC2 clone has no jars | The workflow now runs `./mvnw clean package -DskipTests` on the instance before `docker compose --build` |
| Oracle containers exit with "exec format error" | amd64 images on the ARM Ampere VM | Workflow now builds `platforms: linux/arm64` |
| Oracle `docker compose pull` says pull access denied | Compose had only `build:`, so it tried to pull project-prefixed names | Compose now has `image:` tags and the workflow exports GHCR_IMAGE_PREFIX |
| Azure workflow fails with "unrecognized arguments: --scale-rule-http-concurrency" | `az containerapp up` does not accept scaling/CPU flags | Workflow uses `az containerapp update --image`; ports come from deploy-azure.sh |
| Smoke test shows a burst of HTTP 500 right after startup | Eureka has not propagated routes yet | The smoke test now polls a routed endpoint until HTTP 200 before asserting |
| Batch job runs every minute | The cron was `0 * * * * ?` | Fixed to `0 0 3 * * ?` (daily 03:00) |

---

## 11. Final verification status

Verified locally on 2026-12-01 with JDK 21.0.13 and Docker 28.3.3:

| Check | Result |
|-------|--------|
| ./mvnw -B clean verify (JDK 21) | BUILD SUCCESS, **33 tests**, 0 failures |
| docker compose --env-file .env.aws up -d --build | all 6 containers Running, Postgres healthy |
| ./scripts/smoke-test.sh on compose | PASSED: 17 FAILED: 0 |
| ./scripts/deploy-kind.sh (kind) | all 6 pods Running (init-containers remove the old restart loop) |
| ./scripts/smoke-test.sh on kind | PASSED: 14 FAILED: 0 (3 direct-port checks SKIP) |
| Batch job in compose and kind | 7 staging rows, executions COMPLETED |
| Workflow YAML | all 4 pass actionlint |
| Shell scripts | pass shellcheck |
| Docker Compose config | both files valid with --env-file |

Cloud deployments (AWS, Azure, Oracle) were **not executed here** because that
requires your accounts, credentials, and paid/free-tier resources. Their
workflows were validated statically (actionlint) and against the Azure CLI's
actual accepted flags. The fixes above address the concrete failures that were
present. Use the standalone guides in section 12 to verify them against your own
accounts.

---

## 12. Detailed, standalone deployment guides

The long end-to-end runbooks now live in separate files. Each file is
self-contained: registration, credentials, every command, every value to replace,
where to find each value, image build, secrets, deploy, verification, and cleanup.
No file depends on another.

| Guide | What it covers |
|-------|----------------|
| [docs/DEPLOY-LOCAL.md](docs/DEPLOY-LOCAL.md) | Docker Compose and kind, all manual steps, image build, 17/17 and 14/14 expected results |
| [docs/DEPLOY-AWS.md](docs/DEPLOY-AWS.md) | AWS signup, IAM admin, OIDC provider/role, EC2 console fields + CLI, SSM, image build on the instance, GitHub variable, verification |
| [docs/DEPLOY-AZURE.md](docs/DEPLOY-AZURE.md) | Azure signup, service principal + federated credential, GHCR token, image build/push, `azure/deploy-azure.sh`, full portal field list, GitHub secrets, verification |
| [docs/DEPLOY-ORACLE.md](docs/DEPLOY-ORACLE.md) | Oracle signup, Always Free Ampere VM, VCN + OS firewall rules, SSH keys, ARM64 image build, GitHub secrets, verification |
| [docs/RUN-CI-WITH-ACT.md](docs/RUN-CI-WITH-ACT.md) | Running GitHub Actions locally with Docker + `act`: exact commands, what works, what cannot work, the verified failure on this machine, and the reliable alternative |

Quick decision guide:

- No cloud account, want everything running now: `docs/DEPLOY-LOCAL.md`.
- Want the only genuinely free full-stack cloud: `docs/DEPLOY-ORACLE.md`.
- Want serverless containers on Azure: `docs/DEPLOY-AZURE.md`.
- Want a single VM on AWS: `docs/DEPLOY-AWS.md`.
- Want to know whether GitHub Actions can run on your laptop: `docs/RUN-CI-WITH-ACT.md`.

### 12.1 Honest free-tier summary

| Target | Can it run this full stack for free indefinitely? | Why |
|--------|--------------------------------------------------|-----|
| Local Compose / kind | Yes | Your own machine |
| Oracle Always Free | Yes | 4 OCPU / 24 GB Ampere A1 allowance |
| AWS free tier | No | t2/t3.micro has 1 GB RAM; the stack needs ~3-4 GB |
| Azure free account | No | 12-month PostgreSQL offer, monthly Container Apps grant, always-on Eureka |

### 12.2 Secrets locations (one-line index; details in each guide)

| Target | Where secrets live |
|--------|--------------------|
| AWS | `/opt/spring-microservices-lab/.env.aws` on EC2; GitHub **variable** `AWS_DEPLOY_ROLE_ARN` (no AWS secret key in GitHub) |
| Azure | GitHub secrets `AZURE_CLIENT_ID`, `AZURE_TENANT_ID`, `AZURE_SUBSCRIPTION_ID`; DB password stored by `azure/deploy-azure.sh` as the Container App secret `db-password` |
| Oracle | `~/spring-microservices-lab/.env.oracle` on the VM; GitHub secrets `ORACLE_VM_IP`, `ORACLE_SSH_KEY` |
| Local | `.env.aws` (Compose only); `k8s/00-namespace.yaml` Secret for kind |

