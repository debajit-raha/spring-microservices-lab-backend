#!/usr/bin/env bash
set -euo pipefail

# ── Configuration ──────────────────────────────────────
RESOURCE_GROUP="rg-microservices-prod"
LOCATION="eastus"
ENVIRONMENT="aca-env-microservices"
LOG_WORKSPACE="log-microservices"
DB_ADMIN="pgadmin"
DB_PASSWORD="${DB_PASSWORD:?Set the DB_PASSWORD environment variable}"
EUREKA_COMPONENT="eureka-component"
PG_SERVER="psql-microservices-$RANDOM"

# Images are built and pushed to GHCR by .github/workflows/deploy-azure.yml.
# GHCR image names must be lowercase.
GITHUB_REPO="${GITHUB_REPO:?Set GITHUB_REPO=owner/repo (lowercase)}"
IMAGE_NAMESPACE=$(echo "$GITHUB_REPO" | tr '[:upper:]' '[:lower:]')
GITHUB_ACTOR="${GITHUB_ACTOR:?Set GITHUB_ACTOR=<github-username>}"
GITHUB_TOKEN="${GITHUB_TOKEN:?Set GITHUB_TOKEN=<ghcr-token with packages:read>}"

# Managed Java components (Eureka) live in the preview containerapp extension.
# Enable preview installs explicitly so this works non-interactively in CI.
az config set extension.use_dynamic_install=yes_without_prompt >/dev/null
az config set extension.dynamic_install_allow_preview=true >/dev/null
az extension add --name containerapp --upgrade --allow-preview >/dev/null

echo ">>> Creating resource group..."
az group create --name "$RESOURCE_GROUP" --location "$LOCATION"

echo ">>> Creating Log Analytics workspace..."
az monitor log-analytics workspace create \
  --resource-group "$RESOURCE_GROUP" \
  --workspace-name "$LOG_WORKSPACE"

LOG_ID=$(az monitor log-analytics workspace show \
  --resource-group "$RESOURCE_GROUP" \
  --workspace-name "$LOG_WORKSPACE" --query customerId -o tsv)
LOG_KEY=$(az monitor log-analytics workspace get-shared-keys \
  --resource-group "$RESOURCE_GROUP" \
  --workspace-name "$LOG_WORKSPACE" --query primarySharedKey -o tsv)

echo ">>> Creating Container Apps environment..."
az containerapp env create \
  --name "$ENVIRONMENT" \
  --resource-group "$RESOURCE_GROUP" \
  --location "$LOCATION" \
  --logs-workspace-id "$LOG_ID" \
  --logs-workspace-key "$LOG_KEY"

echo ">>> Creating managed Eureka Server component..."
# The managed component replaces a self-hosted discovery-service on Azure.
# Apps are connected to it with `--bind`, which injects
# eureka.client.service-url.defaultZone and related properties automatically.
az containerapp env java-component eureka-server-for-spring create \
  --environment "$ENVIRONMENT" \
  --resource-group "$RESOURCE_GROUP" \
  --name "$EUREKA_COMPONENT" \
  --min-replicas 1 \
  --max-replicas 1

echo ">>> Creating PostgreSQL Flexible Server (12-month free B1MS)..."
az postgres flexible-server create \
  --resource-group "$RESOURCE_GROUP" \
  --name "$PG_SERVER" \
  --location "$LOCATION" \
  --admin-user "$DB_ADMIN" \
  --admin-password "$DB_PASSWORD" \
  --sku-name Standard_B1ms \
  --tier Burstable \
  --storage-size 32 \
  --version 16 \
  --public-access 0.0.0.0

PG_HOST=$(az postgres flexible-server show \
  --resource-group "$RESOURCE_GROUP" \
  --name "$PG_SERVER" \
  --query fullyQualifiedDomainName -o tsv)

echo ">>> Creating PostgreSQL databases..."
for DB in userdb orderdb batchdb; do
  az postgres flexible-server db create \
    --resource-group "$RESOURCE_GROUP" \
    --server-name "$PG_SERVER" \
    --database-name "$DB"
done

