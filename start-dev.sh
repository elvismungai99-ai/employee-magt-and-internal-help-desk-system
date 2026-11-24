#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
BACKEND_ENV="$ROOT_DIR/backend/.env"

# Load backend/.env if present (without overriding already-exported shell vars)
if [[ -f "$BACKEND_ENV" ]]; then
  while IFS='=' read -r key value; do
    [[ -z "$key" || "$key" =~ ^[[:space:]]*# ]] && continue
    key="$(echo "$key" | xargs)"
    if [[ -z "${!key:-}" ]]; then
      export "$key=$value"
    fi
  done < "$BACKEND_ENV"
fi

PORT="${PORT:-8080}"
DB_USERNAME="${DB_USERNAME:-postgres}"
DB_NAME="${PGDATABASE:-leave_mgt_db}"

echo "==> [1/4] Checking PostgreSQL service..."
if ! pg_isready -h localhost -p 5432 >/dev/null 2>&1; then
  echo "ERROR: PostgreSQL is not accepting connections on localhost:5432."
  echo "Start it with: sudo service postgresql start"
  exit 1
fi

echo "==> [2/4] Verifying PostgreSQL authentication for user '$DB_USERNAME'..."
if ! PGPASSWORD="${DB_PASSWORD:-}" psql -w -h localhost -U "$DB_USERNAME" -d "$DB_NAME" -c "SELECT 1;" >/dev/null 2>&1; then
  echo "ERROR: Could not authenticate to PostgreSQL database '$DB_NAME' as '$DB_USERNAME'."
  echo "Set DB_PASSWORD in $BACKEND_ENV (git-ignored) or export DB_PASSWORD before running this script."
  exit 1
fi

echo "==> [3/4] Ensuring Spring Boot backend is running on port $PORT..."
BACKEND_PID=""
cleanup() {
  if [[ -n "$BACKEND_PID" ]] && kill -0 "$BACKEND_PID" 2>/dev/null; then
    echo "Stopping Spring Boot backend process group (PGID $BACKEND_PID)..."
    kill -TERM -- "-$BACKEND_PID" 2>/dev/null || kill -TERM "$BACKEND_PID" 2>/dev/null || true
  fi
}
trap cleanup EXIT INT TERM

if curl -fsS "http://127.0.0.1:${PORT}/api/auth/ping" >/dev/null 2>&1; then
  echo "Backend is already running and healthy on http://localhost:${PORT}."
else
  setsid bash -c 'cd "$1" && exec ./mvnw spring-boot:run' _ "$ROOT_DIR/backend" &
  BACKEND_PID=$!

  echo -n "Waiting for backend on http://localhost:${PORT}/api/auth/ping"
  READY=0
  for _ in $(seq 1 90); do
    if curl -fsS "http://127.0.0.1:${PORT}/api/auth/ping" >/dev/null 2>&1; then
      READY=1
      break
    fi
    if ! kill -0 "$BACKEND_PID" 2>/dev/null; then
      echo ""
      echo "ERROR: Spring Boot backend exited unexpectedly. Review the logs above."
      exit 1
    fi
    echo -n "."
    sleep 1
  done
  echo ""

  if [[ "$READY" -ne 1 ]]; then
    echo "ERROR: Backend did not become ready within 90 seconds."
    exit 1
  fi
  echo "Backend is UP on http://localhost:${PORT}."
fi

echo "==> [4/4] Starting Vite frontend..."
FRONTEND_PORT="${VITE_PORT:-5173}"
if command -v fuser >/dev/null 2>&1 && fuser "${FRONTEND_PORT}/tcp" >/dev/null 2>&1; then
  echo "Stopping previous dev server on port ${FRONTEND_PORT}..."
  fuser -k "${FRONTEND_PORT}/tcp" >/dev/null 2>&1 || true
  sleep 1
fi
cd "$ROOT_DIR/frontend"
unset PORT
npm run dev
