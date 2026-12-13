"""Talks to the AI model through any OpenAI-compatible chat API (Ollama by default)."""
from __future__ import annotations

import json
import re
from typing import Any

import requests

import config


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

    def chat(self, system: str, user: str, json_mode: bool = True, temperature: float = 0.2) -> str:
        body: dict[str, Any] = {
            "model": self.model,
            "temperature": temperature,
            "messages": [{"role": "system", "content": system}, {"role": "user", "content": user}],
        }
        if json_mode:
            body["response_format"] = {"type": "json_object"}
        r = self.http.post(f"{self.base_url}/chat/completions", json=body,
                           headers={"Authorization": f"Bearer {self.api_key}"},
                           timeout=config.LLM_TIMEOUT_SEC)
        if r.status_code >= 400:
            raise LLMError(f"AI model error {r.status_code}: {r.text[:300]}")
        return r.json()["choices"][0]["message"]["content"]

    def chat_json(self, system: str, user: str) -> dict[str, Any]:
        try:
            return parse_json(self.chat(system, user, json_mode=True))
        except (LLMError, json.JSONDecodeError):
            # one retry with a firmer instruction
            return parse_json(self.chat(system + "\nReply with ONE valid JSON object only.", user, json_mode=True))
