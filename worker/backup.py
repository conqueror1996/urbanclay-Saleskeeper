"""Nightly backup: every table saved as JSON on this PC, keeping the last BACKUP_KEEP days."""
from __future__ import annotations

import json
import shutil
from datetime import datetime

import config

TABLES = ["team", "clients", "interactions", "call_cards", "requirements", "promises", "alerts"]


def run_backup(db, now: datetime | None = None) -> str:
    now = now or datetime.now(config.TZ)
    folder = config.BACKUP_DIR / now.strftime("%Y-%m-%d")
    folder.mkdir(parents=True, exist_ok=True)
    for table in TABLES:
        rows = db.select_all(table, {"order": "created_at.asc"} if table != "requirements" else None)
        (folder / f"{table}.json").write_text(json.dumps(rows, ensure_ascii=False, indent=1, default=str),
                                             encoding="utf-8")
    old = sorted(p for p in config.BACKUP_DIR.iterdir() if p.is_dir())
    for p in old[:-config.BACKUP_KEEP]:
        shutil.rmtree(p, ignore_errors=True)
    return str(folder)
