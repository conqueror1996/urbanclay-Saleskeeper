"""End-to-end tests with an in-memory database and a fake AI. Run: python -m pytest -q  (from worker/)"""
import json
import sys
import tempfile
import uuid
from datetime import datetime, timedelta
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

import config  # noqa: E402

config.ARCHIVE_DIR = Path(tempfile.mkdtemp()) / "archive"
config.BACKUP_DIR = Path(tempfile.mkdtemp()) / "backups"

import alerts  # noqa: E402
import pipeline  # noqa: E402
from analyze import compute_quote, load_catalog, normalize_card  # noqa: E402
from backup import run_backup  # noqa: E402
from llm import parse_json  # noqa: E402
from phone import normalize  # noqa: E402
from zoho import note_text  # noqa: E402

IST = config.TZ


# ---------------- fakes ----------------
class FakeDB:
    def __init__(self):
        self.t = {k: [] for k in ["team", "clients", "interactions", "call_cards", "requirements", "promises", "alerts"]}
        self.files = {}

    @staticmethod
    def _cmp(v, op, arg):
        if op == "eq":
            return str(v).lower() == arg.lower() if isinstance(v, bool) else str(v) == arg
        if op == "neq":
            return str(v) != arg
        if op == "is":
            return v is None if arg == "null" else False
        if op == "in":
            return str(v) in arg.strip("()").split(",")
        if op in ("gte", "lte"):
            if v is None:
                return False
            a, b = str(v), arg
            return a >= b if op == "gte" else a[:len(b)] <= b
        raise ValueError(op)

    def _match(self, row, params):
        for k, cond in (params or {}).items():
            if k in ("select", "order", "on_conflict"):
                continue
            neg = cond.startswith("not.")
            if neg:
                cond = cond[4:]
            op, arg = cond.split(".", 1)
            ok = self._cmp(row.get(k), op, arg)
            if ok == neg:
                return False
        return True

    def select(self, table, params=None, limit=None, offset=None):
        rows = [r for r in self.t[table] if self._match(r, params)]
        order = (params or {}).get("order")
        if order:
            col, direction = order.split(".")
            rows.sort(key=lambda r: str(r.get(col) or ""), reverse=direction == "desc")
        rows = rows[offset or 0:]
        return [dict(r) for r in (rows[:limit] if limit else rows)]

    def select_all(self, table, params=None, page=1000):
        return self.select(table, params)

    def insert(self, table, rows, upsert_on=None):
        out = []
        for row in rows if isinstance(rows, list) else [rows]:
            row = json.loads(json.dumps(row, default=str))
            if upsert_on:
                existing = [r for r in self.t[table] if r.get(upsert_on) == row.get(upsert_on)]
                if existing:
                    existing[0].update(row)
                    out.append(dict(existing[0]))
                    continue
            row.setdefault("id", str(uuid.uuid4()))
            now = datetime.now(IST).isoformat()
            row.setdefault("created_at", now)
            row.setdefault("updated_at", now)
            if table == "clients":
                row.setdefault("stage", "Enquiry")
            if table == "call_cards":
                row.setdefault("confirmed", False)
                row.setdefault("zoho_synced_at", None)
            if table == "promises":
                row.setdefault("done", False)
            self.t[table].append(row)
            out.append(dict(row))
        return out

    def update(self, table, filters, values):
        values = json.loads(json.dumps(values, default=str))
        hit = [r for r in self.t[table] if self._match(r, filters)]
        for r in hit:
            r.update(values)
        return hit

    def delete(self, table, filters):
        self.t[table] = [r for r in self.t[table] if not self._match(r, filters)]

    def download(self, bucket, path):
        return self.files[(bucket, path)]

    def delete_object(self, bucket, path):
        self.files.pop((bucket, path), None)


TODAY = datetime.now(IST).date()

