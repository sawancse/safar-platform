# Plan: move BhramanKaro production from the Windows PC to the Mac Studio

**Date:** 2026-12-16 · **Target:** Mac Studio (Apple Silicon Ultra, ~96 GB RAM, macOS) · **Status:** draft

## 1. What moves (inventory taken 2026-12-16 on the Windows PC)

| Piece | On Windows today | On the Mac |
|---|---|---|
| Postgres | Local install **18.3**, DB `safar` = **25 MB**, 20 schemas, only `plpgsql` extension | Homebrew `postgresql@18` (same major version) |
| Redis | **Memurai** on :6379 (holds refresh tokens, OTP rate limits) | Homebrew `redis` |
| Kafka + Zookeeper | Docker `cp-kafka:7.6.0` / `cp-zookeeper:7.6.0` | Same images (have arm64 builds), in OrbStack or Docker Desktop |
| Elasticsearch | Docker `elasticsearch:8.12.0` (was often OFF here: memory) | Same image, **always on** (96 GB is plenty) |
| Java services | 12 `run_*.sh` scripts, Java 17.0.12, Maven 3.9.6, `-Xmx128m` each | **Docker Compose containers** (§4b), Java 25 images (§4a), 512 MB–1 GB each. Temurin 25 + Maven on the Mac only to build the JARs. |
| Web | Next.js 14 on :3000 (`npm run build` + `npm start`), Node 20.12 | Next.js 16 + React 19 after the §3a check. Node 20.9 or later on the Mac directly (launchd); can join Compose later |
| Admin | :3001 | Same port, Vite 6. Serve the built copy (`npm run build && npm run preview`), never `npm run dev` |
| AI service | FastAPI :8090 (not running now), Python 3.12 | Python 3.12 via `pyenv` or brew |
| Media files | `services/media-service/uploads/media` **96 MB**, `listing-service/uploads` 4 MB | Same relative paths, or `MEDIA_LOCAL_DIR` |
| Tunnel | cloudflared 2026.3, tunnel `1813756a-…`, `~/.cloudflared/config.yml` (bhramankaro.com, www, api, admin) | Homebrew `cloudflared`, a **new tunnel** with new credentials |
| Secrets | `safar-platform/.env`, `.env.production`, `admin/.env.production`, `frontend/mobile/.env`, `safar-web/.env.local`, `.env.production` | **Created fresh on the Mac with new values**, never copied and never via git |
| Other folders | `safar-outreach`, `safar-cook-ads`, `safar-mobile` | Copy as-is |

The data is small (≈125 MB in total), so the copy itself takes minutes. Most of the work is the Windows-only parts listed in §4.

## 2. Phase 0: prepare on Windows (no downtime)

1. **Save all uncommitted work.** The platform repo has your own uncommitted edits (auth / media / payment / admin / StorefrontPricing / docker-compose) plus the Zopper doc edits. Either commit them to a WIP branch and push, or copy the whole working tree. Don't rely on `git clone` alone.
2. Push both repos: `safar-platform` and `safar-web` (both `feat/kyc-id-verification`).
3. Make a safety backup:
   `pg_dump -Fc -h localhost -U <DB_USER> safar > safar-2026-12-xx.dump`
4. Collect into one folder on a USB drive (encrypted if possible):
   - the database dump from step 3
   - `services/media-service/uploads`, `services/listing-service/uploads`, `pic/`

   Do not copy `.env*`, `.cloudflared` or `node_modules`: secrets and the tunnel are made new on the Mac. `ENCRYPTION_AES_KEY` is the exception to plan for: existing data must be re-encrypted before the key changes.
5. Check external services for IP locks. If the Mac sits on the same network, the public IP doesn't change. Check whether any keys are tied to an IP or a machine: the Google Places key restrictions, LiteAPI, Razorpay (webhooks go to `api.bhramankaro.com`, which doesn't change), MSG91.

## 3. Phase 1: set up the Mac (no downtime)

**Shortcut:** `scripts/mac/setup-mac.sh` does the steps below: brew packages (incl. temurin@25, OrbStack), Postgres/Redis services, clones `safar-platform` and `safar-web` (both `feat/kyc-id-verification`, the live branch), checks which secrets and upload folders are still missing, and creates the DB role from `.env`. Run it again after creating `.env`. All `run_*.sh` scripts and `safarStartScript.sh` now find their own folder (`SAFAR_HOME`), so they work from `~/safar-platform` without edits; `SAFAR_JVM_OPTS` overrides the 128 MB heap.

