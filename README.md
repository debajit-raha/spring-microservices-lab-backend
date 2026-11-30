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
- kind and kubectl (only for the Kubernetes section).

Verify your tools:

~~~bash
java -version
./mvnw -version
docker version
docker compose version
kind version
kubectl version --client
~~~

If you have several JDKs, point JAVA_HOME at 21 (macOS Homebrew example):

~~~bash
export JAVA_HOME=/opt/homebrew/Cellar/openjdk@21/21.0.8/libexec/openjdk.jdk/Contents/Home
export PATH=$JAVA_HOME/bin:$PATH
~~~

---

## 1. Run locally with Docker Compose (fastest full stack)

~~~bash
export DB_PASSWORD=smoketest123
export DB_USER=postgres
docker compose -f docker-compose.aws.yml up -d --build
docker compose -f docker-compose.aws.yml ps
~~~

Wait until postgres shows healthy and all five services are Up. Then run the
end-to-end smoke test (creates a user, an order, calls the Feign endpoint, and
triggers the batch job):

~~~bash
./scripts/smoke-test.sh http://localhost:8080
~~~

Expected result:

~~~
PASSED: 16   FAILED: 0
~~~

Manual checks (payload files live in examples/):

~~~bash
curl -s http://localhost:8080/actuator/health
curl -s -X POST http://localhost:8080/api/v1/users -H "Content-Type: application/json" -d @examples/create-user.json
curl -s http://localhost:8080/api/v1/users
~~~

Stop and remove everything, including the database volume:

~~~bash
docker compose -f docker-compose.aws.yml down -v
~~~

Note: the Postgres init scripts create userdb, orderdb and batchdb. Always set
DB_PASSWORD to a non-empty value; an empty password is rejected by the services.

---

## 2. Build and run the automated tests

Unit + integration tests run the same way in CI and locally.

~~~bash
./mvnw -B clean verify
~~~

Expected: 31 tests, 0 failures, BUILD SUCCESS
(Discovery 1, Gateway 1, User 12, Order 13, Batch 4).

Run a single module:

~~~bash
./mvnw -B -pl user-service test
~~~

---

## 3. Deploy to local Kubernetes (kind)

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

All pods should be Running 1/1. batch/order/user may show 1-2 RESTARTS while
Postgres warms up; they recover automatically.

Run the smoke test through the gateway:

~~~bash
./scripts/smoke-test.sh http://localhost:8080
~~~

Expected: PASSED: 13 FAILED: 0. The three direct-port checks for user (8081),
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

Workflow file: .github/workflows/deploy-aws.yml. It runs the tests, then deploys
over AWS Systems Manager (SSM) to an EC2 instance tagged Role=microservices-backend.

### 4.1 One-time AWS setup

1. Launch an EC2 instance (Amazon Linux 2023, t3.small or larger).
2. Tag it: key Role, value microservices-backend.
3. Attach an IAM instance profile with the AmazonSSMManagedInstanceCore policy.
4. Install Docker and the Compose plugin on the instance:

~~~bash
sudo dnf install -y docker git
sudo systemctl enable --now docker
sudo usermod -aG docker ec2-user
sudo mkdir -p /usr/libexec/docker/cli-plugins
sudo curl -SL https://github.com/docker/compose/releases/latest/download/docker-compose-linux-x86_64 -o /usr/libexec/docker/cli-plugins/docker-compose
sudo chmod +x /usr/libexec/docker/cli-plugins/docker-compose
~~~

5. Clone the repo on the instance:

~~~bash
sudo mkdir -p /opt/spring-microservices-lab
sudo chown ec2-user:ec2-user /opt/spring-microservices-lab
git clone <YOUR_REPO_URL> /opt/spring-microservices-lab
~~~

6. Create the environment file with real values:

~~~bash
cat > /opt/spring-microservices-lab/.env.aws <<'EOF'
DB_USER=postgres
DB_PASSWORD=ChangeMeStrongPassword
EOF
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
git pull origin main
docker compose -f docker-compose.aws.yml up -d --build
docker image prune -f
~~~

### 4.4 Verify on the instance

~~~bash
docker compose -f docker-compose.aws.yml ps
curl -s http://localhost:8080/actuator/health
~~~

Open port 8080 in the instance security group if you want external access.

---

## 5. Deploy to Azure (Container Apps, via GitHub Actions)

Workflow file: .github/workflows/deploy-azure.yml. It builds images, pushes them
to GHCR, and deploys five Container Apps plus a managed Eureka component and an
Azure PostgreSQL Flexible Server. The infra helper is azure/deploy-azure.sh.

### 5.1 One-time Azure setup

1. Install the Azure CLI and log in:

~~~bash
az login
az account set --subscription <YOUR_SUBSCRIPTION_ID>
~~~

2. Create a service principal for GitHub OIDC and grant it Contributor on the
   resource group:

~~~bash
az ad sp create-for-rbac --name github-actions-aca --role Contributor --scopes /subscriptions/<YOUR_SUBSCRIPTION_ID> --sdk-auth
~~~

Store the returned clientId, tenantId and subscriptionId as GitHub secrets.

3. Create the infrastructure (resource group, Container Apps environment, managed
   Eureka, PostgreSQL Flexible Server, databases):

~~~bash
export DB_PASSWORD='<strong-password>'
export GITHUB_REPO='owner/repo'
export GITHUB_TOKEN='<ghcr-token>'
export GITHUB_ACTOR='<github-username>'
./azure/deploy-azure.sh
~~~