CARD_REPLY = {
    "client": {"name": "Meera Joshi", "role": "architect", "city": "Pune"},
    "project": {"building_type": "villa", "surfaces": ["facade", "columns"]},
    "site": {"area_sqft": "600 sq ft", "curves": "2 round columns"},
    "design_intent": {"look": "warm red-yellow exposed brick"},
    "commercial": {"budget": "4-5 lakh", "timeline": "before March", "decision_maker": "true"},
    "questions": [{"q": "Do you install?", "answered": False}],
    "objections": [],
    "promises": [{"by": "us", "what": "Courier 2 samples", "due": TODAY.isoformat()},
                 {"by": "client", "what": "Send elevation drawing", "due": None}],
    "product_match": {"category": "Flexible brick tiles", "series": "Flexible Brick Tile",
                      "finish": "Crimson Yellow", "reason": "Bends around the round columns"},
    "next_step": {"action": "Courier samples", "owner": "us", "due": "kal"},
    "next_decision": {"what": "Pick finish after samples", "by_when": "2026-12-18"},
    "seriousness": {"heat": "HOT", "score": "82", "reasons": ["budget known", "decision-maker"]},
    "suggested_stage": "Samples",
    "summary": "Villa facade in Pune with round columns; wants warm brick look before March.",
    "ask_next_call": ["Installer: own or ours?", "Column diameter"],
    "next_best_action": {"action": "Courier Crimson Yellow and MultiYellow samples today", "channel": "WhatsApp",
                         "when": TODAY.isoformat(), "say_this": "Ma'am, dono samples aaj nikal rahe hain.",
                         "why": "She is choosing between two warm finishes"},
    "close_plan": ["Samples delivered", "Finish chosen", "Site measure", "Quote", "Advance"],
    "deal_risks": ["Comparing with stone cladding"],
    "win_probability": "70",
}


class FakeLLM:
    def __init__(self):
        self.calls = []

    def chat_json(self, system, user, model=None):
        self.calls.append(user)
        self.models = getattr(self, "models", []) + [model]
        if "Unanswered messages" in user:
            return {"question_summary": "Asked about installation", "reply": "Ji ma'am, kal 11 baje call karta hoon."}
        return json.loads(json.dumps(CARD_REPLY))


def setup_db():
    db = FakeDB()
    db.insert("team", {"id": "sp1", "name": "Rahul", "role": "sales"})
    return db


# ---------------- tests ----------------
def test_phone_normalize():
    assert normalize("+91 98200 12345") == "9820012345"
    assert normalize("098200-12345") == "9820012345"
    assert normalize(None) is None


def test_parse_json_with_fences():
    assert parse_json('Sure!\n```json\n{"a": 1}\n```') == {"a": 1}
    assert parse_json('Here: {"b": 2} done') == {"b": 2}


def test_normalize_card_fixes_types_and_dates():
    card = normalize_card(CARD_REPLY, load_catalog(), "Rates")
    assert card["site"]["area_sqft"] == 600.0
    assert card["commercial"]["decision_maker"] is True
    assert card["seriousness"] == {"heat": "hot", "score": 82, "reasons": ["budget known", "decision-maker"],
                                   "changes_since_last": None}
    assert card["next_step"]["due"] is None            # "kal" is not a date: left empty, never guessed
    assert card["next_decision"]["by_when"] == "2026-12-18"
    assert card["suggested_stage"] == "Samples"
    bad = normalize_card({"suggested_stage": "Party", "seriousness": {"score": "abc"}}, load_catalog(), "Rates")
    assert bad["suggested_stage"] == "Rates" and bad["seriousness"]["heat"] == "cold"


def test_next_best_action_is_normalised_and_saved():
    card = normalize_card(CARD_REPLY, load_catalog())
    nba = card["next_best_action"]
    assert nba["channel"] == "whatsapp" and nba["when"] == TODAY.isoformat() and "samples" in nba["action"]
    assert card["win_probability"] == 70 and len(card["close_plan"]) == 5 and card["deal_risks"]
    # missing next_best_action falls back to the plain next step; junk channel becomes "call"
    bare = dict(CARD_REPLY, next_best_action={"channel": "pigeon"}, win_probability="lots")
    c2 = normalize_card(bare, load_catalog())
    assert c2["next_best_action"]["action"] == "Courier samples" and c2["next_best_action"]["channel"] == "call"
    assert c2["win_probability"] is None
    assert "Next best action" in note_text(card) and "Close plan" in note_text(card)


def test_prompt_contains_playbook():
    from analyze import build_card_prompt
    system, _ = build_card_prompt(load_catalog(), "hello", "call", {"stage": "Samples"}, None, [], [], TODAY)
    assert "sales playbook" in system and "call 2 days after delivery" in system and "next_best_action" in system


