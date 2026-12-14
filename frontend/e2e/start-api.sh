#!/usr/bin/env bash
# Started by playwright.config.ts: recreates the smartstay_e2e database, then runs the API on :8089 with the dev
# demo data (profiles dev,e2e). Needs `docker compose up -d` (Postgres on 5442).
set -euo pipefail
cd "$(dirname "$0")/../../backend"
docker exec smartstay-postgres-1 dropdb -U smartstay --if-exists --force smartstay_e2e
docker exec smartstay-postgres-1 createdb -U smartstay smartstay_e2e
rm -rf ../frontend/e2e/.backups && mkdir -p ../frontend/e2e/.backups
exec ./mvnw -q spring-boot:run -Dspring-boot.run.profiles=dev,e2e
