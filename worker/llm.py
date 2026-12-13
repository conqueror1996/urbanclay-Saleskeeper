"""Talks to the AI model through any OpenAI-compatible chat API (Groq, Ollama, ...).

If the main model is busy or its free daily limit is used up, it tries the fallback model at the
same provider, then the model on this PC (Ollama), so call cards and replies never stop."""
from __future__ import annotations

import json
import logging
import re
import time
from typing import Any

import requests

import config

log = logging.getLogger("llm")


class LLMError(RuntimeError):
    pass


def parse_json(text: str) -> dict[str, Any]:
    """Parse the model's reply as JSON, tolerating code fences or extra words around it."""
    text = text.strip()
    fence = re.search(r"```(?:json)?\s*(.*?)```", text, re.S)
    if fence:
        text = fence.group(1).strip()
    try:
        return json.loads(text)
    except json.JSONDecodeError:
        start, end = text.find("{"), text.rfind("}")
        if start != -1 and end > start:
            return json.loads(text[start:end + 1])
        raise LLMError(f"Model did not return JSON: {text[:200]}")


class LLM:
    def __init__(self, base_url: str | None = None, api_key: str | None = None, model: str | None = None,
                 session: requests.Session | None = None):
        self.base_url = (base_url or config.LLM_BASE_URL).rstrip("/")
        self.api_key = api_key or config.LLM_API_KEY
        self.model = model or config.LLM_MODEL
        self.http = session or requests.Session()

    def _routes(self, model: str | None) -> list[tuple[str, str, str]]:
        """(base_url, api_key, model) to try, in order."""
        first = model or self.model
        routes = [(self.base_url, self.api_key, first)]
        if config.LLM_FALLBACK_MODEL and config.LLM_FALLBACK_MODEL != first:
            routes.append((self.base_url, self.api_key, config.LLM_FALLBACK_MODEL))
        local = (config.LOCAL_BASE_URL or "").rstrip("/")
        if config.LOCAL_FALLBACK_MODEL and local and local != self.base_url:
            routes.append((local, "ollama", config.LOCAL_FALLBACK_MODEL))
        return routes

    def _post(self, base: str, key: str, body: dict) -> requests.Response:
        return self.http.post(f"{base}/chat/completions", json=body,
                              headers={"Authorization": f"Bearer {key}"}, timeout=config.LLM_TIMEOUT_SEC)

    def chat(self, system: str, user: str, json_mode: bool = True, temperature: float = 0.2,
             model: str | None = None) -> str:
        last_error = "no AI model configured"
        for base, key, m in self._routes(model):
            body: dict[str, Any] = {
                "model": m, "temperature": temperature,
                "messages": [{"role": "system", "content": system}, {"role": "user", "content": user}],
            }
            if json_mode:
                body["response_format"] = {"type": "json_object"}
            for attempt in range(2):
                try:
                    r = self._post(base, key, body)
                except requests.RequestException as e:
                    last_error = f"{m}: cannot reach the AI ({e.__class__.__name__})"
                    break
                if r.status_code == 429 and attempt == 0:
                    wait = min(float(r.headers.get("retry-after", "20") or 20), 60)
                    if wait <= 60 and "day" not in r.text.lower():   # per-minute limit: wait once
                        time.sleep(wait)
                        continue
                if r.status_code >= 400:
                    last_error = f"{m}: error {r.status_code}: {r.text[:200]}"
                    break
                if m != (model or self.model):
                    log.info("Used fallback AI model %s", m)
                return r.json()["choices"][0]["message"]["content"]
            log.warning("AI model unavailable, trying next: %s", last_error)
        raise LLMError(last_error)

    def chat_json(self, system: str, user: str, model: str | None = None) -> dict[str, Any]:
        try:
            return parse_json(self.chat(system, user, json_mode=True, model=model))
        except (LLMError, json.JSONDecodeError) as e:
            if isinstance(e, LLMError) and "Model did not return JSON" not in str(e):
                raise
            # one retry with a firmer instruction
            return parse_json(self.chat(system + "\nReply with ONE valid JSON object only.", user,
                                        json_mode=True, model=model))