def test_quote_uses_rate_card_then_website_range():
    cat = load_catalog()
    card = normalize_card(CARD_REPLY, cat)
    assert card["quote"]["total_range"] == [600 * 85, 600 * 150]
    assert "Indicative" in card["quote"]["note"]
    cat2 = json.loads(json.dumps(cat))
    cat2["categories"][1]["series"][0]["rate_per_sqft"] = 120
    q = compute_quote(card, cat2)
    assert q["total"] == 72000 and q["rate"] == 120


def test_call_end_to_end():
    db, llm = setup_db(), FakeLLM()
    db.files[("inbox", "sp1/abc.m4a")] = b"fake-audio"
    it = db.insert("interactions", {"salesperson_id": "sp1", "kind": "call", "direction": "in",
                                    "phone": "+91 98200 12345", "contact_name": "Meera",
                                    "audio_path": "sp1/abc.m4a", "status": "uploaded",
                                    "occurred_at": datetime.now(IST).isoformat()})[0]
    pipeline.process_interaction(db, llm, lambda p: "[00:01] Namaste, facade ke liye flexible tile chahiye", it)

    i = db.t["interactions"][0]
    assert i["status"] == "ready" and i["audio_path"] is None and "flexible" in i["transcript"]
    assert ("inbox", "sp1/abc.m4a") not in db.files                      # removed from cloud
    assert any(config.ARCHIVE_DIR.rglob("*9820012345*"))               # archived on the PC
    client = db.t["clients"][0]
    assert client["phone"] == "9820012345" and client["owner_id"] == "sp1"
    assert client["heat"] == "hot" and client["lead_score"] == 82 and client["city"] == "Pune"
    card = db.t["call_cards"][0]
    assert card["suggested_stage"] == "Samples" and card["confirmed"] is False
    assert card["next_action"].startswith("Courier Crimson Yellow") and card["next_action_due"] == TODAY.isoformat()
    assert len(db.t["promises"]) == 2
    assert db.t["requirements"][0]["ask_next"] == ["Installer: own or ours?", "Column diameter"]
    assert db.t["requirements"][0]["profile"]["site"]["area_sqft"] == 600.0

    # Stage changes only after the salesperson confirms
    assert client["stage"] == "Enquiry"
    db.update("call_cards", {"id": f"eq.{card['id']}"}, {"confirmed": True})
    assert pipeline.apply_confirmed(db, None) == 1
    assert db.t["clients"][0]["stage"] == "Samples"
    assert pipeline.apply_confirmed(db, None) == 0                      # not applied twice

    # Second call for the same number reuses the client and sends the earlier note as history
    it2 = db.insert("interactions", {"salesperson_id": "sp1", "kind": "voice_note", "phone": "9820012345",
                                     "audio_path": "sp1/v.m4a", "status": "uploaded",
                                     "occurred_at": datetime.now(IST).isoformat()})[0]
    db.files[("inbox", "sp1/v.m4a")] = b"x"
    pipeline.process_interaction(db, llm, lambda p: "voice note text", it2)
    assert len(db.t["clients"]) == 1
    assert "Villa facade in Pune" in llm.calls[-1]


def test_whatsapp_message_without_number_matches_by_name():
    db, llm = setup_db(), FakeLLM()
    for _ in range(2):
        it = db.insert("interactions", {"salesperson_id": "sp1", "kind": "wa_message", "direction": "in",
                                        "contact_name": "Vikram Shah", "body": "Rate card bhej do",
                                        "status": "new", "occurred_at": datetime.now(IST).isoformat()})[0]
        pipeline.process_interaction(db, llm, None, it)
    assert len(db.t["clients"]) == 1
    assert all(i["status"] == "done" and i["client_id"] for i in db.t["interactions"])


