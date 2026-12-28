#!/usr/bin/env bash
# Build the JARs on the Mac, then build and (re)start the containers.
#   scripts/mac/deploy.sh                    every live service (restarts everything: short gap)
#   scripts/mac/deploy.sh booking-service    one or more services
#   scripts/mac/deploy.sh web admin          website (no gap, see switch.sh) and admin panel
set -euo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")/../.."
export JAVA_HOME="${JAVA_HOME:-$(/usr/libexec/java_home -v 25)}"
[ -f .env ] || { echo "No .env here: create it first (see .env.example)."; exit 1; }

if [ $# -eq 0 ]; then
  mvn -B -ntp -q -T 4 -DskipTests clean package
else
  modules=""
  for s in "$@"; do
    case "$s" in web|admin|ai-service) continue ;; esac   # built inside Docker
    [ -f "services/$s/pom.xml" ] || { echo "No service called $s"; exit 1; }
    modules="${modules:+$modules,}services/$s"
  done
  [ -z "$modules" ] || mvn -B -ntp -q -DskipTests -pl "$modules" clean package
fi
if [ $# -eq 0 ]; then
  docker compose -f docker-compose.mac.yml up -d --build
else
  # Only the named services: leave everything they depend on alone.
  docker compose -f docker-compose.mac.yml build "$@"
  # The website and the gateway switch over without a gap; the rest restarts in place.
  rest=()
  for s in "$@"; do case "$s" in web|api-gateway) ;; *) rest+=("$s") ;; esac; done
  [ ${#rest[@]} -eq 0 ] || docker compose -f docker-compose.mac.yml up -d --no-deps "${rest[@]}"
  for s in "$@"; do case "$s" in web|api-gateway) scripts/mac/switch.sh "$s" ;; esac; done
fi
docker compose -f docker-compose.mac.yml ps
