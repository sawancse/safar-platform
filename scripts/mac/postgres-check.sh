#!/usr/bin/env bash
# Starts Postgres when it is down (launchd: com.bhramankaro.postgres-check, at login and every 2 min).
# After a power cut the old postmaster.pid can name a process number macOS has reused;
# Postgres then refuses to start and every service that needs the database crash-loops.
# To stop Postgres on purpose use `brew services stop postgresql@18`: this check then leaves it alone.
set -euo pipefail
export PATH="/opt/homebrew/opt/postgresql@18/bin:/opt/homebrew/bin:/usr/bin:/bin:/usr/sbin:/sbin"
data="${PG_DATA:-/opt/homebrew/var/postgresql@18}"
port="${PG_PORT:-5432}"
label="${PG_LABEL:-sh.brew.postgresql@18}"
service="gui/$(id -u)/$label"
lock="$data/postmaster.pid"

say() { echo "$(date '+%F %T') $*"; }
# Any Postgres process working in this data folder, including one that is still starting.
in_use() { lsof -a -c postgres -d cwd -Fn 2>/dev/null | grep -Fxq "n$data"; }
down() { ! pg_isready -q -h localhost -p "$port" && ! in_use; }

down || exit 0
sleep 5   # it may be starting right now
down || exit 0
launchctl print "$service" >/dev/null 2>&1 || exit 0   # stopped on purpose

if [ -f "$lock" ]; then
  started="$(sed -n 3p "$lock")"
  boot="$(sysctl -n kern.boottime | sed -E 's/^\{ sec = ([0-9]+),.*/\1/')"
  # Written before this Mac last started, so its owner cannot be running. A lock from
  # the current boot is left alone: Postgres clears that itself when the owner is gone.
  if [[ "$started" =~ ^[0-9]+$ && "$boot" =~ ^[0-9]+$ ]] && [ "$started" -lt "$boot" ]; then
    mv "$lock" "$data/postmaster.pid.stale"
    say "moved an old lock file aside (process $(head -1 "$data/postmaster.pid.stale"))"
  fi
fi

say "Postgres is down, starting it"
launchctl kickstart "$service"
for _ in $(seq 60); do
  if pg_isready -q -h localhost -p "$port"; then say "Postgres is up"; exit 0; fi
  sleep 1
done
say "Postgres did not start, see /opt/homebrew/var/log/postgresql@18.log"
exit 1
