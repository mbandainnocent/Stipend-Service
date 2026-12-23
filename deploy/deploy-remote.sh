#!/usr/bin/env bash
# Deploys one exact commit on the server, checks its health and rolls back on failure.
# Runs ON the server; Jenkins streams it over SSH (see DEPLOYMENT.md in the attendance repository):
#   ssh ec2-user@HOST 'APP_DIR=... SERVICE=... bash -s -- <commit>' < deploy/deploy-remote.sh
#
# Exit codes:  0 deployed   2 build failed, nothing changed   3 rolled back
#              4 rollback failed too, needs a person   1 anything else, nothing changed
set -euo pipefail

# Everything is in main() so bash reads the whole script before running it. The script
# arrives on stdin, and a command that reads stdin would otherwise swallow the rest of it
# and end the deploy halfway with exit code 0.
main() {
COMMIT="${1:?usage: deploy-remote.sh <commit-sha>}"
: "${APP_DIR:?}" "${SERVICE:?}" "${DB_SERVICE:=postgres}" "${HEALTH_URL:?}"
PUBLIC_URL="${PUBLIC_URL:-}" HEALTH_TIMEOUT="${HEALTH_TIMEOUT:-180}"
BACKUP_DIR="${BACKUP_DIR:-$HOME/db-backups/$SERVICE}"
log() { printf '==> %s\n' "$*"; }
die() { log "$*"; exit 1; }

# Attendance and stipend share the server, so only one of them deploys at a time.
exec 9> /tmp/shecancode-deploy.lock
flock -w 600 9 || die "Another deploy is still running on this server."

cd "$APP_DIR"
[ -f .env ] || die "$APP_DIR/.env is missing. See DEPLOYMENT.md (attendance repository)."
git diff --quiet && git diff --cached --quiet || { git status --short; die "Tracked files were changed on the server. Refusing to overwrite them."; }
# "always" drops every table on each start; "dev" exposes the test-only stipend endpoint.
! grep -qE '^SQL_INIT_MODE=always' .env || die "SQL_INIT_MODE=always in .env would wipe the database. Set it to never."
! grep -qE '^SPRING_PROFILES_ACTIVE=dev' .env || die "SPRING_PROFILES_ACTIVE=dev in .env. Set it to prod."
grep -qE '^COMPOSE_FILE=.*deploy/docker-compose.prod.yml' .env || die "COMPOSE_FILE in .env must include deploy/docker-compose.prod.yml."

PREVIOUS="$(git rev-parse HEAD)"
git fetch --quiet origin
git cat-file -e "$COMMIT^{commit}" 2> /dev/null || die "Commit $COMMIT is not on the remote."
log "Checking out ${COMMIT:0:12} (was ${PREVIOUS:0:12})"
git checkout --quiet --detach "$COMMIT"

IMAGE="$(docker compose config --images "$SERVICE" | grep -E -- "-$SERVICE\$|/$SERVICE" | head -1)"
[ -n "$IMAGE" ] || { git checkout --quiet --detach "$PREVIOUS"; die "Could not find the image name of $SERVICE."; }
HAVE_PREVIOUS=false
if docker image inspect "$IMAGE:latest" > /dev/null 2>&1; then
  docker tag "$IMAGE:latest" "$IMAGE:previous"; HAVE_PREVIOUS=true
fi

log "Building"
docker compose build "$SERVICE" || { git checkout --quiet --detach "$PREVIOUS"; log "BUILD FAILED. The running version was not touched."; exit 2; }

log "Backing up the database"
docker compose up -d --wait "$DB_SERVICE"
db() { docker compose exec -T "$DB_SERVICE" sh -c "$1" < /dev/null; }
mkdir -p "$BACKUP_DIR"; chmod 700 "$BACKUP_DIR"
db 'pg_dump -Fc -U "$POSTGRES_USER" "$POSTGRES_DB"' > "$BACKUP_DIR/$(date -u +%Y%m%dT%H%M%SZ).dump"
ls -1t "$BACKUP_DIR"/*.dump | tail -n +8 | xargs -r rm --

healthy() {
  local end=$((SECONDS + HEALTH_TIMEOUT))
  while ((SECONDS < end)); do
    if curl -fsS --max-time 5 "$HEALTH_URL" 2> /dev/null | grep -q '"UP"' &&
      { [ -z "$PUBLIC_URL" ] || curl -fsS --max-time 10 -o /dev/null "$PUBLIC_URL"; }; then return 0; fi
    sleep 3
  done
  docker compose logs --tail 40 "$SERVICE" || true
  return 1
}

# Only a database without tables is ever seeded, and the demo logins (their password
# is public) are switched off straight away.
if [ -n "${SEED_TABLE:-}" ] && [ -z "$(db "psql -U \"\$POSTGRES_USER\" -d \"\$POSTGRES_DB\" -Atc \"select to_regclass('public.$SEED_TABLE')\"")" ]; then
  log "Empty database: creating the tables once"
  SQL_INIT_MODE=always docker compose up -d "$SERVICE"
  healthy || { docker compose stop "$SERVICE"; log "First start failed. Fix it, then deploy again."; exit 4; }
  db "psql -U \"\$POSTGRES_USER\" -d \"\$POSTGRES_DB\" -c \"update $SEED_TABLE set enabled=false\""
  log "Demo logins are disabled. Set an admin password: DEPLOYMENT.md."
fi

log "Starting the new version"
SQL_INIT_MODE=never docker compose up -d "$SERVICE" || true
if healthy; then
  docker image prune -f > /dev/null
  echo "$(date -u +%FT%TZ) $SERVICE $COMMIT" >> "$HOME/.shecancode-deploys.log"
  log "DEPLOYED ${COMMIT:0:12} and healthy."; exit 0
fi
[ "$HAVE_PREVIOUS" = true ] || { log "UNHEALTHY, and there is no previous version to go back to."; exit 4; }
log "UNHEALTHY. Rolling back."
docker tag "$IMAGE:previous" "$IMAGE:latest"
git checkout --quiet --detach "$PREVIOUS"
SQL_INIT_MODE=never docker compose up -d --force-recreate "$SERVICE" || true
if healthy; then log "ROLLED BACK to ${PREVIOUS:0:12}."; exit 3; fi
log "ROLLBACK ALSO UNHEALTHY. Needs attention now."; exit 4
}

main "$@"
exit 1