def test_not_a_client_keeps_nothing_and_purges_history():
    db, llm = setup_db(), FakeLLM()
    friend = db.insert("clients", {"phone": "9000000001", "name": "Cousin", "owner_id": "sp1"})[0]
    old = db.insert("interactions", {"client_id": friend["id"], "salesperson_id": "sp1", "kind": "wa_message",
                                     "direction": "in", "body": "Dinner tonight?", "status": "done",
                                     "occurred_at": datetime.now(IST).isoformat()})[0]
    db.insert("alerts", {"client_id": friend["id"], "salesperson_id": "sp1", "kind": "waiting_reply", "status": "open"})

    db.update("clients", {"id": f"eq.{friend['id']}"}, {"blocked": True})   # salesperson taps "Not a client"
    assert pipeline.purge_blocked(db) == 1
    assert not [i for i in db.t["interactions"] if i["id"] == old["id"]]
    assert db.t["alerts"][0]["status"] == "handled"

    # New message and a call from the same person: nothing kept, audio removed from the cloud
    db.files[("inbox", "sp1/c.m4a")] = b"x"
    for row in ({"kind": "wa_message", "body": "Call me", "status": "new"},
                {"kind": "call", "audio_path": "sp1/c.m4a", "status": "uploaded"}):
        it = db.insert("interactions", {"salesperson_id": "sp1", "direction": "in", "phone": "9000000001",
                                        "occurred_at": datetime.now(IST).isoformat(), **row})[0]
        pipeline.process_interaction(db, llm, lambda p: "should not run", it)
    assert db.t["interactions"] == [] and db.files == {} and db.t["call_cards"] == []


def test_blocked_client_never_alerts():
    db, llm = setup_db(), FakeLLM()
    c = db.insert("clients", {"phone": "9000000002", "owner_id": "sp1", "blocked": True})[0]
    now = datetime(2026, 12, 14, 15, 0, tzinfo=IST)
    db.insert("interactions", {"client_id": c["id"], "salesperson_id": "sp1", "kind": "wa_message", "direction": "in",
                               "body": "hi", "status": "done", "occurred_at": (now - timedelta(hours=1)).isoformat()})
    assert alerts.check_reply_alerts(db, llm, now) == 0 and db.t["alerts"] == []


def test_reply_alerts_lifecycle():
    db, llm = setup_db(), FakeLLM()
    client = db.insert("clients", {"phone": "9820012345", "name": "Meera", "owner_id": "sp1"})[0]
    work_now = datetime(2026, 12, 14, 15, 0, tzinfo=IST)          # Monday 3 pm
    msg_time = work_now - timedelta(minutes=40)
    db.insert("interactions", {"client_id": client["id"], "salesperson_id": "sp1", "kind": "wa_message",
                               "direction": "in", "body": "Installation aap log karte ho?",
                               "occurred_at": msg_time.isoformat(), "status": "done"})

    assert alerts.check_reply_alerts(db, llm, work_now - timedelta(minutes=20)) == 0   # only 20 min: no alert
    assert alerts.check_reply_alerts(db, llm, work_now) == 1
    a = db.t["alerts"][0]
    assert a["kind"] == "waiting_reply" and a["status"] == "open"
    assert a["suggested_reply"].startswith("Ji ma'am") and a["salesperson_id"] == "sp1"

    later = work_now + timedelta(minutes=90)                          # 130 min waiting -> overdue
    alerts.check_reply_alerts(db, llm, later)
    assert len(db.t["alerts"]) == 1 and db.t["alerts"][0]["kind"] == "overdue"

    db.insert("interactions", {"client_id": client["id"], "salesperson_id": "sp1", "kind": "wa_reply",
                               "direction": "out", "body": "Ji", "status": "done",
                               "occurred_at": (later + timedelta(minutes=1)).isoformat()})
    alerts.check_reply_alerts(db, llm, later + timedelta(minutes=2))
    assert db.t["alerts"][0]["status"] == "handled"                   # closed automatically after reply


def test_no_alert_outside_work_hours():
    db, llm = setup_db(), FakeLLM()
    client = db.insert("clients", {"phone": "1", "owner_id": "sp1"})[0]
    night = datetime(2026, 12, 14, 23, 0, tzinfo=IST)
    db.insert("interactions", {"client_id": client["id"], "salesperson_id": "sp1", "kind": "wa_message",
                               "direction": "in", "body": "rate?", "status": "done",
                               "occurred_at": (night - timedelta(hours=1)).isoformat()})
    assert alerts.check_reply_alerts(db, llm, night) == 0


def test_promise_due_alert_once():
    db = setup_db()
    client = db.insert("clients", {"phone": "2", "owner_id": "sp1"})[0]
    db.insert("promises", {"client_id": client["id"], "by_party": "us", "what": "Send rate card",
                           "due_date": TODAY.isoformat()})
    now = datetime.now(IST)
    assert alerts.check_promise_alerts(db, now) == 1
    assert alerts.check_promise_alerts(db, now) == 0
    assert db.t["alerts"][0]["question"] == "Send rate card"


