"""team.txt: the list of people who may use the app. One line per person:

    rahul@urbanclay.in = Rahul, sales
    urbanclay.in@gmail.com = Owner, manager

When a line's login exists it is linked to the team at once; otherwise it is linked the moment the
login is created in Supabase. Re-read whenever the file is saved."""
from __future__ import annotations

import logging

import config

log = logging.getLogger("team")
TEAM_FILE = config.BASE_DIR / "team.txt"
_last_applied = 0.0


def parse(text: str) -> list[tuple[str, str, str]]:
    people = []
    for line in text.splitlines():
        line = line.strip()
        if not line or line.startswith("#") or "=" not in line:
            continue
        email, rest = (x.strip() for x in line.split("=", 1))
        name, _, role = (x.strip() for x in rest.partition(","))
        role = role.lower() if role.lower() in ("sales", "manager") else "sales"
        if "@" in email and name:
            people.append((email.lower(), name, role))
    return people


def sync(db, force: bool = False) -> int:
    """Apply team.txt when it has changed. Returns the number of people linked or updated."""
    global _last_applied
    if not TEAM_FILE.exists():
        return 0
    mtime = TEAM_FILE.stat().st_mtime
    if not force and mtime == _last_applied:
        return 0
    people = parse(TEAM_FILE.read_text(encoding="utf-8"))
    users = {(u.get("email") or "").lower(): u["id"] for u in db.auth_users()}
    done = 0
    for email, name, role in people:
        db.insert("team_invites", {"email": email, "name": name, "role": role}, upsert_on="email")
        if email in users:
            db.insert("team", {"id": users[email], "name": name, "role": role}, upsert_on="id")
            done += 1
    _last_applied = mtime
    if done:
        log.info("Team updated from team.txt: %d login(s) linked", done)
    return done
