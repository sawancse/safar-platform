#!/usr/bin/env bash
# Put an already built image live without a gap. Used by deploy.sh for the website and the gateway.
#   scripts/mac/switch.sh web | api-gateway
# 1. start the new version as <service>-next   2. send visitors there once it is healthy
# 3. update the normal container               4. send visitors back and remove <service>-next
# A version that does not get healthy never receives a visitor.
set -euo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")/../.."
COMPOSE_FILE="${SAFAR_COMPOSE_FILE:-docker-compose.mac.yml}"
DRAIN="${SAFAR_DRAIN_SECONDS:-10}"
WAIT="${SAFAR_HEALTH_SECONDS:-180}"
dc() { docker compose -f "$COMPOSE_FILE" --profile switch "$@"; }

svc="${1:-}"
case "$svc" in web) port=3000 ;; api-gateway) port=8080 ;; *) echo "Use: switch.sh web | api-gateway"; exit 1 ;; esac
next="$svc-next"

address() { docker inspect -f '{{range .NetworkSettings.Networks}}{{.IPAddress}}{{end}}' "$(dc ps -q "$1")"; }

healthy() {
  local id end=$((SECONDS + WAIT))
  while [ $SECONDS -lt $end ]; do
    id="$(dc ps -q "$1" 2>/dev/null || true)"
    [ -n "$id" ] && [ "$(docker inspect -f '{{.State.Health.Status}}' "$id" 2>/dev/null)" = healthy ] && return 0
    sleep 1
  done
  return 1
}

# The front answers from the new copy after this; requests already running finish on the old one.
point_to() {
  local ip; ip="$(address "$1")"
  [ -n "$ip" ] || { echo "$1 has no address"; return 1; }
  dc exec -T front sh -c "set -e; f=/etc/nginx/slots/$svc.conf; cp \$f /tmp/slot.old; echo 'server $ip:$port;' > \$f
    if nginx -t -q; then nginx -s reload; else cp /tmp/slot.old \$f; exit 1; fi"
  echo "$svc: visitors now go to $1"
}

healthy front || { echo "The front is not running: nothing changed."; exit 1; }
on_next=0
if [ -n "$(dc ps -q "$next")" ]; then
  dc exec -T front grep -qF "server $(address "$next"):$port;" "/etc/nginx/slots/$svc.conf" && on_next=1
fi

if [ $on_next = 0 ]; then
  echo "$svc: starting the new version next to the old one"
  dc up -d --no-deps --no-build --force-recreate "$next"
  if ! healthy "$next"; then
    dc logs --tail 40 "$next" || true
    dc rm -sf "$next"
    echo "$svc: the new version did not get healthy. The old version is still live."
    exit 1
  fi
  point_to "$next"
  sleep "$DRAIN"
else
  echo "$svc: an earlier deploy stopped halfway and visitors are on $next: finishing it"
fi

dc up -d --no-deps --no-build --force-recreate "$svc"
if ! healthy "$svc"; then
  echo "$svc: the normal container did not get healthy. The site keeps running on $next. Run this again after fixing it."
  exit 1
fi
point_to "$svc"
sleep "$DRAIN"
dc rm -sf "$next"
echo "$svc: done, no gap"