def test_zoho_note_and_backup():
    card = normalize_card(CARD_REPLY, load_catalog())
    text = note_text(card)
    assert "hot 82" in text and "Flexible Brick Tile" in text and "Indicative" in text
    db = setup_db()
    folder = Path(run_backup(db))
    assert (folder / "team.json").exists()


# ---------------- Groq fallback ----------------
class _Resp:
    def __init__(self, code, body, headers=None):
        self.status_code, self._body, self.headers = code, body, headers or {}
        self.text = json.dumps(body)

    def json(self):
        return self._body


class _Session:
    """Pretends to be Groq: the 70B model has used its free daily limit; the 8B model works."""
    def __init__(self):
        self.models = []

    def post(self, url, json=None, headers=None, timeout=None):
        self.models.append((url, json["model"]))
        if json["model"] == "llama-3.3-70b-versatile":
            return _Resp(429, {"error": {"message": "Rate limit reached on tokens per day (TPD)"}})
        return _Resp(200, {"choices": [{"message": {"content": '{"ok": true}'}}]})


def test_free_limit_falls_back_to_next_model(monkeypatch):
    import llm as llm_mod
    monkeypatch.setattr(config, "LLM_FALLBACK_MODEL", "llama-3.1-8b-instant")
    monkeypatch.setattr(config, "LOCAL_FALLBACK_MODEL", "llama3.2:3b")
    sess = _Session()
    client = llm_mod.LLM("https://api.groq.com/openai/v1", "gsk_test", "llama-3.3-70b-versatile", session=sess)
    assert client.chat_json("s", "u") == {"ok": True}
    assert [m for _, m in sess.models] == ["llama-3.3-70b-versatile", "llama-3.1-8b-instant"]  # no waiting on a daily limit


def test_all_models_down_uses_local_then_errors(monkeypatch):
    import llm as llm_mod
    import requests

    class Down:
        def __init__(self): self.calls = []
        def post(self, url, json=None, headers=None, timeout=None):
            self.calls.append(url)
            raise requests.ConnectionError("offline")
    monkeypatch.setattr(config, "LLM_FALLBACK_MODEL", "llama-3.1-8b-instant")
    monkeypatch.setattr(config, "LOCAL_FALLBACK_MODEL", "llama3.2:3b")
    monkeypatch.setattr(config, "LOCAL_BASE_URL", "http://localhost:11434/v1")
    d = Down()
    client = llm_mod.LLM("https://api.groq.com/openai/v1", "gsk_test", "llama-3.3-70b-versatile", session=d)
    try:
        client.chat_json("s", "u"); assert False
    except llm_mod.LLMError:
        pass
    assert d.calls[-1].startswith("http://localhost:11434")   # tried the Mac's own model last


def test_groq_key_placeholder_is_ignored(monkeypatch):
    import importlib
    monkeypatch.setenv("GROQ_API_KEY", "gsk_paste-here")
    monkeypatch.delenv("LLM_API_KEY", raising=False)
    import config as c
    importlib.reload(c)
    assert c.GROQ_API_KEY == ""


# ---------------- fewer false alerts ----------------
def test_acknowledgements_need_no_reply():
    for t in ["Ok", "ok sir", "Thanks!", "Thank you so much", "👍", "🙏🙏", "Theek hai ji", "Mil gaya", "Noted.", ""]:
        assert alerts.is_acknowledgement(t), t
    for t in ["Ok, rate kya hai?", "Samples kab aayenge", "Please send the quote", "Installation aap karte ho?",
              "Thanks, can you also send catalogue"]:
        assert not alerts.is_acknowledgement(t), t


def _client_with_message(db, body, minutes_ago=40, now=None):
    now = now or datetime(2026, 12, 14, 15, 0, tzinfo=IST)
    c = db.insert("clients", {"phone": str(uuid.uuid4().int)[:10], "name": "C", "owner_id": "sp1"})[0]
    db.insert("interactions", {"client_id": c["id"], "salesperson_id": "sp1", "kind": "wa_message",
                               "direction": "in", "body": body, "status": "done",
                               "occurred_at": (now - timedelta(minutes=minutes_ago)).isoformat()})
    return c, now


