"""Small Supabase client (database + storage) using plain HTTP. Uses the service key."""
from __future__ import annotations

import json
from typing import Any
from urllib.parse import quote

import requests

import config


class Supabase:
    def __init__(self, url: str | None = None, key: str | None = None, session: requests.Session | None = None):
        self.url = (url or config.SUPABASE_URL).rstrip("/")
        self.key = key or config.SUPABASE_SERVICE_KEY
        self.http = session or requests.Session()
        self.http.headers.update({"apikey": self.key})
        if not self.key.startswith("sb_"):  # legacy service_role JWT also needs the Bearer header
            self.http.headers["Authorization"] = f"Bearer {self.key}"

    # ---------- database ----------
    def select(self, table: str, params: dict[str, str] | None = None, limit: int | None = None,
               offset: int | None = None) -> list[dict[str, Any]]:
        params = dict(params or {})
        params.setdefault("select", "*")
        if limit is not None:
            params["limit"] = str(limit)
        if offset is not None:
            params["offset"] = str(offset)
        r = self.http.get(f"{self.url}/rest/v1/{table}", params=params, timeout=60)
        r.raise_for_status()
        return r.json()

    def select_all(self, table: str, params: dict[str, str] | None = None, page: int = 1000) -> list[dict]:
        rows: list[dict] = []
        offset = 0
        while True:
            batch = self.select(table, params, limit=page, offset=offset)
            rows.extend(batch)
            if len(batch) < page:
                return rows
            offset += page

    def insert(self, table: str, rows: dict | list[dict], upsert_on: str | None = None) -> list[dict]:
        headers = {"Prefer": "return=representation", "Content-Type": "application/json"}
        params = {}
        if upsert_on:
            headers["Prefer"] += ",resolution=merge-duplicates"
            params["on_conflict"] = upsert_on
        r = self.http.post(f"{self.url}/rest/v1/{table}", params=params, headers=headers,
                           data=json.dumps(rows, default=str), timeout=60)
        r.raise_for_status()
        return r.json()

    def update(self, table: str, filters: dict[str, str], values: dict[str, Any]) -> list[dict]:
        headers = {"Prefer": "return=representation", "Content-Type": "application/json"}
        r = self.http.patch(f"{self.url}/rest/v1/{table}", params=filters, headers=headers,
                            data=json.dumps(values, default=str), timeout=60)
        r.raise_for_status()
        return r.json()

    def delete(self, table: str, filters: dict[str, str]) -> None:
        r = self.http.delete(f"{self.url}/rest/v1/{table}", params=filters, timeout=60)
        r.raise_for_status()

    # ---------- storage ----------
    def download(self, bucket: str, path: str) -> bytes:
        r = self.http.get(f"{self.url}/storage/v1/object/{bucket}/{quote(path)}", timeout=300)
        r.raise_for_status()
        return r.content

    def delete_object(self, bucket: str, path: str) -> None:
        r = self.http.delete(f"{self.url}/storage/v1/object/{bucket}",
                             json={"prefixes": [path]}, timeout=60)
        r.raise_for_status()
