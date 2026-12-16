# Plan: move BhramanKaro production from the Windows PC to the Mac Studio

**Date:** 2026-12-16 · **Target:** Mac Studio (Apple Silicon Ultra, ~96 GB RAM, macOS) · **Status:** draft

## 1. What moves (inventory taken 2026-12-16 on the Windows PC)

| Piece | On Windows today | On the Mac |
|---|---|---|
| Postgres | Local install **18.3**, DB `safar` = **25 MB**, 20 schemas, only `plpgsql` extension | Homebrew `postgresql@18` (same major version) |
| Redis | **Memurai** on :6379 (holds refresh tokens, OTP rate limits) | Homebrew `redis` |
| Kafka + Zookeeper | Docker `cp-kafka:7.6.0` / `cp-zookeeper:7.6.0` | Same images (have arm64 builds), in OrbStack or Docker Desktop |
| Elasticsearch | Docker `elasticsearch:8.12.0` (was often OFF here: memory) | Same image, **always on** (96 GB is plenty) |
| Java services | 12 `run_*.sh` scripts, Java 17.0.12, Maven 3.9.6, `-Xmx128m` each | Temurin 17 arm64, Maven 3.9, give each 512 MB–1 GB |
| Web | Next.js 14 on :3000 (`npm run build` + `npm start`), Node 20.12 | Node 20 LTS, run under launchd |
| Admin | :3001 | same |
| AI service | FastAPI :8090 (not running now), Python 3.12 | Python 3.12 via `pyenv` or brew |
| Media files | `services/media-service/uploads/media` **96 MB**, `listing-service/uploads` 4 MB | Same relative paths, or `MEDIA_LOCAL_DIR` |
| Tunnel | cloudflared 2026.3, tunnel `1813756a-…`, `~/.cloudflared/config.yml` (bhramankaro.com, www, api, admin) | Homebrew `cloudflared`, same tunnel ID + credentials |
| Secrets | `safar-platform/.env`, `.env.production`, `admin/.env.production`, `frontend/mobile/.env`, `safar-web/.env.local`, `.env.production` | Copied by hand (USB / AirDrop), never via git |
| Other folders | `safar-outreach`, `safar-cook-ads`, `safar-mobile` | Copy as-is |

The data is small (≈125 MB in total), so the copy itself takes minutes. Most of the work is the Windows-only parts listed in §4.

## 2. Phase 0: prepare on Windows (no downtime)

1. **Save all uncommitted work.** The platform repo has your own uncommitted edits (auth / media / payment / admin / StorefrontPricing / docker-compose) plus the Zopper doc edits. Either commit them to a WIP branch and push, or copy the whole working tree. Don't rely on `git clone` alone.
2. Push both repos: `safar-platform` (`feat/scm-vendors-adapters`) and `safar-web` (`master`).
3. Make a safety backup:
   `pg_dump -Fc -h localhost -U <DB_USER> safar > safar-2026-12-xx.dump`
4. Collect into one folder on a USB drive (encrypted if possible):
   - all `.env*` files listed above
   - `C:\Users\Win-10\.cloudflared\cert.pem`
   - `C:\Users\Win-10\.cloudflared\1813756a-2bc6-4e5c-a9d2-1778770fffd2.json`
   - `C:\Users\Win-10\.cloudflared\config.yml`
5. Check external services for IP locks. If the Mac sits on the same network, the public IP doesn't change. Check whether any keys are tied to an IP or a machine: the Google Places key restrictions, LiteAPI, Razorpay (webhooks go to `api.bhramankaro.com`, which doesn't change), MSG91.

## 3. Phase 1: set up the Mac (no downtime)

```bash
# Basics
xcode-select --install
/bin/bash -c "$(curl -fsSL https://raw.githubusercontent.com/Homebrew/install/HEAD/install.sh)"
brew install git maven node@20 python@3.12 postgresql@18 redis cloudflared jq dos2unix
brew install --cask temurin@17 orbstack        # OrbStack = light Docker for Apple Silicon
brew services start postgresql@18
brew services start redis

# Keep it awake, and restart by itself after a power cut
sudo pmset -a sleep 0 disksleep 0 displaysleep 10 autorestart 1 womp 1
```

- Create the same DB role as in `.env`: `createuser -s <DB_USER>` + set the password, then `createdb -O <DB_USER> safar`.
- Clone both repos into `~/safar-platform` and `~/safar-web`, then copy the `.env*` files into place.
- Run `dos2unix` on every `.env*` file. The scripts already strip `\r`, but Node and Docker read the files raw.
- Start the infrastructure: `docker compose up -d safar-zookeeper safar-kafka safar-elasticsearch`. Postgres and Redis run from brew, not Docker.
- Settings → General → Login Items: allow OrbStack to start at login. Also turn on automatic login, so the Mac comes back by itself after a reboot.

## 4. Phase 2: fix the Windows-only parts (code changes, one PR)

| File | Problem | Fix |
|---|---|---|
| `run_*.sh` (12 files) | Paths are hard-coded as `/c/Users/Win-10/safar-platform/...` | Use `SAFAR_HOME="${SAFAR_HOME:-$(cd "$(dirname "$0")" && pwd)}"`. Raise `-Xmx128m` to 512m–1g (gateway, booking, listing, services). |
| `safarStartScript.sh`, `startAllServicesTabs.sh` | Open `git-bash.exe` windows | Replace with launchd (§6) or a single `start-all.sh` |
| `ListingController.java:57` | Default `media.upload-dir` = `C:\Users\Win-10\Pictures\pic` | Set `MEDIA_UPLOAD_DIR` in `.env`, or change the default to `./uploads` |
| `~/.cloudflared/config.yml` | `credentials-file: 'C:\Users\Win-10\...'` | `/Users/<you>/.cloudflared/1813756a-2bc6-4e5c-a9d2-1778770fffd2.json` |
| Docker volumes | `safar-platform_es_data`, `postgres_data` | Don't copy. ES is rebuilt from Postgres (§5 step 6); Postgres runs on brew. |

