#!/usr/bin/python3
"""Watches the live stack on the Mac (launchd: com.bhramankaro.watchdog, every 2 min).

Checks the containers, Postgres, Redis, the public site through the tunnel, disk space and
backup age. Sends one Telegram message when something breaks and one when it recovers.
Restarts a container that is running but stays unhealthy, and the tunnel when only the
public side fails: at most 3 times an hour each, never during a deploy. A container that
was stopped by hand is reported, not started. Postgres is started by postgres-check.sh.

  scripts/mac/watchdog.py --setup    connect the Telegram bot (asks for the token)
  scripts/mac/watchdog.py --status   show the checks now, change nothing
"""
import fcntl
import getpass
import json
import os
import re
import shutil
import socket
import subprocess
import sys
import time
import urllib.parse
import urllib.request
from pathlib import Path

REPO = Path(__file__).resolve().parents[2]
HOME = Path.home()
PROJECT = os.environ.get("WATCHDOG_PROJECT", "safar")
STATE_DIR = Path(os.environ.get("WATCHDOG_STATE_DIR", HOME / "Library/Application Support/bhramankaro-watchdog"))
CONFIG = Path(os.environ.get("WATCHDOG_CONFIG", HOME / ".config/bhramankaro/watchdog.env"))
BACKUPS = Path(os.environ.get("BACKUP_DIR", HOME / "BhramanKaro-backups"))
TUNNEL = "com.bhramankaro.tunnel"
DB_PATH = "/api/v1/services/listings"   # public, reads the database, not cached by Cloudflare
LOCAL_API = "http://localhost:8080" + DB_PATH
PUBLIC = {"API": "https://api.bhramankaro.com" + DB_PATH, "website": "https://bhramankaro.com/"}

ALERT_AFTER = 2        # checks in a row
RESTART_AFTER = 3
RESTARTS_PER_HOUR = 3
RESTARTS_PER_RUN = 2
BOOT_GRACE = 6 * 60
DEPLOY_MAX = 45 * 60   # a deploy running longer than this no longer silences alerts
BACKUP_MAX_AGE = 26 * 3600
MIN_FREE = 0.10
FAILED_REFUNDS = ("select (select count(*) from bookings.booking_refunds where status='FAILED' and attempts>=3)"
                  " + (select count(*) from chefs.cancellation_refunds where status='FAILED' and attempts>=3)")
INFRA = ("zookeeper", "kafka", "elasticsearch")   # restarted before the services that need them

os.environ["PATH"] = ("/opt/homebrew/opt/postgresql@18/bin:/opt/homebrew/bin:/usr/local/bin:"
                      + str(HOME / ".orbstack/bin") + ":/usr/bin:/bin:/usr/sbin:/sbin")


def log(text):
    print(time.strftime("%F %T"), text, flush=True)


def sh(*cmd, timeout=20):
    """(succeeded, output); a missing program or a timeout counts as a failure."""
    try:
        r = subprocess.run(cmd, stdout=subprocess.PIPE, stderr=subprocess.DEVNULL, timeout=timeout, cwd=str(REPO))
        return r.returncode == 0, r.stdout.decode(errors="replace").strip()
    except (OSError, subprocess.TimeoutExpired):
        return False, ""


def http_ok(url):
    ok, code = sh("curl", "-s", "-L", "-m", "15", "-o", "/dev/null", "-w", "%{http_code}", url)
    return ok and code.startswith("2")


def internet_ok():
    for host in ("1.1.1.1", "8.8.8.8"):
        try:
            socket.create_connection((host, 443), timeout=5).close()
            return True
        except OSError:
            pass
    return False


def boot_time():
    m = re.search(r"sec = (\d+)", sh("sysctl", "-n", "kern.boottime")[1])
    return int(m.group(1)) if m else 0


def deploying():
    # Anchored at the program name, so a command that only mentions a deploy does not count.
    return sh("pgrep", "-f", r"^([^ ]*bash )?[^ ]*(deploy|switch)\.sh( |$)"
              r"|^[^ ]*docker(-compose)? (compose )?.*-f [^ ]*docker-compose[^ ]* (up|build|restart|down|stop)( |$)")[0]


def containers():
    """{service: (state, health)}, or None when Docker does not answer."""
    ok, out = sh("docker", "ps", "-a", "--filter", "label=com.docker.compose.project=" + PROJECT, "--format",
                 '{{.Label "com.docker.compose.service"}}|{{.State}}|{{.Status}}|{{.Names}}')
    if not ok:
        return None
    found = {}
    for line in out.splitlines():
        service, state, status, name = line.split("|", 3)
        health = next((h for h in ("unhealthy", "healthy", "starting") if h in status), "")
        found[service] = (state, health, name)
    return found