```bash
# Basics
xcode-select --install
/bin/bash -c "$(curl -fsSL https://raw.githubusercontent.com/Homebrew/install/HEAD/install.sh)"
brew install git maven node@24 python@3.12 postgresql@18 redis cloudflared jq dos2unix   # Homebrew disabled node@20 on 2026-10-28
brew install --cask temurin@25 orbstack        # Java 25 LTS (see §4a); OrbStack = light Docker for Apple Silicon
brew services start postgresql@18
brew services start redis

# Keep it awake, and restart by itself after a power cut
sudo pmset -a sleep 0 disksleep 0 displaysleep 10 autorestart 1 womp 1
```

- Create the same DB role as in `.env`: `createuser -s <DB_USER>` + set the password, then `createdb -O <DB_USER> safar`.
- Clone both repos into `~/safar-platform` and `~/safar-web`, then create the `.env*` files with new secrets:

  ```bash
  # All backend services, admin/ and the mobile app (frontend/mobile)
  git clone -b feat/kyc-id-verification https://github.com/sawancse/safar-platform.git ~/safar-platform
  # Website
  git clone -b feat/kyc-id-verification https://github.com/sawancse/safar-web.git ~/safar-web
  # Optional: old standalone mobile app (private, needs a GitHub login)
  git clone -b master https://github.com/sawancse/safar-mobile.git ~/safar-mobile
  ```
- Run `dos2unix` on every `.env*` file. The scripts already strip `\r`, but Node and Docker read the files raw.
- Infrastructure (Kafka, Zookeeper, Elasticsearch) comes up with the rest of the stack from `docker-compose.mac.yml` (§4b). Postgres and Redis run from brew, not Docker.
- Let containers reach brew Postgres/Redis: in `postgresql.conf` set `listen_addresses = 'localhost'` (OrbStack forwards `host.docker.internal` to the Mac's localhost; if it doesn't, use `'*'` + a `pg_hba.conf` line for the Docker subnet only). Redis: `bind 127.0.0.1` works the same way.
- Settings → General → Login Items: allow OrbStack to start at login. Also turn on automatic login, so the Mac comes back by itself after a reboot.

## 3a. Dependency upgrades (2026-12-19): check on the Mac before going live

| App | Branch | Change | `npm audit` |
|---|---|---|---|
| Admin | `feat/scm-vendors-adapters` (merged) | Vite 5 → 6.4.6, React Router 6 → 7, small package updates. Dev and preview listen on 127.0.0.1 only. | 14 → 0 |
| Website | `feat/kyc-id-verification` (merged there; **not in `master` yet**) | Next.js 14 → 16.5.3, React 18 → 19, react-leaflet 5, react-datepicker 7.6. `next-intl`, the lint setup and the image endpoint are gone. | 32 → 0 |
| Mobile (`frontend/mobile`) | – | Not audited yet | – |

Both were type-checked and built in a clean `node:20-slim` container. The website was also opened in a browser there (about 109 pages, live data, read-only).

**Website: test the live branch (it includes the upgrade)**

```bash
cd ~/safar-web
git fetch && git switch feat/kyc-id-verification
npm ci && npm run build && npm start        # http://localhost:3000
```

Still to check by hand:

- [ ] Website: log in and out; customer, host and vendor dashboards
- [ ] Website: one full booking with payment
- [ ] Website: map for picking a location, and the project page map
- [ ] Website: print a QR stand
- [ ] Admin: log in and out, side menu, open a host from Hosts and from Payouts, refresh on an inner page

When all of that works, merge the website (a push to `master` also starts an Amplify build, so first check that Amplify supports Next.js 16 or turn its auto-build off):

```bash
git switch master && git merge --ff-only origin/feat/kyc-id-verification && git push
```

**`feat/review-media-and-assistant` (both repos)** does not have these upgrades. Merge them in before using it. In the website, any new page that calls `useSearchParams` needs a `<Suspense>` wrapper.

## 4. Phase 2: fix the Windows-only parts (code changes, one PR)

| File | Problem | Fix |
|---|---|---|
| `run_*.sh` (12 files) | Paths are hard-coded as `/c/Users/Win-10/safar-platform/...` | Not used in production on the Mac (Compose runs the services). Optional: use `SAFAR_HOME="${SAFAR_HOME:-$(cd "$(dirname "$0")" && pwd)}"` so they still work for running one service outside Docker while debugging. |
| `safarStartScript.sh`, `startAllServicesTabs.sh` | Open `git-bash.exe` windows | Replaced by `docker compose -f docker-compose.mac.yml up -d` (§4b) |
| `ListingController.java:57` | Default `media.upload-dir` = `C:\Users\Win-10\Pictures\pic` | Set `MEDIA_UPLOAD_DIR` in `.env`, or change the default to `./uploads` |
| `~/.cloudflared/config.yml` | `credentials-file: 'C:\Users\Win-10\...'` | `/Users/<you>/.cloudflared/1813756a-2bc6-4e5c-a9d2-1778770fffd2.json` |
| Docker volumes | `safar-platform_es_data`, `postgres_data` | Don't copy. ES is rebuilt from Postgres (§5 step 6); Postgres runs on brew. |

