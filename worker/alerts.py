"""Waiting-for-reply alerts with suggested replies, and promise-due alerts."""
from __future__ import annotations

import logging
from datetime import datetime, timedelta

import config
from analyze import build_reply_prompt, load_catalog

log = logging.getLogger("alerts")
OPEN = "in.(open,snoozed)"


def ts(value: str) -> datetime:
    return datetime.fromisoformat(value.replace("Z", "+00:00"))


def is_work_time(now: datetime) -> bool:
    local = now.astimezone(config.TZ)
    return local.weekday() in config.WORK_DAYS and config.WORK_START_HOUR <= local.hour < config.WORK_END_HOUR


def unanswered_messages(messages: list[dict], answers: list[dict], handled_at: datetime | None) -> list[dict]:
    """Incoming messages newer than the last reply, call, voice note or 'Handled' tap."""
    marks = [ts(a["occurred_at"]) for a in answers]
    if handled_at:
        marks.append(handled_at)
    last = max(marks) if marks else None
    return [m for m in messages if last is None or ts(m["occurred_at"]) > last]


def check_reply_alerts(db, llm, now: datetime) -> int:
    since = (now - timedelta(days=3)).isoformat()
    msgs = db.select("interactions", {"kind": "eq.wa_message", "direction": "eq.in",
                                      "client_id": "not.is.null", "occurred_at": f"gte.{since}",
                                      "order": "occurred_at.asc"})
    blocked = {c["id"] for c in db.select("clients", {"blocked": "eq.true", "select": "id"})}
    by_client: dict[str, list[dict]] = {}
    for m in msgs:
        if m["client_id"] not in blocked:
            by_client.setdefault(m["client_id"], []).append(m)

    changed = 0
    for client_id, client_msgs in by_client.items():
        answers = db.select("interactions", {"client_id": f"eq.{client_id}", "occurred_at": f"gte.{since}",
                                             "kind": "in.(wa_reply,call,voice_note)", "select": "occurred_at"})
        handled = db.select("alerts", {"client_id": f"eq.{client_id}", "status": "eq.handled",
                                       "kind": "in.(waiting_reply,overdue)", "order": "updated_at.desc"}, limit=1)
        handled_at = ts(handled[0]["updated_at"]) if handled else None
        pending = unanswered_messages(client_msgs, answers, handled_at)
        existing = db.select("alerts", {"client_id": f"eq.{client_id}", "kind": "in.(waiting_reply,overdue)",
                                        "status": OPEN})

        if not pending:
            for a in existing:   # answered: close the alert automatically
                db.update("alerts", {"id": f"eq.{a['id']}"}, {"status": "handled", "updated_at": now.isoformat()})
                changed += 1
            continue

        first = ts(pending[0]["occurred_at"])
        waited = (now - first).total_seconds() / 60
        if waited < config.REPLY_ALERT_MINUTES or not is_work_time(now):
            continue
        kind = "overdue" if waited >= config.OVERDUE_MINUTES else "waiting_reply"
        alert = existing[0] if existing else None
        if alert and alert["status"] == "snoozed" and alert.get("snoozed_until") and ts(alert["snoozed_until"]) > now:
            continue

        latest = ts(pending[-1]["occurred_at"])
        needs_reply = alert is None or not alert.get("suggested_reply") or latest > ts(alert["updated_at"])
        values = {"kind": kind, "status": "open", "waiting_since": first.isoformat(), "updated_at": now.isoformat()}
        if needs_reply:
            values.update(suggest_reply(db, llm, client_id, [m.get("body") or "" for m in pending[-5:]]))
        if alert:
            if needs_reply or alert["kind"] != kind or alert["status"] != "open":
                db.update("alerts", {"id": f"eq.{alert['id']}"}, values)
                changed += 1
        else:
            client = db.select("clients", {"id": f"eq.{client_id}", "select": "owner_id"})
            values.update({"client_id": client_id,
                           "salesperson_id": (client[0]["owner_id"] if client else None) or pending[-1]["salesperson_id"]})
            db.insert("alerts", values)
            changed += 1
    return changed


def suggest_reply(db, llm, client_id: str, messages: list[str]) -> dict:
    client = db.select("clients", {"id": f"eq.{client_id}"})[0]
    req = db.select("requirements", {"client_id": f"eq.{client_id}"})
    promises = db.select("promises", {"client_id": f"eq.{client_id}", "done": "eq.false"})
    system, user = build_reply_prompt(load_catalog(), client, (req[0]["profile"] if req else {}), messages, promises)
    try:
        out = llm.chat_json(system, user, model=config.LLM_REPLY_MODEL or None)
        return {"question": out.get("question_summary") or " / ".join(messages)[:300],
                "suggested_reply": out.get("reply") or None}
    except Exception as e:  # the alert still matters even if the AI is down
        log.warning("Suggested reply failed for %s: %s", client_id, e)
        return {"question": " / ".join(messages)[:300], "suggested_reply": None}


def check_promise_alerts(db, now: datetime) -> int:
    today = now.astimezone(config.TZ).date().isoformat()
    due = db.select("promises", {"by_party": "eq.us", "done": "eq.false", "due_date": f"lte.{today}"})
    by_client: dict[str, list[dict]] = {}
    for p in due:
        by_client.setdefault(p["client_id"], []).append(p)
    made = 0
    for client_id, items in by_client.items():
        existing = db.select("alerts", {"client_id": f"eq.{client_id}", "kind": "eq.promise_due",
                                        "status": "neq.handled"})
        handled_today = db.select("alerts", {"client_id": f"eq.{client_id}", "kind": "eq.promise_due",
                                             "status": "eq.handled", "updated_at": f"gte.{today}"}, limit=1)
        if existing or handled_today:
            continue
        client = db.select("clients", {"id": f"eq.{client_id}", "select": "owner_id"})
        db.insert("alerts", {"client_id": client_id, "kind": "promise_due",
                             "salesperson_id": client[0]["owner_id"] if client else None,
                             "question": "; ".join(p["what"] for p in items), "status": "open",
                             "updated_at": now.isoformat()})
        made += 1
    return made