def expected_services():
    ok, out = sh("docker", "compose", "-f", "docker-compose.mac.yml", "config", "--services")
    return out.split() if ok else []


def check():
    """Returns (problems, unknown). problems: {key: (text, restart command or None)}.
    unknown: keys that can't be judged now, so an open problem on them stays open."""
    bad, unknown = {}, set()

    postgres = sh("pg_isready", "-q", "-h", "localhost")[0]
    if not postgres:
        bad["postgres"] = ("Postgres (the database) is down", None)
    if sh("redis-cli", "ping")[1] != "PONG":
        bad["redis"] = ("Redis (logins) is down", None)

    found = containers()
    if found is None:
        bad["docker"] = ("Docker (OrbStack) does not answer", None)
    else:
        for s in expected_services():
            if s not in found:
                bad["c:" + s] = (s + " has no container", None)
        for s, (state, health, name) in found.items():
            key = "c:" + s
            if state == "running" and health == "unhealthy":
                bad[key] = (s + " is running but not healthy", ("docker", "restart", name))
            elif state == "running" and health == "starting":
                unknown.add(key)
            elif state == "restarting":
                bad[key] = (s + " keeps crashing", None)
            elif state != "running":
                bad[key] = ("%s is not running (%s)" % (s, state), None)

    # A service that fails because something it needs is down is not helped by a restart.
    infra_bad = [i for i in INFRA if "c:" + i in bad or "c:" + i in unknown]
    if infra_bad or "postgres" in bad or "redis" in bad:
        for key, (text, action) in list(bad.items()):
            if key.startswith("c:") and not (key[2:] in INFRA and key[2:] == infra_bad[0]):
                bad[key] = (text, None)

    local = http_ok(LOCAL_API)
    if not local:
        bad["api"] = ("The API can't read listings from the database", None)
    if not internet_ok():
        bad["internet"] = ("This Mac has no internet", None)
        unknown.add("public")
    else:
        failed = [n for n, url in PUBLIC.items() if not http_ok(url)]
        if failed and (local or "website" in failed):
            tunnel_only = local and http_ok("http://localhost:3000/")
            action = ("launchctl", "kickstart", "-k", "gui/%d/%s" % (os.getuid(), TUNNEL)) if tunnel_only else None
            bad["public"] = ("Visitors can't open: " + ", ".join(failed), action)

    if postgres:   # refunds that failed 3 times need a person
        ok, out = sh("psql", "-d", "safar", "-Atc", FAILED_REFUNDS)
        if ok and out.isdigit() and int(out):
            bad["refunds"] = ("%s customer refund(s) failed 3 times, check Razorpay" % out, None)

    disk = shutil.disk_usage("/System/Volumes/Data")
    if disk.free / disk.total < MIN_FREE:
        bad["disk"] = ("Only %d GB of disk space left" % (disk.free / 1e9), None)
    dumps = [f.stat().st_mtime for f in BACKUPS.glob("safar-*.dump")]
    if not dumps:
        bad["backup"] = ("No database backup found", None)
    elif time.time() - max(dumps) > BACKUP_MAX_AGE:
        bad["backup"] = ("Last database backup is %d hours old" % ((time.time() - max(dumps)) / 3600), None)
    return bad, unknown


def step(state, bad, unknown, may_restart, now, run=sh):
    """Updates state and returns the message lines to send."""
    lines, open_, restarts = [], state.setdefault("open", {}), state.setdefault("restarts", {})
    for key in list(restarts):
        restarts[key] = [t for t in restarts[key] if now - t < 3600]
        if not restarts[key]:
            del restarts[key]

    for key in [k for k in open_ if k not in bad and k not in unknown]:
        p = open_.pop(key)
        if p.get("alerted"):
            n = p.get("restarted", 0)
            lines.append("✅ Working again: %s (after %d min%s)" % (
                p["text"], max(1, round((now - p["since"]) / 60)), ", restarted %d×" % n if n else ""))

    done = 0
    order = sorted(bad, key=lambda k: (INFRA.index(k[2:]) if k[2:] in INFRA else 9, k))
    for key in order:
        text, action = bad[key]
        p = open_.setdefault(key, {"since": now, "count": 0})
        p["count"] += 1
        if not p.get("alerted"):
            p["text"] = text
            if p["count"] >= ALERT_AFTER:
                p["alerted"] = True
                lines.append("🔴 " + text)
        if not action or not may_restart or p["count"] < RESTART_AFTER:
            continue
        used = restarts.setdefault(key, [])
        if len(used) >= RESTARTS_PER_HOUR:
            if not p.get("gave_up"):
                p["gave_up"] = True
                lines.append("⚠️ Restarted %d times in an hour and still broken, needs you: %s" % (len(used), text))
        elif done < RESTARTS_PER_RUN:
            done += 1
            used.append(now)
            p["restarted"] = p.get("restarted", 0) + 1
            ok, _ = run(*action, timeout=90)
            log("restart %s: %s" % (key, "ok" if ok else "FAILED"))
    return lines