Check afterwards with `grep -rn "Win-10\|C:\\\\" --include=*.{sh,yml,java,ts,json} .`, which should find nothing.

### 4a. Java 17 → 25 upgrade (decided 2026-12-16, done as part of this move)

The Mac starts on Java 25 (the current LTS), so Java 17 is never installed there and everything is tested once, in the Phase 3 dry run. Java 27 was ruled out: it gets only ~6 months of support and would likely force Spring Boot 4.x. Java 21 was ruled out: virtual threads can hang on `synchronized` (fixed in 24+).

| What | Where |
|---|---|
| `java.version`, `maven.compiler.source/target`, compiler plugin `source/target` 17 → 25 | root `pom.xml` (lines 42–44, 126–127) |
| Spring Boot 3.4.0 → latest 3.5.x (3.4 is out of free support; 3.5 brings a Lombok that knows Java 25) | root `pom.xml` parent |
| `eclipse-temurin:17-jdk-alpine` / `17-jre-alpine` → `25-…` | 13 `services/*/Dockerfile` |
| `java-version: '17'` → `'25'` | `.github/workflows/ci.yml`, `deploy-services.yml` |
| "Java 17" mentions | `CLAUDE.md`, `DEPLOYMENT_UBUNTU.md`, `scripts/setup-ubuntu-dev.sh` |

- Checked 2026-12-16: no code uses APIs removed since 17 (Thread stop/suspend, SecurityManager, `sun.misc`, `finalize()`), so no Java code changes are expected. Spring Boot 3.5 may bring small dependency/config changes: read its release notes.
- Do the change on a branch before the Mac arrives if there is time, and run `mvn test` on Java 25 on the Mac in Phase 3.
- Keep the Windows PC on Java 17 and the old commit until cutover is done, so rollback still works.
- **Virtual threads:** leave off at first. Once stable, try `spring.threads.virtual.enabled=true` on gateway, booking and payment, one service at a time.
- Effort: about 1–1½ days, mostly build and testing.

### 4b. Run the Java services in Docker Compose (decided 2026-12-16)

All Java services run as containers from one compose file. Compose's `restart: unless-stopped` replaces launchd: a crashed service restarts itself, and the stack comes back after a reboot (OrbStack starts at login). Not Kubernetes: on one machine it adds moving parts and gives nothing extra.

**What runs where**

| In Docker Compose | On the Mac directly |
|---|---|
| All 16 Java services + ai-service, Kafka, Zookeeper, Elasticsearch | Postgres 18 and Redis (brew): simple `pg_dump` backups, data never depends on a Docker volume |
| | cloudflared tunnel (`cloudflared service install`) |
| | safar-web `npm start` (:3000) under launchd; admin stays the local Vite dev server (:3001) |

**Work items**

