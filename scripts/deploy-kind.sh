#!/usr/bin/env bash
# One-command local Kubernetes (kind) deployment for the Spring Microservices Lab.
#
# Steps:
#   1. Build all service jars (JDK 21 required)
#   2. Create a kind cluster with the gateway exposed on host port 8080
#   3. Build a Docker image per service and load it into the kind node
#   4. Apply all Kubernetes manifests
#   5. Wait for pods to be ready
#
# Usage: ./scripts/deploy-kind.sh [CLUSTER_NAME]   (default: microservices)
set -euo pipefail

# Always operate from the repository root, even if invoked from another directory.
cd "$(dirname "$0")/.."

# Fail fast with a clear message instead of a cryptic Lombok TypeTag error.
if ! java -version 2>&1 | grep -q 'version "21'; then
  echo "ERROR: JDK 21 is required (found: $(java -version 2>&1 | head -1))."
  echo "Setting JAVA_HOME to a JDK 21 install and retry."
  export JAVA_HOME=$(/usr/libexec/java_home -v 21)   # macOS
  export PATH="$JAVA_HOME/bin:$PATH"
#  exit 1
fi

CLUSTER_NAME="${1:-microservices}"
SERVICES=(discovery-service gateway-service user-service order-service batch-service)

# 1. Build jars. JDK 21 is REQUIRED (Lombok fails on JDK 24+).
echo ">>> Building all service jars (JDK 21)..."
./mvnw -B clean package -DskipTests

# 2. Recreate the kind cluster (idempotent).
echo ">>> Recreating kind cluster '${CLUSTER_NAME}'..."
kind delete cluster --name "$CLUSTER_NAME" >/dev/null 2>&1 || true
# The config file has name: microservices; substitute if a custom name is used.
KIND_CONFIG=$(mktemp)
sed "s/^name: .*/name: ${CLUSTER_NAME}/" k8s/kind-config.yaml > "$KIND_CONFIG"
kind create cluster --config "$KIND_CONFIG"
rm -f "$KIND_CONFIG"

# Point kubectl at the right cluster. This is critical: an unset/stale context
# makes 'kubectl apply' target the wrong cluster.
kubectl config use-context "kind-${CLUSTER_NAME}"

# 3. Build and load images. NOTE: quote the tag explicitly. In zsh, an unquoted
# "$s:latest" is parsed as a modifier and silently produces wrong tag names.
for s in "${SERVICES[@]}"; do
  echo ">>> Building image microservices/${s}:latest"
  docker build -t "microservices/${s}:latest" "./${s}"
done
for s in "${SERVICES[@]}"; do
  echo ">>> Loading microservices/${s}:latest into kind"
  kind load docker-image "microservices/${s}:latest" --name "$CLUSTER_NAME"
done

# 4. Apply manifests.
echo ">>> Applying Kubernetes manifests..."
kubectl apply -f k8s/00-namespace.yaml \
              -f k8s/01-postgres.yaml \
              -f k8s/02-discovery.yaml \
              -f k8s/03-gateway.yaml \
              -f k8s/04-user.yaml \
              -f k8s/05-order.yaml \
              -f k8s/06-batch.yaml

# 5. Wait for readiness.
echo ">>> Waiting for pods to become ready..."
kubectl wait --for=condition=ready pod -l app=postgres -n microservices --timeout=180s
kubectl wait --for=condition=ready pod -l app=discovery-service -n microservices --timeout=180s
kubectl wait --for=condition=ready pod -l app=gateway-service -n microservices --timeout=180s
kubectl wait --for=condition=ready pod -l app=user-service -n microservices --timeout=240s
kubectl wait --for=condition=ready pod -l app=order-service -n microservices --timeout=240s
kubectl wait --for=condition=ready pod -l app=batch-service -n microservices --timeout=240s

echo ""
echo "===================================================="
echo " Deployment complete."
echo " Gateway: http://localhost:8080"
echo " Users  : http://localhost:8080/api/v1/users"
echo " Run smoke test: ./scripts/smoke-test.sh http://localhost:8080"
echo " Pods:  kubectl get pods -n microservices"
echo "===================================================="
