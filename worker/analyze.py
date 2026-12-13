"""Turns a call transcript (or WhatsApp chat) into a structured sales note, and writes suggested replies."""
from __future__ import annotations

import json
from datetime import date, datetime
from functools import lru_cache
from typing import Any

import yaml

import config

HEATS = ("hot", "warm", "cold")


@lru_cache(maxsize=1)
def _catalog_cached(mtime: float) -> dict:
    return yaml.safe_load(config.CATALOG_FILE.read_text(encoding="utf-8"))


def load_catalog() -> dict:
    return _catalog_cached(config.CATALOG_FILE.stat().st_mtime)


def catalog_text(cat: dict) -> str:
    lines = [f"Company: {cat.get('company')}", "Clay Series catalogue:"]
    for c in cat["categories"]:
        lines.append(f"- {c['name']}: {c.get('use', '')}" + (f" ({c['facts']})" if c.get("facts") else ""))
        for s in c["series"]:
            extra = f", absorption {s['water_absorption']}" if s.get("water_absorption") else ""
            lines.append(f"    * {s['name']}{extra}: finishes {', '.join(s['finishes'])}")
    lines.append("Selection rules:")
    lines += [f"- {r}" for r in cat.get("selection_rules", [])]
    return "\n".join(lines)


def playbook_text(cat: dict) -> str:
    """UrbanClay's way of winning at each stage, plus answers to common objections."""
    lines = ["UrbanClay sales playbook (how we win at each stage):"]
    for stage, p in (cat.get("sales_playbook") or {}).items():
        lines.append(f"- {stage}: goal: {p.get('goal', '')} | winning move: {p.get('win_move', '')} "
                     f"| follow up: {p.get('follow_up', '')}")
    if cat.get("objection_answers"):
        lines.append("Answers to common objections (use only these facts):")
        lines += [f"- {k}: {v}" for k, v in cat["objection_answers"].items()]
    return "\n".join(lines)


CARD_SCHEMA = {
    "client": {"name": "", "role": "homeowner|architect|builder|contractor|commercial|unknown",
               "company": "", "city": "", "source": ""},
    "project": {"building_type": "", "surfaces": ["facade|columns|interior wall|floor|roof|ceiling|jali screen"],
                "project_stage": ""},
    "site": {"area_sqft": "number or null", "wall_condition": "", "curves": "", "column_size": "",
             "exposure": ""},
    "design_intent": {"look": "client's own words", "references": "", "colours_liked": "",
                      "colours_disliked": ""},
    "commercial": {"budget": "", "timeline": "", "decision_maker": "true|false|null", "competitors": "",
                   "price_sensitivity": "low|medium|high|unknown"},
    "questions": [{"q": "", "answered": "true|false"}],
    "objections": [{"type": "price|durability|maintenance|delivery|installation|other", "detail": "",
                    "response": ""}],
    "promises": [{"by": "us|client", "what": "", "due": "YYYY-MM-DD or null"}],
    "product_match": {"category": "", "series": "", "finish": "", "reason": "", "alternative": ""},
    "next_step": {"action": "", "owner": "us|client", "due": "YYYY-MM-DD or null"},
    "next_decision": {"what": "", "by_when": "YYYY-MM-DD or null"},
    "seriousness": {"heat": "hot|warm|cold", "score": "0-100", "reasons": [""], "changes_since_last": ""},
    "suggested_stage": "one of the stages",
    "summary": "3-4 short lines in English",
    "ask_next_call": ["facts still missing or questions to ask next time"],
    "next_best_action": {"action": "the ONE move that gets this deal closest to an order",
                         "channel": "call|whatsapp|visit|email", "when": "YYYY-MM-DD",
                         "say_this": "2-3 sentences the salesperson can say or send, in the client's own language style",
                         "why": "one line: why this move, now"},
    "close_plan": ["remaining steps to the order, in order, max 5"],
    "deal_risks": ["what could lose this deal"],
    "win_probability": "0-100",
}

CHANNELS = ("call", "whatsapp", "visit", "email")


