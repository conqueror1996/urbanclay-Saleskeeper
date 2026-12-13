#!/bin/bash
# UrbanClay office AI: one-time setup on a Mac (Apple Silicon).
# Double-click this file. A Terminal window opens and does everything.
set -e
cd "$(dirname "$0")"
echo "=== UrbanClay office AI setup ==="

# 1. Find Homebrew (the standard Mac installer for developer tools)
BREW=""
for b in "$(command -v brew 2>/dev/null)" /opt/homebrew/bin/brew "$HOME/.homebrew/bin/brew" /usr/local/bin/brew; do
  if [ -n "$b" ] && [ -x "$b" ]; then BREW="$b"; break; fi
done
if [ -z "$BREW" ]; then
  echo "Homebrew is not installed. Opening https://brew.sh - install it, then double-click this file again."
  open "https://brew.sh"
  read -p "Press Enter to close"; exit 1
fi
eval "$("$BREW" shellenv)"
echo "Homebrew found: $BREW"

# 2. Memory check: choose AI models that fit this Mac
MEM_GB=$(( $(sysctl -n hw.memsize) / 1073741824 ))
echo "This Mac has ${MEM_GB} GB memory."
if [ "$MEM_GB" -ge 16 ]; then
  LLM="llama3.1:8b"; WHISPER="large-v3-turbo"
else
  LLM="llama3.2:3b"; WHISPER="small"
  echo "Less than 16 GB: using smaller, faster models (slightly less accurate)."
fi

# 3. Install Python and Ollama
"$BREW" list python@3.12 >/dev/null 2>&1 || "$BREW" install python@3.12
"$BREW" list ollama >/dev/null 2>&1 || "$BREW" install ollama
"$BREW" services start ollama || true
PY="$("$BREW" --prefix python@3.12)/bin/python3.12"

# 4. Python environment for the worker
[ -d .venv ] || "$PY" -m venv .venv
./.venv/bin/pip install --upgrade pip >/dev/null
./.venv/bin/pip install -r requirements.txt

# 5. Download the AI model (one time; a few GB)
echo "Downloading the AI model $LLM ... (this can take 10-20 minutes)"
for i in 1 2 3 4 5; do ollama list >/dev/null 2>&1 && break; sleep 2; done
ollama pull "$LLM"

# 6. Settings file
if [ ! -f .env ]; then cp .env.example .env; fi
sed -i '' "s#^LLM_MODEL=.*#LLM_MODEL=$LLM#; s#^WHISPER_MODEL=.*#WHISPER_MODEL=$WHISPER#" .env
mkdir -p archive backups

echo ""
echo "=== Setup done ==="
echo "LAST STEP: the settings file opens now."
echo "Paste your Supabase SECRET key (starts with sb_secret_) after SUPABASE_SECRET_KEY= and save (Cmd+S)."
echo "Then double-click 'install_autostart_mac.command'."
open -e .env
read -p "Press Enter to close"
