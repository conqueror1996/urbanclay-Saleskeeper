"""Processes new interactions: match the client, transcribe, analyse, save the sales note."""
from __future__ import annotations

import logging
from datetime import date, datetime
from pathlib import Path

import config
from analyze import build_card_prompt, load_catalog, merge_profile, normalize_card
from phone import normalize

log = logging.getLogger("pipeline")


def now_iso() -> str:
    return datetime.now(config.TZ).isoformat()


def get_or_create_client(db, it: dict) -> dict:
    if it.get("client_id"):
        rows = db.select("clients", {"id": f"eq.{it['client_id']}"})
        if rows:
            return rows[0]
    phone = normalize(it.get("phone"))
    if phone:
        rows = db.select("clients", {"phone": f"eq.{phone}"})
        if rows:
            client = rows[0]
            if not client.get("name") and it.get("contact_name"):
                db.update("clients", {"id": f"eq.{client['id']}"}, {"name": it["contact_name"]})
                client["name"] = it["contact_name"]
            return client
    elif it.get("contact_name"):
        # No number known (e.g. a WhatsApp contact saved by name only): match by name for this salesperson
        rows = db.select("clients", {"name": f"eq.{it['contact_name']}", "owner_id": f"eq.{it['salesperson_id']}"})
        if rows:
            return rows[0]
    created = db.insert("clients", {"phone": phone, "name": it.get("contact_name"),
                                    "owner_id": it["salesperson_id"]})
    return created[0]


def archive_path(it: dict, client: dict) -> Path:
    when = datetime.fromisoformat(it["occurred_at"].replace("Z", "+00:00")).astimezone(config.TZ)
    ext = Path(it.get("audio_path") or "audio.m4a").suffix or ".m4a"
    name = f"{when:%Y-%m-%d_%H%M}_{client.get('phone') or 'unknown'}_{it['id'][:8]}{ext}"
    return config.ARCHIVE_DIR / f"{when:%Y}" / f"{when:%m}" / name


def client_context(db, client_id: str) -> tuple[dict | None, list[dict], list[dict]]:
    req = db.select("requirements", {"client_id": f"eq.{client_id}"})
    history = db.select("call_cards", {"client_id": f"eq.{client_id}", "select": "summary,created_at",
                                       "order": "created_at.desc"}, limit=5)
    promises = db.select("promises", {"client_id": f"eq.{client_id}", "done": "eq.false"})
    return (req[0] if req else None), history, promises


def save_card(db, it: dict, client: dict, card: dict, requirement: dict | None) -> dict:
    row = db.insert("call_cards", {
        "interaction_id": it["id"], "client_id": client["id"], "salesperson_id": it["salesperson_id"],
        "card": card, "summary": card["summary"], "heat": card["seriousness"]["heat"],
        "score": card["seriousness"]["score"],
        "next_action": card["next_best_action"].get("action") or card["next_step"].get("action"),
        "next_action_due": card["next_best_action"].get("when") or card["next_step"].get("due"), "suggested_stage": card["suggested_stage"],
    }, upsert_on="interaction_id")[0]

    db.insert("requirements", {
        "client_id": client["id"],
        "profile": merge_profile((requirement or {}).get("profile", {}), card),
        "ask_next": card["ask_next_call"], "updated_at": now_iso(),
    }, upsert_on="client_id")

    if card["promises"]:
        db.insert("promises", [{"client_id": client["id"], "by_party": p["by"], "what": p["what"],
                                "due_date": p["due"], "source_interaction": it["id"]} for p in card["promises"]])

    updates = {"heat": card["seriousness"]["heat"], "lead_score": card["seriousness"]["score"],
               "last_contact_at": it["occurred_at"], "updated_at": now_iso()}
    for field, value in (("name", card["client"].get("name")), ("client_type", card["client"].get("role")),
                         ("city", card["client"].get("city"))):
        if value and value != "unknown" and not client.get(field):
            updates[field] = value
    db.update("clients", {"id": f"eq.{client['id']}"}, updates)
    return row


