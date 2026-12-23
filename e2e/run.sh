#!/usr/bin/env bash
# Stipend end-to-end tests: attendance -> Kafka -> stipend, with and without groups.
#   ATTENDANCE_IMAGE=... STIPEND_IMAGE=... e2e/run.sh
# Starts a throwaway stack, runs stipend_e2e.py and always removes the stack.
set -euo pipefail
cd "$(dirname "$0")"
export ATTENDANCE_IMAGE="${ATTENDANCE_IMAGE:-shecancode-attendance:latest}"
export STIPEND_IMAGE="${STIPEND_IMAGE:-shecancode-stipend:latest}"
for image in "$ATTENDANCE_IMAGE" "$STIPEND_IMAGE"; do
  docker image inspect "$image" > /dev/null 2>&1 || {
    echo "Image $image not found. Build it first (in Jenkins: run that service's job)."; exit 1; }
done

dc() { docker compose -f docker-compose.yml "$@"; }
finish() {
  code=$?
  dc logs --no-color > e2e.log 2>&1 || true
  dc down -v --remove-orphans > /dev/null 2>&1 || true
  exit "$code"
}
trap finish EXIT
dc down -v --remove-orphans > /dev/null 2>&1 || true
dc up -d --quiet-pull

ATTENDANCE_URL="http://$(dc port attendance 8081)" STIPEND_URL="http://$(dc port stipend 8080)" \
  python3 stipend_e2e.py