def build_card_prompt(cat: dict, transcript: str, kind: str, client: dict | None, requirement: dict | None,
                      history: list[dict], promises: list[dict], today: date) -> tuple[str, str]:
    system = (
        "You are a senior sales executive at UrbanClay, an Indian clay cladding company, and an expert in "
        "architecture and building materials. You write the sales note after every client conversation.\n"
        "Rules:\n"
        "- The conversation may be in Hindi, English or Hinglish. Understand all three. Write the note in English.\n"
        "- Only record what was actually said. If something was not said, leave it empty or null. Never invent "
        "budgets, areas, dates or names.\n"
        "- Recommend the best product from the catalogue below using the selection rules, and explain why "
        "in one sentence a client would understand.\n"
        "- Do not state prices. The system calculates the quote from the rate card.\n"
        "- Convert relative dates (kal, parso, next Friday) into real dates using today's date.\n"
        "- Score seriousness 0-100: budget known, timeline under 3 months, decision-maker on call, site ready, "
        "asked for samples or quote all raise it; only asking price, no project details, or going silent lower it.\n"
        "- Compare with the client file and note what changed since last time.\n"
        "- Then act as the sales head deciding how to WIN this order. Using the playbook and everything the client "
        "said, choose the single next_best_action that moves this deal closest to an order, with a date, the channel, "
        "and say_this: words the salesperson can use as-is, in the client's language style (Hinglish if they spoke "
        "Hinglish), answering their real concern. Never promise discounts, dates or services not in the client file "
        "or playbook. Lay out close_plan (steps left to the order), deal_risks, and win_probability 0-100.\n"
        f"- suggested_stage must be one of: {', '.join(cat['stages'])}.\n"
        "Reply with ONE JSON object in exactly this shape:\n"
        + json.dumps(CARD_SCHEMA, ensure_ascii=False)
        + "\n\n" + catalog_text(cat)
        + "\n\n" + playbook_text(cat)
    )
    past = "\n".join(f"- {h.get('created_at', '')[:10]}: {h.get('summary', '')}" for h in history) or "none"
    open_promises = "\n".join(f"- {p['by_party']}: {p['what']} (due {p.get('due_date')})" for p in promises) or "none"
    user = (
        f"Today: {today.isoformat()} ({today.strftime('%A')})\n"
        f"Conversation type: {'phone call' if kind == 'call' else 'salesperson voice note' if kind == 'voice_note' else 'WhatsApp chat'}\n"
        f"Current stage: {(client or {}).get('stage', 'Enquiry')}\n"
        f"Known requirement so far: {json.dumps((requirement or {}).get('profile', {}), ensure_ascii=False)}\n"
        f"Earlier notes:\n{past}\n"
        f"Open promises:\n{open_promises}\n\n"
        f"Transcript:\n{transcript}"
    )
    return system, user


def _date_or_none(value: Any) -> str | None:
    if not value or not isinstance(value, str):
        return None
    try:
        return date.fromisoformat(value[:10]).isoformat()
    except ValueError:
        return None


def _as_bool(value: Any) -> bool | None:
    if isinstance(value, bool):
        return value
    if isinstance(value, str) and value.lower() in ("true", "yes", "haan"):
        return True
    if isinstance(value, str) and value.lower() in ("false", "no", "nahi"):
        return False
    return None


def _as_number(value: Any) -> float | None:
    if isinstance(value, (int, float)) and value > 0:
        return float(value)
    if isinstance(value, str):
        digits = "".join(ch for ch in value if ch.isdigit() or ch == ".")
        try:
            n = float(digits)
            return n if n > 0 else None
        except ValueError:
            return None
    return None


