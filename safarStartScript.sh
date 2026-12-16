#!/usr/bin/env bash
#
# Start Safar backend services with their run_<service>.sh scripts.
# Works from any checkout:
#   - Windows (Git Bash): each service opens in its own Git Bash window, as before.
#   - macOS / Linux: each service runs in the background, log in logs/<service>.log.
#
# On the Mac production stack the services run in Docker Compose instead
# (see _bmad-output/planning-artifacts/mac-studio-migration-plan.md, section 4b);
# this script is for running them outside Docker (dev / debugging).
#
# Usage:
#   ./safarStartScript.sh                      # all services below
#   ./safarStartScript.sh booking-service ...  # only these
#   SAFAR_JVM_OPTS="-Xmx768m" ./safarStartScript.sh   # bigger heap (Mac)
#
# It no longer rewrites the run_*.sh files (that used to wipe their .env loading).

SAFAR_HOME="${SAFAR_HOME:-$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)}"
export SAFAR_HOME
cd "$SAFAR_HOME" || exit 1

if [ "$#" -gt 0 ]; then
  PROJECTS=("$@")
else
  PROJECTS=(api-gateway auth-service user-service listing-service search-service booking-service
            payment-service review-service media-service notification-service services-service)
fi

case "$(uname -s)" in
  MINGW*|MSYS*|CYGWIN*) MODE=windows ;;
  *)                    MODE=background ;;
esac
mkdir -p logs

for project in "${PROJECTS[@]}"; do
  script="run_$project.sh"
  if [ ! -f "$script" ]; then
    echo "Skip $project: $script not found"
    continue
  fi
  echo "Starting $project"
  if [ "$MODE" = windows ]; then
    start "" "C:\Program Files\Git\git-bash.exe" -c "./$script"
  else
    nohup bash "$script" > "logs/$project.log" 2>&1 &
    echo "  pid $!  log logs/$project.log"
  fi
done