def config():
    try:
        pairs = (l.split("=", 1) for l in CONFIG.read_text().splitlines() if "=" in l and not l.startswith("#"))
        return {k.strip(): v.strip() for k, v in pairs}
    except OSError:
        return {}


def telegram(token, method, **params):
    """Never lets the token reach a log: errors carry only their type."""
    try:
        data = urllib.parse.urlencode(params).encode()
        with urllib.request.urlopen("https://api.telegram.org/bot%s/%s" % (token, method), data, timeout=15) as r:
            return json.load(r).get("result")
    except Exception as e:
        log("Telegram %s failed: %s" % (method, type(e).__name__))
        return None


def deliver(state, lines):
    """Messages that can't be sent (no internet) are kept and sent later."""
    for line in lines:
        log(line)
    cfg = config()
    if not cfg.get("TELEGRAM_BOT_TOKEN") or not cfg.get("TELEGRAM_CHAT_ID"):
        return
    waiting = state.setdefault("unsent", [])
    if lines:
        waiting.append(time.strftime("BhramanKaro %d %b %H:%M\n") + "\n".join(lines))
    del waiting[:-20]
    while waiting and telegram(cfg["TELEGRAM_BOT_TOKEN"], "sendMessage",
                               chat_id=cfg["TELEGRAM_CHAT_ID"], text=waiting[0]):
        waiting.pop(0)


def setup():
    print("1. In Telegram open @BotFather, send /newbot and follow the steps.")
    print("2. Open your new bot and send it any message, for example: hi")
    token = getpass.getpass("3. Paste the bot token here (it stays hidden), then press Enter: ").strip()
    updates = telegram(token, "getUpdates")
    if updates is None:
        sys.exit("Telegram did not accept this token.")
    chats = {u["message"]["chat"]["id"]: u["message"]["chat"] for u in updates
             if u.get("message", {}).get("chat", {}).get("type") == "private"}
    for cid, chat in chats.items():
        name = " ".join(filter(None, (chat.get("first_name"), chat.get("last_name"), chat.get("username"))))
        if input("Send alerts to %s? [y/n] " % name).strip().lower() == "y":
            break
    else:
        sys.exit("No chat chosen. Send the bot a message first, then run this again.")
    CONFIG.parent.mkdir(parents=True, exist_ok=True)
    fd = os.open(str(CONFIG), os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o600)
    with os.fdopen(fd, "w") as f:
        f.write("TELEGRAM_BOT_TOKEN=%s\nTELEGRAM_CHAT_ID=%s\n" % (token, cid))
    os.chmod(str(CONFIG), 0o600)
    if telegram(token, "sendMessage", chat_id=cid, text="BhramanKaro alerts are connected."):
        print("Done: check Telegram for the test message.")


def main():
    STATE_DIR.mkdir(parents=True, exist_ok=True)
    lock = open(str(STATE_DIR / "lock"), "w")
    try:
        fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
    except OSError:
        return   # the previous check is still running
    path = STATE_DIR / "state.json"
    try:
        state = json.loads(path.read_text())
    except (OSError, ValueError):
        state = {}

    now, boot, lines = time.time(), boot_time(), []
    if state.get("boot") and abs(boot - state["boot"]) > 60:   # the clock can shift it slightly
        lines.append("ℹ️ The Mac restarted at " + time.strftime("%H:%M", time.localtime(boot)))
        state["open"] = {k: v for k, v in state.get("open", {}).items() if v.get("alerted")}
    state["boot"] = boot

    if deploying():
        state.setdefault("deploy_since", now)
    else:
        state.pop("deploy_since", None)
    busy = "deploy_since" in state
    quiet = now - boot < BOOT_GRACE or (busy and now - state["deploy_since"] < DEPLOY_MAX)
    if not quiet:
        bad, unknown = check()
        lines += step(state, bad, unknown, not busy and not deploying(), now)
    deliver(state, lines)

    tmp = path.with_suffix(".tmp")
    tmp.write_text(json.dumps(state, indent=1, ensure_ascii=False))
    tmp.replace(path)


if __name__ == "__main__":
    if "--setup" in sys.argv:
        setup()
    elif "--status" in sys.argv:
        problems, pending = check()
        for text, _ in problems.values():
            print("🔴", text)
        print("starting: " + ", ".join(sorted(pending)) if pending else "", end="\n" if pending else "")
        print("%d problem(s)%s" % (len(problems), ", deploy running" if deploying() else ""))
    else:
        main()