def analyse(db, llm, it: dict, client: dict, text: str, kind: str) -> dict:
    cat = load_catalog()
    requirement, history, promises = client_context(db, client["id"])
    system, user = build_card_prompt(cat, text, kind, client, requirement, history, promises,
                                     datetime.now(config.TZ).date())
    raw = llm.chat_json(system, user)
    card = normalize_card(raw, cat, client.get("stage") or "Enquiry")
    save_card(db, it, client, card, requirement)
    return card


def process_interaction(db, llm, transcribe, it: dict) -> None:
    db.update("interactions", {"id": f"eq.{it['id']}"}, {"status": "processing"})
    client = get_or_create_client(db, it)
    if client.get("blocked"):
        # Marked "Not a client" (family, friends, personal): keep nothing, not even the audio
        if it.get("audio_path"):
            db.delete_object("inbox", it["audio_path"])
        db.delete("interactions", {"id": f"eq.{it['id']}"})
        return
    patch: dict = {"client_id": client["id"]}
    kind = it["kind"]

    if kind in ("call", "voice_note"):
        if not it.get("audio_path"):
            raise ValueError("No audio uploaded")
        dest = archive_path(it, client)
        dest.parent.mkdir(parents=True, exist_ok=True)
        dest.write_bytes(db.download("inbox", it["audio_path"]))
        text = transcribe(dest)
        if not text.strip():
            raise ValueError("No speech found in the recording")
        patch["transcript"] = text
        analyse(db, llm, it, client, text, kind)
        db.delete_object("inbox", it["audio_path"])   # archived on this PC; free cloud space
        patch["audio_path"] = None
        patch["status"] = "ready"
    elif kind == "wa_export":
        analyse(db, llm, it, client, it.get("body") or "", kind)
        patch["status"] = "ready"
    else:
        # wa_message / wa_reply: stored for history; reply alerts are handled in alerts.py
        db.update("clients", {"id": f"eq.{client['id']}"}, {"last_contact_at": it["occurred_at"]})
        patch["status"] = "done"

    db.update("interactions", {"id": f"eq.{it['id']}"}, patch)


def apply_confirmed(db, zoho_client) -> int:
    """When a salesperson confirms a card: apply the stage, and write it to Zoho if enabled."""
    cards = db.select("call_cards", {"confirmed": "eq.true", "zoho_synced_at": "is.null"}, limit=20)
    for c in cards:
        client = db.select("clients", {"id": f"eq.{c['client_id']}"})[0]
        updates = {"stage": c["suggested_stage"] or client["stage"], "updated_at": now_iso()}
        if zoho_client is not None:
            from zoho import sync_card
            kind = db.select("interactions", {"id": f"eq.{c['interaction_id']}", "select": "kind"})
            updates["zoho_id"] = sync_card(zoho_client, client, c["card"], kind[0]["kind"] if kind else "call")
        db.update("clients", {"id": f"eq.{client['id']}"}, updates)
        db.update("call_cards", {"id": f"eq.{c['id']}"}, {"zoho_synced_at": now_iso()})
    return len(cards)


def purge_blocked(db) -> int:
    """Delete WhatsApp messages and close alerts for anyone marked "Not a client"."""
    blocked = db.select("clients", {"blocked": "eq.true", "select": "id"})
    if not blocked:
        return 0
    ids = ",".join(c["id"] for c in blocked)
    msgs = db.select("interactions", {"client_id": f"in.({ids})", "kind": "in.(wa_message,wa_reply)", "select": "id"})
    if msgs:
        db.delete("interactions", {"client_id": f"in.({ids})", "kind": "in.(wa_message,wa_reply)"})
    db.update("alerts", {"client_id": f"in.({ids})", "status": "neq.handled"},
              {"status": "handled", "updated_at": now_iso()})
    return len(msgs)


def cleanup_old_audio(today: date | None = None) -> int:
    """Delete archived audio older than AUDIO_KEEP_DAYS on this PC. Transcripts and notes are kept."""
    today = today or datetime.now(config.TZ).date()
    removed = 0
    if not config.ARCHIVE_DIR.exists():
        return 0
    for f in config.ARCHIVE_DIR.rglob("*"):
        if f.is_file():
            try:
                day = date.fromisoformat(f.name[:10])
            except ValueError:
                continue
            if (today - day).days > config.AUDIO_KEEP_DAYS:
                f.unlink()
                removed += 1
    return removed
