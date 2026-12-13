"""Writes confirmed call cards into Zoho CRM: lead, fields, a note and a follow-up task."""
from __future__ import annotations

import time
from typing import Any

import requests

import config


class Zoho:
    def __init__(self, session: requests.Session | None = None):
        self.http = session or requests.Session()
        self._token: str | None = None
        self._token_expiry = 0.0
        self.base = f"{config.ZOHO_API_URL.rstrip('/')}/crm/{config.ZOHO_API_VERSION}"
        self.module = config.ZOHO_MODULE

    def _auth(self) -> dict[str, str]:
        if not self._token or time.time() > self._token_expiry - 60:
            r = self.http.post(f"{config.ZOHO_ACCOUNTS_URL.rstrip('/')}/oauth/v2/token", params={
                "refresh_token": config.ZOHO_REFRESH_TOKEN,
                "client_id": config.ZOHO_CLIENT_ID,
                "client_secret": config.ZOHO_CLIENT_SECRET,
                "grant_type": "refresh_token",
            }, timeout=30)
            r.raise_for_status()
            data = r.json()
            if "access_token" not in data:
                raise RuntimeError(f"Zoho login failed: {data}")
            self._token = data["access_token"]
            self._token_expiry = time.time() + int(data.get("expires_in", 3600))
        return {"Authorization": f"Zoho-oauthtoken {self._token}"}

    def find_by_phone(self, phone: str) -> dict | None:
        r = self.http.get(f"{self.base}/{self.module}/search", params={"phone": phone},
                          headers=self._auth(), timeout=30)
        if r.status_code == 204:
            return None
        r.raise_for_status()
        rows = r.json().get("data") or []
        return rows[0] if rows else None

    def create(self, fields: dict[str, Any]) -> str:
        r = self.http.post(f"{self.base}/{self.module}", json={"data": [fields]}, headers=self._auth(), timeout=30)
        r.raise_for_status()
        return r.json()["data"][0]["details"]["id"]

    def update(self, record_id: str, fields: dict[str, Any]) -> None:
        if not fields:
            return
        r = self.http.put(f"{self.base}/{self.module}/{record_id}", json={"data": [fields]},
                          headers=self._auth(), timeout=30)
        r.raise_for_status()

    def add_note(self, record_id: str, title: str, content: str) -> None:
        r = self.http.post(f"{self.base}/{self.module}/{record_id}/Notes",
                           json={"data": [{"Note_Title": title, "Note_Content": content}]},
                           headers=self._auth(), timeout=30)
        r.raise_for_status()

    def add_task(self, record_id: str, subject: str, due: str | None) -> None:
        task: dict[str, Any] = {"Subject": subject, "What_Id": record_id, "$se_module": self.module}
        if due:
            task["Due_Date"] = due
        r = self.http.post(f"{self.base}/Tasks", json={"data": [task]}, headers=self._auth(), timeout=30)
        r.raise_for_status()


def note_text(card: dict) -> str:
    c = card
    q = c.get("quote") or {}
    if q.get("total"):
        quote = f"Rs {q['total']:,} ({q['area_sqft']:.0f} sq ft x Rs {q['rate']}/sq ft, {q['note']})"
    elif q.get("total_range"):
        lo, hi = q["total_range"]
        quote = f"Rs {lo:,} - {hi:,} ({q['note']})"
    else:
        quote = q.get("note", "")
    parts = [
        c.get("summary", ""),
        f"Seriousness: {c['seriousness']['heat']} {c['seriousness']['score']} - " + "; ".join(c["seriousness"]["reasons"]),
        f"Product: {c['product_match'].get('series') or ''} {c['product_match'].get('finish') or ''} - {c['product_match'].get('reason') or ''}",
        f"Quote suggestion: {quote}",
        f"Next step: {c['next_step'].get('action') or ''} (due {c['next_step'].get('due') or 'not set'})",
        f"Next decision: {c['next_decision'].get('what') or ''} (by {c['next_decision'].get('by_when') or 'not set'})",
    ]
    nba = c.get("next_best_action") or {}
    if nba.get("action"):
        parts.append(f"Next best action ({nba.get('channel')}, {nba.get('when') or 'asap'}): {nba['action']}")
        if nba.get("say_this"):
            parts.append(f"Say this: {nba['say_this']}")
    if c.get("close_plan"):
        parts.append("Close plan: " + " > ".join(c["close_plan"]))
    if c.get("win_probability") is not None:
        parts.append(f"Win chance: {c['win_probability']}%" + (" | Risks: " + "; ".join(c["deal_risks"]) if c.get("deal_risks") else ""))
    if c.get("promises"):
        parts.append("Promises: " + "; ".join(f"{p['by']}: {p['what']} ({p['due'] or 'no date'})" for p in c["promises"]))
    if c.get("ask_next_call"):
        parts.append("Ask next call: " + "; ".join(c["ask_next_call"]))
    return "\n".join(p for p in parts if p.strip())


def sync_card(z: Zoho, client: dict, card: dict, kind: str) -> str:
    """Create or find the lead, update fields, add the note and the follow-up task. Returns the Zoho id."""
    record_id = client.get("zoho_id")
    if not record_id and client.get("phone"):
        found = z.find_by_phone(client["phone"])
        record_id = found["id"] if found else None
    if not record_id:
        name = (card["client"].get("name") or client.get("name") or client.get("phone") or "New lead").strip()
        record_id = z.create({"Last_Name": name, "Phone": client.get("phone"), "Lead_Source": "Phone call",
                              "City": card["client"].get("city") or None})
    fields: dict[str, Any] = {}
    if config.ZOHO_FIELD_STAGE:
        fields[config.ZOHO_FIELD_STAGE] = card.get("suggested_stage")
    if config.ZOHO_FIELD_SCORE:
        fields[config.ZOHO_FIELD_SCORE] = card["seriousness"]["score"]
    if config.ZOHO_FIELD_HEAT:
        fields[config.ZOHO_FIELD_HEAT] = card["seriousness"]["heat"].capitalize()
    if config.ZOHO_FIELD_NEXT_DECISION:
        fields[config.ZOHO_FIELD_NEXT_DECISION] = card["next_decision"].get("what")
    z.update(record_id, fields)
    title = {"call": "Call note", "voice_note": "WhatsApp call note", "wa_export": "WhatsApp chat note"}.get(kind, "Sales note")
    z.add_note(record_id, f"{title} (UrbanClay app)", note_text(card))
    if card["next_step"].get("action"):
        z.add_task(record_id, card["next_step"]["action"], card["next_step"].get("due"))
    return record_id