### 5.2 Required GitHub secrets

| Type | Name |
|------|------|
| Secret | AZURE_CLIENT_ID |
| Secret | AZURE_TENANT_ID |
| Secret | AZURE_SUBSCRIPTION_ID |

### 5.3 Correct ports (critical)

Each service listens on its own port. The workflow deploys with the correct
target ports:

| Service | target-port | Ingress |
|---------|-------------|---------|
| user-service | 8081 | internal |
| order-service | 8082 | internal |
| batch-service | 8083 | internal |
| discovery-service | 8761 | internal |
| gateway-service | 8080 | external |

An earlier version forced every internal service to --target-port 8080, which
broke the Container Apps health probes. This is fixed.

### 5.4 Deploy and verify

Push to main or run the workflow. Then get the public gateway URL:

~~~bash
az containerapp show --name gateway-service --resource-group rg-microservices-prod --query properties.configuration.ingress.fqdn -o tsv
~~~

Run the smoke test against that URL:

~~~bash
./scripts/smoke-test.sh https://<GATEWAY_FQDN>
~~~

Note: in Azure only the gateway has external ingress, so the three direct-port
checks will show [SKIP]; the functional checks through the gateway still pass.

---

## 6. Deploy to Oracle Cloud (Always Free VM, via GitHub Actions)

Workflow file: .github/workflows/deploy-oracle.yml. It runs on an Always Free ARM
VM and uses docker-compose.oracle.yml.

### 6.1 One-time Oracle setup

1. Create an Always Free Ampere A1 VM (Ubuntu).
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
git pull origin main
echo "$GITHUB_TOKEN" | docker login ghcr.io -u "$GITHUB_ACTOR" --password-stdin
docker compose -f docker-compose.oracle.yml pull
docker compose -f docker-compose.oracle.yml up -d --remove-orphans
docker image prune -f
~~~

### 6.4 Verify

~~~bash
ssh ubuntu@<ORACLE_VM_IP> "docker compose -f docker-compose.oracle.yml ps"
./scripts/smoke-test.sh http://<ORACLE_VM_IP>:8080
~~~

---

## 7. CI/CD overview

| Workflow | Trigger | What it does |
|----------|---------|--------------|
| .github/workflows/ci.yml | push/PR to main or develop | Sets up JDK 21, runs ./mvnw -B clean verify (all 31 tests), uploads surefire reports, then builds a Docker image for each of the five services |
| .github/workflows/deploy-aws.yml | push to main | Runs tests, assumes AWS role via OIDC, sends an SSM command to the EC2 instance to docker compose up --build |
| .github/workflows/deploy-azure.yml | push to main | Runs tests, builds and pushes images to GHCR, deploys five Container Apps with correct ports |
| .github/workflows/deploy-oracle.yml | push to main | Runs tests, builds and pushes images to GHCR, SSHs into the Oracle VM and docker compose up |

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

## 9. Security warning (please fix in your own repos)

.env.aws and .env.oracle are currently tracked in git. They hold DB_USER and
DB_PASSWORD. Real secrets must never be committed. Run these commands to untrack
them and ignore them going forward:

~~~bash
git rm --cached .env.aws .env.oracle
echo .env.aws >> .gitignore
echo .env.oracle >> .gitignore
git commit -m "stop tracking env files"
~~~

Then supply real values through GitHub Secrets, AWS SSM Parameter Store, Azure Key
Vault, or the Oracle VM environment file that is never committed.

---

## 10. Troubleshooting

| Symptom | Cause | Fix |
|---------|-------|-----|
| Build fails with TypeTag UNKNOWN | Using JDK 24 or 25 | Install and select JDK 21; set JAVA_HOME to the 21 path |
| Services crash with database userdb does not exist | Postgres init script did not run because Alpine has no bash | Fixed in repo: init scripts use #!/bin/sh and are idempotent |
| kind pods stuck in ImagePullBackOff | Wrong kubectl context, or images not loaded into the node | Run kubectl config use-context kind-microservices; then kind load docker-image for each service |
| Smoke test hangs at 8081 in kind | Direct service ports are ClusterIP-only in kind | Fixed: smoke test SKIPs unreachable direct ports; only gateway is required |
| Azure Container Apps fail health probes | Internal services were forced to target-port 8080 | Fixed: ports are 8081, 8082, 8083, 8761, and 8080 for the gateway |
| AWS deploy cannot assume role | Hardcoded placeholder ARN | Create repository variable AWS_DEPLOY_ROLE_ARN |
| Batch import returns 202 but staging stays empty | CSV file missing at CSV_PATH | In compose it is mounted from batch-service/data; in kind it is provided by the batch-csv ConfigMap |
| docker build produces wrong tag like serviceatest | Unquoted $s:latest in zsh | Quote the tag: docker build -t "microservices/${s}:latest" ./$s |

---

## 11. Final verification status

| Check | Result |
|-------|--------|
| ./mvnw -B clean verify (JDK 21) | BUILD SUCCESS, 31 tests, 0 failures |
| docker compose up -d --build | all 6 containers built and healthy |
| ./scripts/smoke-test.sh on compose | PASSED: 16 FAILED: 0 |
| ./scripts/deploy-kind.sh (kind) | all 6 pods Running |
| ./scripts/smoke-test.sh on kind | PASSED: 13 FAILED: 0 (3 direct-port checks SKIP) |
| Batch job in compose and kind | 7 staging rows, executions COMPLETED |
| Workflow YAML parse | all 4 valid |
| Docker Compose config | both compose files valid |