echo ">>> Logging in to GHCR (images are built by GitHub Actions)..."
echo "$GITHUB_TOKEN" | docker login ghcr.io -u "$GITHUB_ACTOR" --password-stdin

echo ">>> Deploying services to Container Apps..."

# ── Gateway (external ingress) ─────────────────────────
az containerapp create \
  --name gateway-service \
  --resource-group "$RESOURCE_GROUP" \
  --environment "$ENVIRONMENT" \
  --image "ghcr.io/$IMAGE_NAMESPACE/gateway-service:latest" \
  --target-port 8080 \
  --cpu 0.5 --memory 1.0Gi \
  --ingress external \
  --min-replicas 0 --max-replicas 3 \
  --bind "$EUREKA_COMPONENT" \
  --registry-server ghcr.io \
  --registry-username "$GITHUB_ACTOR" \
  --registry-password "$GITHUB_TOKEN"

# ── User Service (internal) ────────────────────────────
az containerapp create \
  --name user-service \
  --resource-group "$RESOURCE_GROUP" \
  --environment "$ENVIRONMENT" \
  --image "ghcr.io/$IMAGE_NAMESPACE/user-service:latest" \
  --target-port 8081 \
  --cpu 0.5 --memory 1.0Gi \
  --ingress internal \
  --min-replicas 0 --max-replicas 3 \
  --bind "$EUREKA_COMPONENT" \
  --secrets db-password="$DB_PASSWORD" \
  --env-vars \
      SPRING_DATASOURCE_URL="jdbc:postgresql://$PG_HOST:5432/userdb?sslmode=require" \
      SPRING_DATASOURCE_USERNAME="$DB_ADMIN" \
      SPRING_DATASOURCE_PASSWORD=secretref:db-password \
  --registry-server ghcr.io \
  --registry-username "$GITHUB_ACTOR" \
  --registry-password "$GITHUB_TOKEN"

# ── Order Service (internal) ───────────────────────────
az containerapp create \
  --name order-service \
  --resource-group "$RESOURCE_GROUP" \
  --environment "$ENVIRONMENT" \
  --image "ghcr.io/$IMAGE_NAMESPACE/order-service:latest" \
  --target-port 8082 \
  --cpu 0.5 --memory 1.0Gi \
  --ingress internal \
  --min-replicas 0 --max-replicas 3 \
  --bind "$EUREKA_COMPONENT" \
  --secrets db-password="$DB_PASSWORD" \
  --env-vars \
      SPRING_DATASOURCE_URL="jdbc:postgresql://$PG_HOST:5432/orderdb?sslmode=require" \
      SPRING_DATASOURCE_USERNAME="$DB_ADMIN" \
      SPRING_DATASOURCE_PASSWORD=secretref:db-password \
  --registry-server ghcr.io \
  --registry-username "$GITHUB_ACTOR" \
  --registry-password "$GITHUB_TOKEN"

# ── Batch Service (internal) ───────────────────────────
# The sample CSV is baked into the image at /app/data/imports/customers.csv.
az containerapp create \
  --name batch-service \
  --resource-group "$RESOURCE_GROUP" \
  --environment "$ENVIRONMENT" \
  --image "ghcr.io/$IMAGE_NAMESPACE/batch-service:latest" \
  --target-port 8083 \
  --cpu 0.5 --memory 1.0Gi \
  --ingress internal \
  --min-replicas 0 --max-replicas 2 \
  --bind "$EUREKA_COMPONENT" \
  --secrets db-password="$DB_PASSWORD" \
  --env-vars \
      SPRING_DATASOURCE_URL="jdbc:postgresql://$PG_HOST:5432/batchdb?sslmode=require" \
      SPRING_DATASOURCE_USERNAME="$DB_ADMIN" \
      SPRING_DATASOURCE_PASSWORD=secretref:db-password \
      CSV_PATH="/app/data/imports/customers.csv" \
  --registry-server ghcr.io \
  --registry-username "$GITHUB_ACTOR" \
  --registry-password "$GITHUB_TOKEN"

echo ">>> Done. Gateway URL:"
az containerapp show \
  --name gateway-service \
  --resource-group "$RESOURCE_GROUP" \
  --query properties.configuration.ingress.fqdn -o tsv