def test_thanks_message_never_alerts_and_skips_ai():
    db, llm = setup_db(), FakeLLM()
    _, now = _client_with_message(db, "Thank you sir 🙏")
    assert alerts.check_reply_alerts(db, llm, now) == 0 and db.t["alerts"] == [] and llm.calls == []


class NoReplyLLM(FakeLLM):
    def chat_json(self, system, user, model=None):
        self.calls.append(user)
        return {"needs_reply": False, "question_summary": "Client confirmed", "reply": ""}


def test_ai_decides_no_reply_needed_and_is_asked_once():
    db, llm = setup_db(), NoReplyLLM()
    _, now = _client_with_message(db, "Theek hai, kal site pe milte hain")
    alerts.check_reply_alerts(db, llm, now)
    alerts.check_reply_alerts(db, llm, now + timedelta(minutes=1))
    assert db.t["alerts"] == [] and len(llm.calls) == 1


def test_question_mark_always_alerts_even_if_ai_says_no():
    db, llm = setup_db(), NoReplyLLM()
    _, now = _client_with_message(db, "Kal milte hain, aur GST included hai?")
    assert alerts.check_reply_alerts(db, llm, now) == 1 and db.t["alerts"][0]["status"] == "open"


# ---------------- rate card quotes ----------------
def test_rates_file_quote_with_wastage_transport_gst(tmp_path, monkeypatch):
    import analyze
    cat = load_catalog()
    f = tmp_path / "rates.txt"
    analyze.write_rates_template(cat, f)
    text = f.read_text().replace("Flexible Brick Tile = ", "Flexible Brick Tile = 120") \
        .replace("Wastage % = ", "Wastage % = 10%").replace("GST % = ", "GST % = 18") \
        .replace("Transport per sq ft = ", "Transport per sq ft = Rs 5")
    f.write_text(text)
    monkeypatch.setattr(analyze, "RATES_FILE", f)
    card = normalize_card(CARD_REPLY, cat)          # 600 sq ft, Flexible Brick Tile
    q = card["quote"]
    assert q["rate"] == 120 and q["order_area_sqft"] == 660 and q["material"] == 79200
    assert q["total"] == round((79200 + 600 * 5) * 1.18) and q["gst_included"]
    assert "10% wastage" in q["note"] and "GST 18%" in q["note"]


def test_status_report_never_crashes():
    from status import build_report
    db = setup_db()
    db.auth_users = lambda: [{"id": "sp1", "email": "rahul@urbanclay.in", "last_sign_in_at": None},
                             {"id": "x", "email": "new@urbanclay.in"}]
    db.list_objects = lambda bucket, prefix="": []
    db.insert("interactions", {"salesperson_id": "sp1", "kind": "call", "status": "failed", "error": "No speech",
                               "occurred_at": datetime.now(IST).isoformat()})
    text = build_report(db)
    assert "rahul@urbanclay.in: linked as sales" in text and "new@urbanclay.in: NOT linked" in text
    assert "call / failed: 1" in text and "FAILED call: No speech" in text


def test_team_file_links_existing_logins_and_invites_new(tmp_path, monkeypatch):
    import team_sync
    db = FakeDB()
    db.t["team_invites"] = []
    db.auth_users = lambda: [{"id": "u1", "email": "URBANCLAY.in@gmail.com"}, {"id": "u2", "email": "iamrichie44@gmail.com"}]
    f = tmp_path / "team.txt"
    f.write_text("# comment\nurbanclay.in@gmail.com = Owner, manager\niamrichie44@gmail.com = Richie, sales\n"
                 "rahul@urbanclay.in = Rahul\nbad line\n")
    monkeypatch.setattr(team_sync, "TEAM_FILE", f)
    assert team_sync.sync(db) == 2
    team = {r["id"]: (r["name"], r["role"]) for r in db.t["team"]}
    assert team == {"u1": ("Owner", "manager"), "u2": ("Richie", "sales")}
    assert {r["email"] for r in db.t["team_invites"]} == {"urbanclay.in@gmail.com", "iamrichie44@gmail.com", "rahul@urbanclay.in"}
    assert team_sync.sync(db) == 0          # unchanged file is not re-applied
