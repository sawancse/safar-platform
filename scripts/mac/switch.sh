#!/usr/bin/env bash
# Put an already built image live without a gap. Used by deploy.sh for everything in docker/front.services.
#   scripts/mac/switch.sh <service>
# 1. start the new version as <service>-next   2. send visitors there once it is healthy
# 3. update the normal container               4. send visitors back and remove <service>-next
# A version that does not get healthy never receives a visitor. The second copy runs no timed jobs
# and reads no Kafka messages, so nothing is sent or refunded twice.
set -euo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")/../.."
COMPOSE_FILE="${SAFAR_COMPOSE_FILE:-docker-compose.mac.yml}"
DRAIN="${SAFAR_DRAIN_SECONDS:-10}"
WAIT="${SAFAR_HEALTH_SECONDS:-180}"
dc() { docker compose -f "$COMPOSE_FILE" --profile switch "$@"; }

svc="${1:-}"
port="$(awk -v s="$svc" '$1 == s { print $2 }' docker/front.services)"
[ -n "$port" ] || { echo "Use: switch.sh <a service from docker/front.services>"; exit 1; }
next="$svc-next"
tmp="$(mktemp -d)"; trap 'rm -rf "$tmp"' EXIT

# Both versions use the same database for a minute, so a migration must not take away what the
# old version still needs. Prints the lines of new migrations that could.
risky_migrations() {
  local old image id new
  old="$(dc ps -q "$svc")"; [ -n "$old" ] || return 0   # nothing running that could break
  # "config --images <service>" also lists what the service depends on
  image="$(dc config --images "$svc" | grep -E "/$svc(:|\$)" | head -1)"; [ -n "$image" ] || return 1
  docker cp -q "$old:/app/app.jar" "$tmp/old.jar" || return 1
  id="$(docker create "$image")" || return 1
  docker cp -q "$id:/app/app.jar" "$tmp/new.jar" || { docker rm "$id" >/dev/null; return 1; }
  docker rm "$id" >/dev/null
  for j in old new; do
    unzip -Z1 "$tmp/$j.jar" > "$tmp/$j.all" || return 1
    { grep 'db/migration/.*sql$' "$tmp/$j.all" || true; } | sort > "$tmp/$j.txt"
  done
  comm -13 "$tmp/old.txt" "$tmp/new.txt" > "$tmp/added.txt" || return 1
  while read -r new; do
    unzip -p "$tmp/new.jar" "$new" > "$tmp/new.sql" || return 1
    sed 's/--.*//' "$tmp/new.sql" \
      | { grep -iE '(^|[^a-z_])(drop|rename|truncate|set not null|add constraint|unique|type)([^a-z_]|$)' || true; } | sed "s#^#${new##*/}: #"
  done < "$tmp/added.txt"
}

# Timed jobs start at :00 and :30. Around those minutes no copy may be missing.
wait_for_quiet_minute() {
  while case "$(date +%M)" in 29|59|00|30) true ;; *) false ;; esac; do sleep 5; done
}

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

java=0; [ -f "services/$svc/pom.xml" ] && java=1
if [ $on_next = 0 ]; then
  if [ $java = 1 ] && [ -z "${SAFAR_MIGRATION_CHECKED:-}" ]; then
    risky="$(risky_migrations)" || { echo "$svc: nothing changed. Could not compare the migrations."; exit 1; }
    if [ -n "$risky" ]; then
      printf '%s\n' "$svc: nothing changed. A new migration may break the version that is still running:" "$risky" \
        "If the old version can live with it: SAFAR_MIGRATION_CHECKED=1 scripts/mac/switch.sh $svc" \
        "If not, restart in place (short gap): docker compose -f $COMPOSE_FILE up -d --no-deps $svc"
      exit 1
    fi
  fi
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

[ $java = 0 ] || [ -n "${SAFAR_SKIP_QUIET:-}" ] || wait_for_quiet_minute
dc up -d --no-deps --no-build --force-recreate "$svc"
if ! healthy "$svc"; then
  echo "$svc: the normal container did not get healthy. The site keeps running on $next. Run this again after fixing it."
  exit 1
fi
point_to "$svc"
sleep "$DRAIN"
dc rm -sf "$next"
echo "$svc: done, no gap"