Check afterwards with `grep -rn "Win-10\|C:\\\\" --include=*.{sh,yml,java,ts,json} .`, which should find nothing.

## 5. Phase 3: dry run on the Mac (no downtime)

The goal is to prove everything works with a copy of the real data before switching any traffic.

1. Restore the safety dump: `pg_restore -h localhost -U <DB_USER> -d safar --no-owner safar-2026-12-xx.dump`.
2. Copy media: `services/media-service/uploads/` and `services/listing-service/uploads/` into the same paths on the Mac.
3. Build: `mvn -DskipTests install` at the root, then `npm ci && npm run build` in safar-web and admin.
   - The first build on the Mac runs `npm ci` fresh. Don't copy `node_modules` from Windows: it contains native binaries for x64 Windows.
4. Start all services. Flyway should report "Schema up to date" (services V47, listing V76, booking V50, …).
5. Test via localhost only. **Don't start the tunnel yet.**
   - Open `localhost:3000`: home page, /services/search, a storefront, a listing page with photos.
   - Log in with OTP, open the vendor and host dashboards, the QR stand page and the admin panel.
   - Run `mvn test` once. It doesn't need infrastructure, so it's a quick check that the toolchain is correct.
6. Rebuild the Elasticsearch index from Postgres. Use search-service's reindex job; check the endpoint name before cutover.
7. Note how long each service takes to start. That gives the downtime estimate for Phase 4.

## 6. Phase 4: cutover (≈30–45 min downtime, at night)

1. **Announce / pick a quiet time.** Check that no booking is mid-payment: `select … from bookings.bookings where status='PENDING_PAYMENT'`.
2. **On Windows, stop writes:** stop the cloudflared tunnel processes, which takes the site offline. Then stop the Java services and the web app.
3. **Final data copy:**
   - `pg_dump -Fc safar > final.dump` on Windows → copy → on the Mac, `dropdb safar && createdb safar && pg_restore …`.
   - Media: copy the two `uploads/` folders again (only new files).
   - **Redis:** run `memurai-cli SAVE`, copy `dump.rdb` from the Memurai data folder to the Mac (`/opt/homebrew/var/db/redis/`), then restart Redis. This keeps users logged in, because refresh tokens are stored in Redis. If the file won't load (format mismatch), skip it: everyone simply has to log in again once.
   - Kafka: don't copy. Before stopping, check the consumer lag is 0, so no events are lost.
4. **Start everything on the Mac:** infrastructure, then the Java services (gateway last), then web and admin.
5. **Start the tunnel on the Mac:** `cloudflared tunnel --config ~/.cloudflared/config.yml run`. It's the same tunnel ID, so the DNS stays as it is.
6. **Smoke test the public URLs:**
   - `https://bhramankaro.com`
   - `https://api.bhramankaro.com/api/v1/services/listings?size=1`
   - `https://admin.bhramankaro.com`
   - an OTP login
   - one test booking up to the payment page
   - a QR scan `/q/s/<slug>`
   - a Razorpay webhook (check `payment-service` logs after a test payment)
7. **Keep the Windows PC untouched for 1–2 weeks** with its services stopped. That is the rollback.

**Rollback:** stop the tunnel and services on the Mac, then start cloudflared and the services on Windows again. Any data written on the Mac after cutover would need a dump back to Windows, so decide on rollback within the first hour if you can.

## 7. Phase 5: run it properly on the Mac

- **launchd instead of "detached" processes.** One `~/Library/LaunchAgents/com.bhramankaro.<svc>.plist` per service, with `KeepAlive=true` and `RunAtLoad=true`. A crashed service then restarts by itself, and everything starts after a reboot. For the tunnel: `sudo cloudflared service install`.
- **Run Java from built JARs, not `mvn spring-boot:run`.** Use `java -jar target/<svc>.jar`. It starts faster, uses less memory and has no Maven in the loop. Build with `mvn -DskipTests package`.
- **Turn on Elasticsearch and hotel-supply (:8098) permanently.** They were off on Windows only for lack of memory.
- **Backups:**
  - nightly `pg_dump` (cron/launchd) to an external disk and to S3 or Google Drive, keeping 14 days;
  - weekly copy of the `uploads/` folders;
  - Time Machine on an external disk.
- **Power:** a UPS (Mac Studio + router + ONT), so a short power cut doesn't take the site down.
- **Monitoring:** a free uptime check (UptimeRobot / Better Stack) on `bhramankaro.com` and `api.bhramankaro.com/actuator/health`, with alerts on WhatsApp or email.
- **Security:**
  - FileVault on;
  - a separate macOS user for the services;
  - firewall on, with no ports opened on the router (the tunnel needs none);
  - remote access only through Tailscale or Screen Sharing over Tailscale.

## 8. Order of work and rough time

| Phase | Work | Time | Downtime |
|---|---|---|---|
| 0 | Save work, backup, collect secrets | 1 h | none |
| 1 | Mac setup | 2 h | none |
| 2 | Script/path fixes (one PR) | 2–3 h | none |
| 3 | Dry run with copied data | 2–3 h | none |
| 4 | Cutover | 1 h | 30–45 min |
| 5 | launchd, backups, monitoring | 3 h | none |

## 9. Open questions

1. Will the Mac be on the same internet connection as the PC? This matters only for keys locked to an IP.
2. Should the Windows PC become a backup server (a replica Postgres plus a standby tunnel connector), or be retired?
3. Run Java as JARs under launchd (recommended), or keep the `run_*.sh` + Maven style for now?
