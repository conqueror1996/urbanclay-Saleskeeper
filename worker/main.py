"""UrbanClay office AI worker. Run: python main.py   (or double-click start_worker.bat on Windows)"""
from __future__ import annotations

import logging
import re

import requests
import sys
import time
from datetime import datetime

import config
from alerts import check_promise_alerts, check_reply_alerts
from backup import run_backup
from llm import LLM
from pipeline import apply_confirmed, cleanup_old_audio, process_interaction, purge_blocked
from status import write_report
from team_sync import sync as sync_team
from supa import Supabase
from stt import transcribe

logging.basicConfig(
    level=logging.INFO,
    format="%(asctime)s %(levelname)s %(name)s: %(message)s",
    handlers=[logging.StreamHandler(sys.stdout),
              logging.FileHandler(config.BASE_DIR / "worker.log", encoding="utf-8")],
)
log = logging.getLogger("worker")


def code_fingerprint() -> float:
    """Latest change time of the worker's code; when it changes, the worker restarts to load the update."""
    files = list(config.BASE_DIR.glob("*.py")) + [config.BASE_DIR / ".env"]
    return max(f.stat().st_mtime for f in files if f.exists())


def check_ai(llm: LLM) -> None:
    """Startup check: one tiny request, so the log shows whether the AI service answers."""
    import requests
    try:
        r = requests.post(f"{llm.base_url}/chat/completions", timeout=60,
                          headers={"Authorization": f"Bearer {llm.api_key}"},
                          json={"model": config.LLM_MODEL, "messages": [{"role": "user", "content": "Say OK"}]})
        if r.status_code < 400:
            log.info("AI check: %s is answering", config.LLM_MODEL)
            return
        log.warning("AI check: %s not available (error %s): %s", config.LLM_MODEL, r.status_code, r.text[:160])
        m = requests.get(f"{llm.base_url}/models", timeout=30, headers={"Authorization": f"Bearer {llm.api_key}"})
        if m.status_code < 400:
            ids = sorted(x.get("id", "") for x in m.json().get("data", []))
            log.info("AI check: models available on this account: %s", ", ".join(ids))
    except Exception as e:  # never stops the worker; the fallbacks still apply
        log.warning("AI check failed: %s", str(e)[:200])


def check_setup() -> None:
    missing = [label for n, label in (("SUPABASE_URL", "SUPABASE_URL"), ("SUPABASE_SERVICE_KEY", "SUPABASE_SECRET_KEY"))
               if not getattr(config, n)]
    if missing:
        sys.exit(f"Missing in worker/.env: {', '.join(missing)}. See README step 4.")


def cloud_is_active(db) -> bool:
    """True when the Supabase cloud AI ran in the last 3 minutes with its AI key set.
    Then this Mac stays in standby so a call is never handled twice."""
    if (config.env("WORKER_MODE", "auto") or "auto").lower() == "on":
        return False
    try:
        rows = db.select("health", {"name": "eq.cloud_ai"}, limit=1)
    except Exception:
        return False
    if not rows or not rows[0].get("ai_ready") or not rows[0].get("last_run"):
        return False
    try:   # works on older Python too (any number of second decimals)
        stamp = re.sub(r"\.\d+", "", rows[0]["last_run"].replace("Z", "+00:00").replace(" ", "T"))
        stamp = re.sub(r"([+-]\d\d)$", r"\1:00", stamp)
        last = datetime.fromisoformat(stamp)
    except ValueError:
        return False
    return (datetime.now(last.tzinfo) - last).total_seconds() < 180


def main() -> None:
    check_setup()
    db, llm = Supabase(), LLM()
    zoho_client = None
    if config.ZOHO_ENABLED:
        from zoho import Zoho
        zoho_client = Zoho()
    log.info("UrbanClay worker started. AI model: %s. Speech-to-text: %s. Zoho: %s",
             config.LLM_MODEL, config.STT_ENGINE, "on" if zoho_client else "off")
    check_ai(llm)
    from analyze import RATES_FILE, load_catalog, write_rates_template
    if not RATES_FILE.exists():
        write_rates_template(load_catalog())
        log.info("Created a blank rate card: %s", RATES_FILE)

    started_code = code_fingerprint()
    last_alert_check = 0.0
    last_status = 0.0
    last_backup_day = None
    cloud, last_cloud_check = False, 0.0
    while True:
        jobs: list = []
        try:
            if time.time() - last_cloud_check > 60:
                now_cloud = cloud_is_active(db)
                if now_cloud != cloud:
                    log.info("Cloud AI is %s: this Mac is now %s", "running" if now_cloud else "not running",
                             "on standby" if now_cloud else "handling calls")
                cloud, last_cloud_check = now_cloud, time.time()
            jobs = [] if cloud else db.select("interactions", {"status": "in.(new,uploaded)", "order": "created_at.asc"}, limit=5)
            for it in jobs:
                try:
                    process_interaction(db, llm, transcribe, it)
                    log.info("Processed %s %s", it["kind"], it["id"])
                except Exception as e:
                    log.exception("Failed %s", it["id"])
                    db.update("interactions", {"id": f"eq.{it['id']}"}, {"status": "failed", "error": str(e)[:500]})

            try:
                n = 0 if cloud else apply_confirmed(db, zoho_client)
                if n:
                    log.info("Applied %d confirmed call card(s)", n)
            except Exception:
                log.exception("Applying confirmed cards failed (will retry)")

            now = datetime.now(config.TZ)
            if time.time() - last_alert_check > 60:
                try:
                    sync_team(db)
                except Exception:
                    log.warning("Could not apply team.txt")
                if not cloud:
                    purged = purge_blocked(db)
                    if purged:
                        log.info("Deleted %d message(s) from people marked 'Not a client'", purged)
                    check_reply_alerts(db, llm, now)
                    check_promise_alerts(db, now)
                last_alert_check = time.time()

            if time.time() - last_status > 300:
                try:
                    write_report(db)
                except Exception:
                    log.warning("Could not write status.txt")
                last_status = time.time()

            if now.hour >= config.BACKUP_HOUR and last_backup_day != now.date():
                log.info("Backup saved to %s", run_backup(db, now))
                log.info("Removed %d old recordings", cleanup_old_audio(now.date()))
                last_backup_day = now.date()
        except KeyboardInterrupt:
            raise
        except requests.exceptions.ConnectionError as e:
            log.warning("No connection to the database right now (%s); retrying", e.__class__.__name__)
        except Exception:
            log.exception("Loop error; retrying shortly")
        if code_fingerprint() != started_code:
            log.info("Code updated: restarting to load the new version")
            sys.exit(0)   # the Mac/Windows starter brings it straight back up
        time.sleep(config.POLL_SECONDS if not jobs else 1)


if __name__ == "__main__":
    try:
        main()
    except KeyboardInterrupt:
        log.info("Stopped")
