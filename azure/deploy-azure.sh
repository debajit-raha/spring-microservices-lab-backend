#!/usr/bin/env bash
set -euo pipefail

# ── Configuration ──────────────────────────────────────
RESOURCE_GROUP="rg-microservices-prod"
LOCATION="eastus"
ENVIRONMENT="aca-env-microservices"
LOG_WORKSPACE="log-microservices"
ACR_NAME="acrmicroservices$RANDOM"          # must be globally unique
DB_ADMIN="pgadmin"
DB_PASSWORD="${DB_PASSWORD:?Set DB_PASSWORD env var}"
EUREKA_COMPONENT="eureka-component"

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
az containerapp env java-component eureka-server-for-spring create \
  --environment "$ENVIRONMENT" \
  --resource-group "$RESOURCE_GROUP" \
  --name "$EUREKA_COMPONENT" \
  --min-replicas 1 \
  --max-replicas 1
# Note: min/max replicas are fixed at 1. Managed Eureka cannot scale.[reference:11]

echo ">>> Creating PostgreSQL Flexible Server (12-month free B1MS)..."
az postgres flexible-server create \
  --resource-group "$RESOURCE_GROUP" \
  --name "psql-microservices-$RANDOM" \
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
  --name "psql-microservices-$(az postgres flexible-server list \
      --resource-group "$RESOURCE_GROUP" \
      --query '[0].name' -o tsv | sed 's/psql-microservices-//')" \
  --query fullyQualifiedDomainName -o tsv 2>/dev/null || true)

echo ">>> Creating PostgreSQL databases..."
for DB in userdb orderdb batchdb; do
  az postgres flexible-server db create \
    --resource-group "$RESOURCE_GROUP" \
    --server-name "$(az postgres flexible-server list \
        --resource-group "$RESOURCE_GROUP" --query '[0].name' -o tsv)" \
    --database-name "$DB"
done

echo ">>> Logging in to GHCR (images are built by GitHub Actions)..."
# Images will be pushed to ghcr.io/<owner>/<repo>/<service>:latest
# Replace with your actual GitHub org/repo
GITHUB_REPO="${GITHUB_REPO:?Set GITHUB_REPO=owner/repo}"
echo "$GITHUB_TOKEN" | docker login ghcr.io -u "$GITHUB_ACTOR" --password-stdin

echo ">>> Deploying services to Container Apps..."
# Gateway (external ingress)
az containerapp create \
  --name gateway-service \
  --resource-group "$RESOURCE_GROUP" \
  --environment "$ENVIRONMENT" \
  --image "ghcr.io/$GITHUB_REPO/gateway-service:latest" \
  --target-port 8080 \
  --ingress external \
  --min-replicas 0 --max-replicas 3 \
  --env-vars \
      EUREKA_CLIENT_SERVICEURL_DEFAULTZONE="http://$EUREKA_COMPONENT:8761/eureka/" \
  --registry-server ghcr.io \
  --registry-username "$GITHUB_ACTOR" \
  --registry-password "$GITHUB_TOKEN"

# User Service (internal)
az containerapp create \
  --name user-service \
  --resource-group "$RESOURCE_GROUP" \
  --environment "$ENVIRONMENT" \
  --image "ghcr.io/$GITHUB_REPO/user-service:latest" \
  --target-port 8081 \
  --ingress internal \
  --min-replicas 0 --max-replicas 3 \
  --env-vars \
      SPRING_DATASOURCE_URL="jdbc:postgresql://$PG_HOST:5432/userdb?sslmode=require" \
      SPRING_DATASOURCE_USERNAME="$DB_ADMIN" \
      SPRING_DATASOURCE_PASSWORD="$DB_PASSWORD" \
      EUREKA_CLIENT_SERVICEURL_DEFAULTZONE="http://$EUREKA_COMPONENT:8761/eureka/" \
  --registry-server ghcr.io \
  --registry-username "$GITHUB_ACTOR" \
  --registry-password "$GITHUB_TOKEN"

# Order Service (internal)
az containerapp create \
  --name order-service \
  --resource-group "$RESOURCE_GROUP" \
  --environment "$ENVIRONMENT" \
  --image "ghcr.io/$GITHUB_REPO/order-service:latest" \
  --target-port 8082 \
  --ingress internal \
  --min-replicas 0 --max-replicas 3 \
  --env-vars \
      SPRING_DATASOURCE_URL="jdbc:postgresql://$PG_HOST:5432/orderdb?sslmode=require" \
      SPRING_DATASOURCE_USERNAME="$DB_ADMIN" \
      SPRING_DATASOURCE_PASSWORD="$DB_PASSWORD" \
      EUREKA_CLIENT_SERVICEURL_DEFAULTZONE="http://$EUREKA_COMPONENT:8761/eureka/" \
  --registry-server ghcr.io \
  --registry-username "$GITHUB_ACTOR" \
  --registry-password "$GITHUB_TOKEN"

# Batch Service (internal)
az containerapp create \
  --name batch-service \
  --resource-group "$RESOURCE_GROUP" \
  --environment "$ENVIRONMENT" \
  --image "ghcr.io/$GITHUB_REPO/batch-service:latest" \
  --target-port 8083 \
  --ingress internal \
  --min-replicas 0 --max-replicas 2 \
  --env-vars \
      SPRING_DATASOURCE_URL="jdbc:postgresql://$PG_HOST:5432/batchdb?sslmode=require" \
      SPRING_DATASOURCE_USERNAME="$DB_ADMIN" \
      SPRING_DATASOURCE_PASSWORD="$DB_PASSWORD" \
      EUREKA_CLIENT_SERVICEURL_DEFAULTZONE="http://$EUREKA_COMPONENT:8761/eureka/" \
      CSV_PATH="/app/data/imports/customers.csv" \
  --registry-server ghcr.io \
  --registry-username "$GITHUB_ACTOR" \
  --registry-password "$GITHUB_TOKEN"

echo ">>> Done. Gateway URL:"
az containerapp show \
  --name gateway-service \
  --resource-group "$RESOURCE_GROUP" \
  --query properties.configuration.ingress.fqdn -o tsv