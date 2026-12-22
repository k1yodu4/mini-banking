#!/usr/bin/env bash
# =============================================================================
# Build, Tag & Push to Private Harbor Registry (Run on Server Admin)
# Pattern:
#   docker tag SOURCE_IMAGE[:TAG] harbor.lab.local/mini-bank/REPOSITORY[:TAG]
#   docker push harbor.lab.local/mini-bank/REPOSITORY[:TAG]
#
# Usage:
#   chmod +x infra/scripts/harbor-build-push.sh
#   ./infra/scripts/harbor-build-push.sh 1.0.0
# =============================================================================
set -euo pipefail

TAG="${1:-1.0.0}"
HARBOR_REGISTRY="${HARBOR_REGISTRY:-harbor.lab.local}"
HARBOR_PROJECT="${HARBOR_PROJECT:-mini-bank}"
API_GATEWAY_INTERNAL_URL="http://api-gateway.mini-bank.svc.cluster.local:8080"

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ROOT_DIR="$(cd "${SCRIPT_DIR}/../.." && pwd)"
cd "${ROOT_DIR}"

SPRING_SERVICES=(
  "api-gateway"
  "auth-service"
  "customer-service"
  "core-ledger-service"
  "saving-service"
  "audit-service"
)

echo "=================================================================="
echo " [1/3] Building 8 Local Docker Images (TAG=${TAG})"
echo "=================================================================="

for SVC in "${SPRING_SERVICES[@]}"; do
  echo ">>> Building Spring Boot service: ${SVC}:${TAG}"
  docker build \
    -f infra/docker/Dockerfile.spring \
    --build-arg SERVICE_NAME="${SVC}" \
    -t "${SVC}:${TAG}" \
    .
done

echo ">>> Building Python OCR service: ocr-service:${TAG}"
docker build \
  -f services/ocr-service/Dockerfile \
  -t "ocr-service:${TAG}" \
  services/ocr-service

echo ">>> Building Next.js Frontend: frontend:${TAG}"
docker build \
  -f frontend/Dockerfile \
  --build-arg API_GATEWAY_URL="${API_GATEWAY_INTERNAL_URL}" \
  -t "frontend:${TAG}" \
  frontend

echo ""
echo "=================================================================="
echo " [2/3] Tagging & Pushing Images to ${HARBOR_REGISTRY}/${HARBOR_PROJECT}"
echo "=================================================================="

ALL_REPOS=(
  "api-gateway"
  "auth-service"
  "customer-service"
  "core-ledger-service"
  "saving-service"
  "audit-service"
  "ocr-service"
  "frontend"
)

for REPO in "${ALL_REPOS[@]}"; do
  TARGET_IMAGE="${HARBOR_REGISTRY}/${HARBOR_PROJECT}/${REPO}:${TAG}"
  echo ">>> Tagging: docker tag ${REPO}:${TAG} ${TARGET_IMAGE}"
  docker tag "${REPO}:${TAG}" "${TARGET_IMAGE}"

  echo ">>> Pushing: docker push ${TARGET_IMAGE}"
  docker push "${TARGET_IMAGE}"
done

echo ""
echo "=================================================================="
echo " [3/3] Completed! All 8 images pushed to ${HARBOR_REGISTRY}/${HARBOR_PROJECT}:*:${TAG}"
echo "=================================================================="