def normalize_card(raw: dict, cat: dict, current_stage: str = "Enquiry") -> dict:
    """Make the model's output safe to store: fill missing parts, fix types, keep values in range."""
    card: dict[str, Any] = {}
    for key, template in CARD_SCHEMA.items():
        value = raw.get(key)
        if isinstance(template, dict):
            card[key] = {k: (value or {}).get(k) if isinstance(value, dict) else None for k in template}
        elif isinstance(template, list):
            card[key] = value if isinstance(value, list) else []
        else:
            card[key] = value if isinstance(value, str) else ""

    card["site"]["area_sqft"] = _as_number(card["site"]["area_sqft"])
    card["commercial"]["decision_maker"] = _as_bool(card["commercial"]["decision_maker"])

    s = card["seriousness"]
    try:
        s["score"] = max(0, min(100, int(float(s.get("score") or 0))))
    except (TypeError, ValueError):
        s["score"] = 0
    heat = (s.get("heat") or "").lower()
    if heat not in HEATS:
        heat = "hot" if s["score"] >= 70 else "warm" if s["score"] >= 40 else "cold"
    s["heat"] = heat
    s["reasons"] = [r for r in (s.get("reasons") or []) if isinstance(r, str) and r.strip()]

    stage = card["suggested_stage"]
    card["suggested_stage"] = stage if stage in cat["stages"] else current_stage

    card["promises"] = [
        {"by": p.get("by") if p.get("by") in ("us", "client") else "us",
         "what": str(p.get("what", "")).strip(), "due": _date_or_none(p.get("due"))}
        for p in card["promises"] if isinstance(p, dict) and str(p.get("what", "")).strip()
    ]
    card["questions"] = [q for q in card["questions"] if isinstance(q, dict) and q.get("q")]
    card["objections"] = [o for o in card["objections"] if isinstance(o, dict) and o.get("detail")]
    card["ask_next_call"] = [a for a in card["ask_next_call"] if isinstance(a, str) and a.strip()][:6]
    card["next_step"]["due"] = _date_or_none(card["next_step"].get("due"))
    card["next_decision"]["by_when"] = _date_or_none(card["next_decision"].get("by_when"))
    nba = card["next_best_action"]
    nba["channel"] = (nba.get("channel") or "").lower() if (nba.get("channel") or "").lower() in CHANNELS else "call"
    nba["when"] = _date_or_none(nba.get("when"))
    for k in ("action", "say_this", "why"):
        nba[k] = nba.get(k) if isinstance(nba.get(k), str) else ""
    if not nba["action"]:                       # fall back to the plain next step
        nba["action"] = card["next_step"].get("action") or ""
        nba["when"] = nba["when"] or card["next_step"].get("due")
    card["close_plan"] = [c for c in card["close_plan"] if isinstance(c, str) and c.strip()][:5]
    card["deal_risks"] = [r for r in card["deal_risks"] if isinstance(r, str) and r.strip()][:4]
    try:
        card["win_probability"] = max(0, min(100, int(float(raw.get("win_probability")))))
    except (TypeError, ValueError):
        card["win_probability"] = None
    card["quote"] = compute_quote(card, cat)
    return card


def find_series(cat: dict, category: str | None, series: str | None) -> dict | None:
    want_series = (series or "").lower().strip()
    want_cat = (category or "").lower().strip()
    best = None
    for c in cat["categories"]:
        for s in c["series"]:
            if want_series and (want_series in s["name"].lower() or s["name"].lower() in want_series):
                return s
            if best is None and want_cat and want_cat in c["name"].lower():
                best = s
    return best


RATES_FILE = config.BASE_DIR / "rates.txt"
QUOTE_SETTINGS = ("wastage %", "gst %", "transport per sq ft", "installation per sq ft")


def _num(text: str) -> float | None:
    digits = "".join(ch for ch in text if ch.isdigit() or ch == ".")
    try:
        return float(digits) if digits else None
    except ValueError:
        return None


@lru_cache(maxsize=1)
def _rates_cached(mtime: float) -> dict[str, float]:
    rates: dict[str, float] = {}
    for line in RATES_FILE.read_text(encoding="utf-8").splitlines():
        if line.strip().startswith("#") or "=" not in line:
            continue
        name, value = line.split("=", 1)
        n = _num(value)
        if n is not None:
            rates[name.strip().lower()] = n
    return rates


def load_rates() -> dict[str, float]:
    """Rates and quote settings typed into rates.txt (re-read whenever the file is saved)."""
    if not RATES_FILE.exists():
        return {}
    return _rates_cached(RATES_FILE.stat().st_mtime)


def write_rates_template(cat: dict, path=None) -> None:
    """Creates rates.txt listing every Clay Series product, for the team to fill in."""
    path = path or RATES_FILE
    lines = ["# UrbanClay rate card. Type your selling rate in Rs per sq ft after each = sign.",
             "# Example:  Flexible Brick Tile = 120",
             "# Leave a line empty if you don't quote it. Save with Cmd+S; the office AI uses it right away.", ""]
    for c in cat["categories"]:
        lines.append(f"# {c['name']}")
        lines += [f"{s['name']} = " for s in c["series"]]
        lines.append("")
    lines += ["# Quote settings (leave empty to skip)",
              "Wastage % = ", "GST % = ", "Transport per sq ft = ", "Installation per sq ft = ", ""]
    path.write_text("\n".join(lines), encoding="utf-8")


