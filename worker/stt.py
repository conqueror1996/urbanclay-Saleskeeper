"""Speech-to-text. Default: Whisper running free on this PC (faster-whisper)."""
from __future__ import annotations

from pathlib import Path

import requests

import config

_local_model = None


def _local(path: Path) -> str:
    global _local_model
    if _local_model is None:
        from faster_whisper import WhisperModel  # installed by setup; heavy import, so load once

        device = config.WHISPER_DEVICE
        compute = "int8" if device in ("cpu", "auto") else "float16"
        _local_model = WhisperModel(config.WHISPER_MODEL, device=device, compute_type=compute)
    # No fixed language: calls switch between Hindi and English. The prompt nudges toward
    # Hinglish in Latin script and toward UrbanClay product words.
    segments, _info = _local_model.transcribe(
        str(path),
        vad_filter=True,
        initial_prompt=("UrbanClay call. Hindi aur English mix. Flexible brick tile, wirecut, handmade, "
                        "jali, terracotta panel, facade, sq ft, rate, sample, site visit, quote."),
    )
    lines = []
    for s in segments:
        mm, ss = divmod(int(s.start), 60)
        lines.append(f"[{mm:02d}:{ss:02d}] {s.text.strip()}")
    return "\n".join(lines)


HINT = ("UrbanClay call. Hindi aur English mix. Flexible brick tile, wirecut, handmade, jali, "
        "terracotta panel, facade, sq ft, rate, sample, site visit, quote.")


def _online(path: Path) -> str:
    with path.open("rb") as f:
        r = requests.post(
            f"{config.STT_BASE_URL.rstrip('/')}/audio/transcriptions",
            headers={"Authorization": f"Bearer {config.STT_API_KEY}"},
            data={"model": config.STT_MODEL, "prompt": HINT, "response_format": "json"},
            files={"file": (path.name, f)},
            timeout=600,
        )
    r.raise_for_status()
    return r.json().get("text", "")


def transcribe(path: Path) -> str:
    if config.STT_ENGINE == "openai_compatible":
        try:
            return _online(path)
        except Exception as e:   # online service down or limit reached: use Whisper on this PC
            import logging
            logging.getLogger("stt").warning("Online speech-to-text failed (%s); using local Whisper", e)
    return _local(path)
