#!/usr/bin/env bash
# Build the JARs on the Mac, then build the images and put them live without a gap (see switch.sh).
#   scripts/mac/deploy.sh                    everything that is running
#   scripts/mac/deploy.sh booking-service    one or more services
#   scripts/mac/deploy.sh web admin          website and admin panel
# Only ai-service and the front itself still restart in place (short gap).
set -euo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")/../.."
export JAVA_HOME="${JAVA_HOME:-$(/usr/libexec/java_home -v 25)}"
[ -f .env ] || { echo "No .env here: create it first (see .env.example)."; exit 1; }
dc() { docker compose -f docker-compose.mac.yml "$@"; }
in_front() { grep -q "^$1 " docker/front.services; }

if [ $# -eq 0 ]; then
  running="$(dc ps --services --status running)"
  if ! grep -qx front <<<"$running"; then   # first start on this Mac: nothing to switch
    mvn -B -ntp -q -T 4 -DskipTests clean package
    dc up -d --build
    exit 0
  fi
  while read -r s; do case "$s" in
    ai-service) set -- "$@" "$s" ;;
    *-next) ;;
    *) ! in_front "$s" || set -- "$@" "$s" ;;
  esac; done <<<"$running"
fi

modules=""
for s in "$@"; do
  case "$s" in web|admin|ai-service|front) continue ;; esac   # built inside Docker
  [ -f "services/$s/pom.xml" ] || { echo "No service called $s"; exit 1; }
  modules="${modules:+$modules,}services/$s"
done
[ -z "$modules" ] || mvn -B -ntp -q -T 4 -DskipTests -pl "$modules" clean package
dc build "$@"

failed=""
for s in "$@"; do
  if in_front "$s"; then scripts/mac/switch.sh "$s" || failed="$failed $s"; else dc up -d --no-deps "$s"; fi
done
dc ps
[ -z "$failed" ] || { echo "NOT updated, see above:$failed"; exit 1; }
