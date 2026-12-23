#!/usr/bin/env bash
# All tests, including the PostgreSQL ones that Testcontainers runs in Docker.
set -euo pipefail
cd "$(dirname "$0")/.."
# Docker 29 refuses the old API version this Testcontainers release asks for by default.
mvn -B -ntp test -DargLine=-Dapi.version=1.44
# Without Docker those tests are skipped silently; a skipped check must not look green.
skipped=$(grep -ho '<testsuite [^>]*skipped="[1-9][0-9]*"' target/surefire-reports/TEST-*.xml | wc -l || true)
[ "$skipped" = 0 ] || { echo "$skipped test class(es) were skipped. Is Docker reachable?"; exit 1; }