def compute_quote(card: dict, cat: dict, rates: dict[str, float] | None = None) -> dict:
    """Quote = area (+ wastage) x rate, + transport and installation, + GST.
    Rates come from rates.txt, then catalog.yaml; without either, the website range is shown as indicative."""
    rates = load_rates() if rates is None else rates
    area = card["site"].get("area_sqft")
    match = card.get("product_match") or {}
    s = find_series(cat, match.get("category"), match.get("series"))
    if not area or not s:
        return {"area_sqft": area, "series": s["name"] if s else None, "total": None,
                "note": "Need area and product to quote"}
    rate = rates.get(s["name"].lower()) or (float(s["rate_per_sqft"]) if s.get("rate_per_sqft") else None)
    if rate:
        wastage = rates.get("wastage %", 0.0)
        transport = rates.get("transport per sq ft", 0.0)
        install = rates.get("installation per sq ft", 0.0)
        gst = rates.get("gst %")
        order_area = area * (1 + wastage / 100)
        material = order_area * rate
        subtotal = material + area * transport + area * install
        total = subtotal * (1 + (gst or 0) / 100)
        parts = [f"{order_area:.0f} sq ft x Rs {rate:g}" + (f" (incl. {wastage:g}% wastage)" if wastage else "")]
        if transport:
            parts.append(f"transport Rs {area * transport:,.0f}")
        if install:
            parts.append(f"installation Rs {area * install:,.0f}")
        parts.append(f"GST {gst:g}%" if gst else "+ GST")
        return {"area_sqft": area, "order_area_sqft": round(order_area), "series": s["name"], "rate": rate,
                "material": round(material), "total": round(total), "gst_included": bool(gst),
                "note": "Rate card: " + ", ".join(parts)}
    if s.get("website_range"):
        lo, hi = s["website_range"]
        return {"area_sqft": area, "series": s["name"], "rate_range": [lo, hi],
                "total_range": [round(area * lo), round(area * hi)],
                "note": "Indicative, website range. Add your rate in rates.txt"}
    return {"area_sqft": area, "series": s["name"], "total": None, "note": "Rate pending in rates.txt"}


def merge_profile(old: dict, card: dict) -> dict:
    """Keep what we knew; overwrite only with newly stated facts."""
    profile = dict(old or {})
    sections = ("client", "project", "site", "design_intent", "commercial", "product_match")
    for section in sections:
        merged = dict(profile.get(section) or {})
        for k, v in (card.get(section) or {}).items():
            if v not in (None, "", [], "unknown"):
                merged[k] = v
        profile[section] = merged
    profile["next_decision"] = card.get("next_decision")
    profile["updated"] = datetime.now(config.TZ).isoformat(timespec="minutes")
    return profile


def build_reply_prompt(cat: dict, client: dict, profile: dict, messages: list[str],
                       open_promises: list[dict]) -> tuple[str, str]:
    system = (
        "You are an UrbanClay salesperson replying on WhatsApp. Write ONE short, warm, professional reply "
        "(max 3 sentences) in the same language style the client used (Hindi, English or Hinglish in Latin script). "
        "Answer what they asked using only the client file and catalogue. Never invent prices, dates, stock or "
        "services: if you don't know, say you'll confirm and give a time. End with one clear next step.\n"
        "Decide first whether the messages need an answer at all: needs_reply is false when the client is only "
        "thanking, acknowledging, confirming, saying goodbye or sending something with nothing asked or pending; "
        "true when they ask, request, complain, share a requirement, or expect us to act.\n"
        'Reply as JSON: {"needs_reply": true, "question_summary": "what the client asked, in English, one line", '
        '"reply": "..."}\n\n'
        + catalog_text(cat) + "\n\n" + playbook_text(cat)
    )
    promises = "\n".join(f"- {p['by_party']}: {p['what']} (due {p.get('due_date')})" for p in open_promises) or "none"
    user = (
        f"Client: {client.get('name') or 'unknown'}, stage {client.get('stage')}\n"
        f"Client file: {json.dumps(profile, ensure_ascii=False)}\n"
        f"Open promises:\n{promises}\n\n"
        "Unanswered messages from the client:\n" + "\n".join(f"- {m}" for m in messages)
    )
    return system, user
