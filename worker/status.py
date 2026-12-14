"""Writes status.txt next to the worker: a plain-language health report, refreshed every few minutes."""
from __future__ import annotations

from collections import Counter
from datetime import datetime

import config


def build_report(db, now: datetime | None = None) -> str:
    now = now or datetime.now(config.TZ)
    lines = [f"UrbanClay office AI status - {now:%d %b %Y %H:%M}", ""]

    def section(title, fn):
        try:
            lines.extend([title] + [f"  {x}" for x in fn()] + [""])
        except Exception as e:  # one failing part must not hide the rest
            lines.extend([title, f"  could not check: {str(e)[:150]}", ""])

    def users():
        out = []
        team = {t["id"]: t for t in db.select("team")}
        for u in db.auth_users():
            t = team.get(u["id"])
            last = u.get("last_sign_in_at") or "never signed in"
            out.append(f"{u.get('email')}: {'linked as ' + t['role'] if t else 'NOT linked to team'}; last sign-in {str(last)[:16]}")
        return out or ["no logins created yet"]

    def interactions():
        rows = db.select_all("interactions", {"select": "kind,status,created_at,error"})
        if not rows:
            return ["nothing received from any phone yet"]
        c = Counter(f"{r['kind']} / {r['status']}" for r in rows)
        out = [f"{k}: {v}" for k, v in sorted(c.items())]
        out.append(f"latest arrived: {max(r['created_at'] for r in rows)[:16]}")
        out += [f"FAILED {r['kind']}: {(r.get('error') or '')[:140]}" for r in rows if r["status"] == "failed"][-5:]
        return out

    def counts():
        out = []
        for t in ("clients", "call_cards", "promises"):
            out.append(f"{t}: {len(db.select_all(t, {'select': 'id'}))}")
        open_alerts = db.select_all("alerts", {"select": "id", "status": "eq.open"})
        out.append(f"open alerts: {len(open_alerts)}")
        return out

    def inbox():
        files = []
        for folder in db.list_objects("inbox"):
            files += db.list_objects("inbox", folder["name"]) if folder.get("id") is None else [folder]
        return [f"recordings waiting in cloud inbox: {len(files)}"]

    section("LOGINS", users)
    section("RECEIVED FROM PHONES (kind / status)", interactions)
    section("TOTALS", counts)
    section("CLOUD INBOX", inbox)
    return "\n".join(lines)


def write_report(db) -> None:
    (config.BASE_DIR / "status.txt").write_text(build_report(db), encoding="utf-8")
