#!/usr/bin/env bash
# Deploys one tested image to a DigitalOcean App Platform app and checks that it is live.
# Jenkins runs it after every check has passed (section 11 of DIGITALOCEAN-DEPLOY-GUIDE.md in the attendance repository):
#   deploy/deploy-do.sh <app-id> <component> <registry> <repository> <local-image> <commit> [public-health-url]
# Needs doctl, docker and python3 on the Jenkins machine, and DIGITALOCEAN_ACCESS_TOKEN in the
# environment (the Jenkins credential do-api-token).
#
# The image Jenkins tested is pushed to the Container Registry under the commit, and the app's
# component is pointed at exactly that tag. App Platform starts the new version next to the old
# one and only switches over when its health check passes, so a failed deploy leaves the
# previous version running. The first deploy replaces the component's GitHub source with the
# registry image; from then on only Jenkins deploys it.
#
# Exit codes:  0 deployed and healthy
#              3 the new version failed; App Platform kept the previous one running
#              4 deployed, but the public health check fails: needs attention now
#              1 anything else; the live version was not changed
set -euo pipefail

main() {
APP_ID="${1:?usage: deploy-do.sh <app-id> <component> <registry> <repository> <local-image> <commit> [public-url]}"
COMPONENT="${2:?}" REGISTRY="${3:?}" REPOSITORY="${4:?}" LOCAL_IMAGE="${5:?}" COMMIT="${6:?}"
PUBLIC_URL="${7:-}" KEEP_TAGS="${KEEP_TAGS:-5}" DEPLOY_TIMEOUT="${DEPLOY_TIMEOUT:-1200}"
: "${DIGITALOCEAN_ACCESS_TOKEN:?DIGITALOCEAN_ACCESS_TOKEN is not set}"
TAG="${COMMIT:0:12}"
REMOTE="registry.digitalocean.com/$REGISTRY/$REPOSITORY:$TAG"
log() { printf '==> %s\n' "$*"; }
work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT

log "Pushing $REMOTE"
doctl registry login --expiry-seconds 900 > /dev/null
docker tag "$LOCAL_IMAGE" "$REMOTE"
docker push --quiet "$REMOTE" > /dev/null
docker rmi "$REMOTE" > /dev/null 2>&1 || true

log "Pointing component $COMPONENT of app $APP_ID at $TAG"
doctl apps spec get "$APP_ID" --format json > "$work/spec.json"
python3 -I - "$work/spec.json" "$COMPONENT" "$REPOSITORY" "$TAG" << 'PY'
import json, sys
path, component, repository, tag = sys.argv[1:]
with open(path) as f:
    spec = json.load(f)
matches = [s for s in spec.get("services", []) if s.get("name") == component]
if not matches:
    sys.exit(f"The app has no service named {component!r}. Check 'component' in the Jenkinsfile.")
service = matches[0]
# A component has one source: drop the GitHub build settings, keep everything else.
for key in ("github", "gitlab", "bitbucket", "git", "dockerfile_path", "source_dir", "build_command"):
    service.pop(key, None)
service["image"] = {"registry_type": "DOCR", "repository": repository, "tag": tag}
with open(path, "w") as f:
    json.dump(spec, f, indent=2)
PY
doctl apps update "$APP_ID" --spec "$work/spec.json" > /dev/null

# Wait until App Platform has finished, whichever way it went.
end=$((SECONDS + DEPLOY_TIMEOUT))
while [ -n "$(app_field in_progress)" ]; do
  ((SECONDS < end)) || { log "Still deploying after ${DEPLOY_TIMEOUT}s. Check the app in the control panel."; exit 4; }
  sleep 10
done

if [ "$(app_field live_tag)" != "$TAG" ]; then
  log "The new version did not become active. App Platform kept the previous version running."
  doctl apps list-deployments "$APP_ID" --format ID,Phase,Progress,Cause 2> /dev/null | head -4 || true
  log "Build and runtime logs: doctl apps logs $APP_ID $COMPONENT --type deploy"
  exit 3
fi

if [ -n "$PUBLIC_URL" ]; then
  ok=false
  for _ in $(seq 30); do
    if curl -fsS --max-time 10 "$PUBLIC_URL" 2> /dev/null | grep -q '"UP"'; then ok=true; break; fi
    sleep 5
  done
  [ "$ok" = true ] || { log "DEPLOYED ${TAG}, BUT $PUBLIC_URL IS NOT UP. Needs attention now."; exit 4; }
fi

# Keep the newest tags, so the previous versions can still be rolled back to in the control panel.
doctl registry repository list-tags "$REPOSITORY" --format Tag,UpdatedAt --no-header 2> /dev/null |
  sort -k2 -r | awk -v keep="$KEEP_TAGS" 'NR > keep { print $1 }' |
  while read -r old; do doctl registry repository delete-tag "$REPOSITORY" "$old" --force > /dev/null || true; done

log "DEPLOYED ${TAG} and healthy."
exit 0
}

# in_progress: id of a running deployment (empty when none); live_tag: image tag the active deployment serves.
app_field() {
  doctl apps get "$APP_ID" --output json | python3 -I -c '
import json, sys
data = json.load(sys.stdin)
app = data[0] if isinstance(data, list) else data
what, component = sys.argv[1:]
if what == "in_progress":
    print((app.get("in_progress_deployment") or {}).get("id", ""))
else:
    for s in (app.get("active_deployment") or {}).get("spec", {}).get("services", []):
        if s.get("name") == component:
            print((s.get("image") or {}).get("tag", ""))
' "$1" "$COMPONENT"
}

main "$@"
exit 1
