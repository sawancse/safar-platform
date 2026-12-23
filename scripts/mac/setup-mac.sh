#!/usr/bin/env bash
#
# Phase 1 of the Mac Studio move: install the toolchain and check out every repo.
# Safe to run again: it skips what is already installed and only fast-forwards
# existing checkouts.
#
# Plan: _bmad-output/planning-artifacts/mac-studio-migration-plan.md
#
# Usage (on the Mac, in Terminal):
#   curl -fsSL https://raw.githubusercontent.com/sawancse/safar-platform/feat/kyc-id-verification/scripts/mac/setup-mac.sh -o setup-mac.sh
#   bash setup-mac.sh            # repos go to ~/safar-platform and ~/safar-web
#   SAFAR_DIR=~/code bash setup-mac.sh
#   PLATFORM_BRANCH=feat/x WEB_BRANCH=feat/x bash setup-mac.sh   # other branches
#   WITH_OLD_MOBILE=1 bash setup-mac.sh   # also the old standalone app (private repo)
#
# Every backend service, admin/ and the current mobile app (frontend/mobile) are
# folders in safar-platform, so one clone brings them all. The website is safar-web.
#
# Secrets are created fresh on the Mac: do not copy old .env files, and never copy
# node_modules (run "npm ci"). This script does not start any Safar service.

set -euo pipefail

SAFAR_DIR="${SAFAR_DIR:-$HOME}"
PLATFORM_REPO="https://github.com/sawancse/safar-platform.git"
PLATFORM_BRANCH="${PLATFORM_BRANCH:-feat/kyc-id-verification}"
WEB_REPO="https://github.com/sawancse/safar-web.git"
WEB_BRANCH="${WEB_BRANCH:-feat/kyc-id-verification}"
MOBILE_REPO="https://github.com/sawancse/safar-mobile.git"

say()  { printf '\n\033[1;34m==> %s\033[0m\n' "$*"; }
warn() { printf '\033[1;33m!! %s\033[0m\n' "$*"; }

[ "$(uname -s)" = Darwin ] || { echo "This script is for macOS."; exit 1; }

# ── 1. Homebrew + toolchain ──────────────────────────────────────────────────
if ! command -v brew >/dev/null 2>&1; then
  say "Installing Homebrew"
  xcode-select -p >/dev/null 2>&1 || xcode-select --install || true
  /bin/bash -c "$(curl -fsSL https://raw.githubusercontent.com/Homebrew/install/HEAD/install.sh)"
  eval "$(/opt/homebrew/bin/brew shellenv)"
  grep -q 'brew shellenv' ~/.zprofile 2>/dev/null || echo 'eval "$(/opt/homebrew/bin/brew shellenv)"' >> ~/.zprofile
fi

say "Installing packages"
brew install git maven node@24 python@3.12 postgresql@18 redis cloudflared jq dos2unix
brew install --cask temurin@25 orbstack   # Java 25 LTS (plan 4a), OrbStack = Docker for Apple Silicon
brew link --overwrite --force node@24 >/dev/null 2>&1 || true

say "Starting Postgres and Redis (brew services)"
brew services start postgresql@18
brew services start redis

# ── 2. Repos ─────────────────────────────────────────────────────────────────
checkout() {  # url branch dir
  local url="$1" branch="$2" dir="$3"
  if [ -d "$dir/.git" ]; then
    say "Updating $dir ($branch)"
    git -C "$dir" fetch --all --prune
    git -C "$dir" checkout "$branch"
    git -C "$dir" pull --ff-only
  else
    say "Cloning $url ($branch) into $dir"
    git clone --branch "$branch" "$url" "$dir"
  fi
  # Scripts were written on Windows: make sure they are executable here.
  find "$dir" -maxdepth 3 -name '*.sh' -not -path '*/node_modules/*' -exec chmod +x {} +
}
mkdir -p "$SAFAR_DIR"
checkout "$PLATFORM_REPO" "$PLATFORM_BRANCH" "$SAFAR_DIR/safar-platform"
checkout "$WEB_REPO"      "$WEB_BRANCH"      "$SAFAR_DIR/safar-web"
if [ "${WITH_OLD_MOBILE:-0}" = 1 ]; then
  checkout "$MOBILE_REPO" master "$SAFAR_DIR/safar-mobile"   # private: needs a GitHub login
