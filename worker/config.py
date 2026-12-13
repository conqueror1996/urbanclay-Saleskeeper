"""Settings for the office AI worker, read from worker/.env (see .env.example)."""
import os
from pathlib import Path
from zoneinfo import ZoneInfo

BASE_DIR = Path(__file__).resolve().parent


def _load_env_file(path: Path) -> None:
    if not path.exists():
        return
    for line in path.read_text(encoding="utf-8").splitlines():
        line = line.strip()
        if not line or line.startswith("#") or "=" not in line:
            continue
        key, value = line.split("=", 1)
        if " #" in value:  # allow comments after a value
            value = value.split(" #", 1)[0]
        os.environ.setdefault(key.strip(), value.strip().strip('"').strip("'"))


_load_env_file(BASE_DIR / ".env")


def env(name: str, default: str | None = None) -> str | None:
    value = os.environ.get(name, default)
    return value if value not in ("", None) else default


def env_int(name: str, default: int) -> int:
    try:
        return int(env(name, str(default)))
    except ValueError:
        return default


TZ = ZoneInfo(env("TIMEZONE", "Asia/Kolkata"))

# Supabase
SUPABASE_URL = (env("SUPABASE_URL") or "").rstrip("/")
SUPABASE_SERVICE_KEY = env("SUPABASE_SECRET_KEY") or env("SUPABASE_SERVICE_KEY") or ""  # sb_secret_... (or legacy service_role)

# One Groq key (console.groq.com) can serve both the AI model and speech-to-text.
GROQ_API_KEY = env("GROQ_API_KEY", "")
if GROQ_API_KEY and ("paste" in GROQ_API_KEY or not GROQ_API_KEY.startswith("gsk_")):
    GROQ_API_KEY = ""

# Speech-to-text: "local" (free, Whisper on this PC) or "openai_compatible" (an online service)
STT_ENGINE = env("STT_ENGINE", "local")
WHISPER_MODEL = env("WHISPER_MODEL", "large-v3-turbo")
WHISPER_DEVICE = env("WHISPER_DEVICE", "auto")          # auto, cpu or cuda
STT_BASE_URL = env("STT_BASE_URL", "")
STT_API_KEY = env("STT_API_KEY", "") or GROQ_API_KEY
STT_MODEL = env("STT_MODEL", "whisper-large-v3")

# AI model: any OpenAI-compatible chat API. Default is Llama running free on this PC through Ollama.
LLM_BASE_URL = (env("LLM_BASE_URL", "http://localhost:11434/v1") or "").rstrip("/")
LLM_API_KEY = env("LLM_API_KEY", "") or GROQ_API_KEY or "ollama"
LLM_MODEL = env("LLM_MODEL", "llama3.1:8b")
LLM_TIMEOUT_SEC = env_int("LLM_TIMEOUT_SEC", 900)
# If the main model is busy or its free limit is used up: try this model at the same provider,
# then the model on this PC (Ollama). Suggested WhatsApp replies can use a lighter model.
LLM_FALLBACK_MODEL = env("LLM_FALLBACK_MODEL", "")
LLM_REPLY_MODEL = env("LLM_REPLY_MODEL", "")
LOCAL_FALLBACK_MODEL = env("LOCAL_FALLBACK_MODEL", "")
LOCAL_BASE_URL = env("LOCAL_BASE_URL", "http://localhost:11434/v1")

# Zoho CRM (optional until the Zoho admin creates the API connection)
ZOHO_ENABLED = env("ZOHO_ENABLED", "false").lower() == "true"
ZOHO_CLIENT_ID = env("ZOHO_CLIENT_ID", "")
ZOHO_CLIENT_SECRET = env("ZOHO_CLIENT_SECRET", "")
ZOHO_REFRESH_TOKEN = env("ZOHO_REFRESH_TOKEN", "")
ZOHO_ACCOUNTS_URL = env("ZOHO_ACCOUNTS_URL", "https://accounts.zoho.in")
ZOHO_API_URL = env("ZOHO_API_URL", "https://www.zohoapis.in")
ZOHO_API_VERSION = env("ZOHO_API_VERSION", "v7")
ZOHO_MODULE = env("ZOHO_MODULE", "Leads")
# API names of custom fields in Zoho (leave empty to skip a field)
ZOHO_FIELD_STAGE = env("ZOHO_FIELD_STAGE", "")
ZOHO_FIELD_SCORE = env("ZOHO_FIELD_SCORE", "")
ZOHO_FIELD_HEAT = env("ZOHO_FIELD_HEAT", "")
ZOHO_FIELD_NEXT_DECISION = env("ZOHO_FIELD_NEXT_DECISION", "")

# Alerts
REPLY_ALERT_MINUTES = env_int("REPLY_ALERT_MINUTES", 30)
OVERDUE_MINUTES = env_int("OVERDUE_MINUTES", 120)
WORK_START_HOUR = env_int("WORK_START_HOUR", 9)
WORK_END_HOUR = env_int("WORK_END_HOUR", 20)
WORK_DAYS = [int(d) for d in (env("WORK_DAYS", "0,1,2,3,4,5") or "").split(",") if d.strip()]  # Mon=0

# Storage on this PC
ARCHIVE_DIR = Path(env("ARCHIVE_DIR", str(BASE_DIR / "archive")))
BACKUP_DIR = Path(env("BACKUP_DIR", str(BASE_DIR / "backups")))
AUDIO_KEEP_DAYS = env_int("AUDIO_KEEP_DAYS", 90)
BACKUP_KEEP = env_int("BACKUP_KEEP", 30)
BACKUP_HOUR = env_int("BACKUP_HOUR", 21)

POLL_SECONDS = env_int("POLL_SECONDS", 20)
CATALOG_FILE = Path(env("CATALOG_FILE", str(BASE_DIR / "catalog.yaml")))