1. **New file `docker-compose.mac.yml`.** Don't build on the old `docker-compose.yml`: its app services are stale (booking on 8085 instead of 8095, datasource URL without `currentSchema`, Postgres/Redis in containers), and it holds uncommitted local edits. In the new file, for each service:
   - `restart: unless-stopped`, a `healthcheck` on `/actuator/health`, `mem_limit` (512m; 1g for gateway, booking, listing, services-service);
   - `ports: "127.0.0.1:<port>:<port>"` (same ports as today, so the tunnel and admin's Vite proxy need no change; bound to 127.0.0.1 so nothing is reachable from the LAN);
   - `env_file: .env` plus overrides:
     - `SPRING_DATASOURCE_URL=jdbc:postgresql://host.docker.internal:5432/safar?currentSchema=<schema>` (same schema as in that service's `application.yml`);
     - `SPRING_DATA_REDIS_HOST=host.docker.internal`;
     - `SPRING_KAFKA_BOOTSTRAP_SERVERS=kafka:29092` (also `KAFKA_BOOTSTRAP`, which some yml files read);
     - every `*_SERVICE_URL` as `http://<service-name>:<port>` (all yml files already read these, e.g. `${BOOKING_SERVICE_URL:http://localhost:8095}`), so **no Java code changes**.
   - `depends_on` with `condition: service_healthy` for Kafka/ES where the service needs them; gateway starts last.
2. **Kafka with two listeners:** `PLAINTEXT://kafka:29092` for containers and `PLAINTEXT_HOST://localhost:9092` for tools run on the Mac (`KAFKA_LISTENER_SECURITY_PROTOCOL_MAP`, `KAFKA_INTER_BROKER_LISTENER_NAME=PLAINTEXT`).
3. **Dockerfiles that copy a pre-built JAR.** Today each Dockerfile runs Maven inside Docker (slow, downloads dependencies ~15 times). New pattern: `mvn -DskipTests package` once on the Mac, then each Dockerfile is just `FROM eclipse-temurin:25-jre` + `COPY target/*.jar app.jar` + the existing non-root user and `ENTRYPOINT`. Full rebuild ~2 min instead of ~20. Use the Debian-based `25-jre` image, not `-alpine`: native libs (Netty, Snappy for Kafka) are more reliable on arm64 glibc.
4. **3 new Dockerfiles:** flight-service, hotel-supply-service, insurance-service (same pattern).
5. **Uploaded files as bind mounts,** so photos survive rebuilds and are backed up as normal files:
   - `./services/media-service/uploads:/app/uploads` and `./services/listing-service/uploads:/app/uploads`.
   - Check the upload-dir setting each service reads (`media.upload-dir`, `MEDIA_LOCAL_DIR`) and set it to the mounted path; `ListingController.java:57` defaults to a Windows path, so the env value is required.
   - The image runs as user `safar`: make sure it can write to the mounted folders (`chown`, or run with the Mac user's uid via `user:`).
6. **Public URLs stay public:** `MEDIA_PUBLIC_BASE_URL` etc. stay `https://api.bhramankaro.com`; only service-to-service URLs use container names.
7. **Helper script `deploy.sh <service>`:** `mvn -pl services/<service> -am -DskipTests package && docker compose -f docker-compose.mac.yml up -d --build <service>`. With no argument it rebuilds everything.

**Day-to-day commands**

```bash
docker compose -f docker-compose.mac.yml up -d                         # start everything
docker compose -f docker-compose.mac.yml ps                            # status + health
docker compose -f docker-compose.mac.yml logs -f booking-service       # logs
./deploy.sh booking-service                                            # ship one change (~1 min)
docker compose -f docker-compose.mac.yml restart payment-service       # restart one
```

Logs: set the `json-file` log driver with `max-size: 20m`, `max-file: 5` so logs can't fill the disk.

Effort: about 1–1½ days on top of §4a. It can be written and tested on the Mac during the Phase 3 dry run.

## 5. Phase 3: dry run on the Mac (no downtime)

The goal is to prove everything works with a copy of the real data before switching any traffic.

1. Restore the safety dump: `pg_restore -h localhost -U <DB_USER> -d safar --no-owner safar-2026-12-xx.dump`.
2. Copy media: `services/media-service/uploads/` and `services/listing-service/uploads/` into the same paths on the Mac.
3. Build: `mvn -DskipTests package` at the root, then `docker compose -f docker-compose.mac.yml build`. Then `npm ci && npm run build` in safar-web, and `npm ci` in admin.
   - The first build on the Mac runs `npm ci` fresh. Don't copy `node_modules` from Windows: it contains native binaries for x64 Windows.
4. Start the stack: `docker compose -f docker-compose.mac.yml up -d`, then `ps` until every service is `healthy`. Flyway should report "Schema up to date" in the logs (services V47, listing V76, booking V50, …). Reboot the Mac once and check everything comes back by itself.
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
4. **Start everything on the Mac:** `docker compose -f docker-compose.mac.yml up -d` (Compose starts infrastructure first and the gateway last), wait for all `healthy`, then web and admin.
5. **Start the tunnel on the Mac:** `cloudflared tunnel --config ~/.cloudflared/config.yml run`. It is a new tunnel, so point the DNS at it first: `cloudflared tunnel route dns --overwrite-dns <new-tunnel> <hostname>` for bhramankaro.com, www, api and admin.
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

- **Java services: Docker Compose** (§4b) with `restart: unless-stopped`. OrbStack starts at login, so the stack comes back after a reboot.
- **launchd only for what runs outside Docker:** safar-web (`com.bhramankaro.web.plist`, `KeepAlive=true`, `RunAtLoad=true`). Tunnel: `sudo cloudflared service install`. Postgres/Redis: `brew services`.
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
| 2a | Java 25 + Spring Boot 3.5 (§4a) | 1–1½ days | none |
| 2b | Docker Compose stack (§4b) | 1–1½ days | none |
| 3 | Dry run with copied data | 2–3 h | none |
| 4 | Cutover | 1 h | 30–45 min |
| 5 | launchd for web, backups, monitoring | 2 h | none |

## 9. Open questions

1. Will the Mac be on the same internet connection as the PC? This matters only for keys locked to an IP.
2. Should the Windows PC become a backup server (a replica Postgres plus a standby tunnel connector), or be retired?
3. ~~Run Java as JARs under launchd, or keep `run_*.sh`?~~ **Decided 2026-12-16: Docker Compose** (§4b).