fi

say "Services in this checkout"
for d in "$SAFAR_DIR"/safar-platform/services/*/; do
  if [ -f "$d/pom.xml" ] || [ -f "$d/requirements.txt" ]; then echo "  $(basename "$d")"; fi
done

# ── 3. Secrets / data that git does not carry ───────────────────────────────
say "Checking files git does not carry (create them here with NEW secrets)"
missing=0
for f in \
  "$SAFAR_DIR/safar-platform/.env" \
  "$SAFAR_DIR/safar-platform/admin/.env.production" \
  "$SAFAR_DIR/safar-platform/frontend/mobile/.env" \
  "$SAFAR_DIR/safar-web/.env.local" \
  "$SAFAR_DIR/safar-web/.env.production" \
  "$HOME/.cloudflared/cert.pem" \
  "$HOME/.cloudflared/config.yml"; do
  if [ -f "$f" ]; then
    dos2unix -q "$f" 2>/dev/null || true
    echo "  ok       $f"
  else
    echo "  MISSING  $f"; missing=1
  fi
done
for d in services/media-service/uploads services/listing-service/uploads pic; do
  [ -d "$SAFAR_DIR/safar-platform/$d" ] && echo "  ok       $d/" || echo "  MISSING  $d/  (copy from the Windows PC)"
done
if [ -f "$HOME/.cloudflared/config.yml" ] && grep -q 'C:\\' "$HOME/.cloudflared/config.yml"; then
  warn "~/.cloudflared/config.yml still has a Windows credentials-file path; change it to $HOME/.cloudflared/<tunnel-id>.json"
fi

# ── 4. Database role + empty DB (data is restored later, plan Phase 3) ──────
ENV_FILE="$SAFAR_DIR/safar-platform/.env"
if [ -f "$ENV_FILE" ]; then
  DB_USER="$(grep -E '^DB_USER=' "$ENV_FILE" | head -1 | cut -d= -f2- | tr -d '\r"')"
  DB_PASS="$(grep -E '^DB_PASS=' "$ENV_FILE" | head -1 | cut -d= -f2- | tr -d '\r"')"
  PSQL="$(brew --prefix postgresql@18)/bin/psql"
  sleep 2
  if [ -n "$DB_USER" ] && ! "$PSQL" -d postgres -tAc "select 1 from pg_roles where rolname='$DB_USER'" | grep -q 1; then
    say "Creating Postgres role $DB_USER and database safar"
    "$PSQL" -d postgres -v ON_ERROR_STOP=1 -c "create role \"$DB_USER\" with login superuser password '$DB_PASS'"
    "$(brew --prefix postgresql@18)/bin/createdb" -O "$DB_USER" safar
  else
    echo "  Postgres role ${DB_USER:-?} already there (or DB_USER not set)"
  fi
else
  warn "No .env yet: create it with new secrets, then run this script again to create the DB role."
fi

# ── 5. Next steps ────────────────────────────────────────────────────────────
say "Done with setup."
cat <<EOF
Still to do by hand (see the plan):
  - Tunnel: "cloudflared tunnel login", create a NEW tunnel, write ~/.cloudflared/config.yml.
  - Website: cd safar-web && npm ci && npm run build && npm start
    This branch already has the Next.js 16 upgrade; go through the checks in plan 3a.
  - Admin: cd safar-platform/admin && npm ci && npm run build && npm run preview
    Never put "npm run dev" on a public address.
  - Keep the Mac awake / restart after power cut:
      sudo pmset -a sleep 0 disksleep 0 displaysleep 10 autorestart 1 womp 1
  - Settings -> General -> Login Items: allow OrbStack; turn on automatic login.
  - Phase 2a/2b: Java 25 + Spring Boot 3.5, docker-compose.mac.yml.
  - Phase 3 dry run: pg_restore the dump, copy uploads, build, start, test on localhost.
EOF
[ "$missing" = 0 ] || warn "Some files are missing (listed above). Create the secrets fresh; only uploads/ and pic/ are copied."
