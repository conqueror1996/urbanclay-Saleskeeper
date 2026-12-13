#!/bin/bash
# Opens the office AI settings file (.env) in TextEdit.
cd "$(dirname "$0")"
# After auto-start is installed, the live settings are in ~/UrbanClay-AI
if [ -f "$HOME/UrbanClay-AI/.env" ]; then cd "$HOME/UrbanClay-AI"; fi
[ -f .env ] || cp .env.example .env
open -e .env
