#!/bin/bash
# Runs the UrbanClay office AI and keeps the Mac awake while it runs (on power).
cd "$(dirname "$0")"
for b in /opt/homebrew/bin/brew "$HOME/.homebrew/bin/brew" /usr/local/bin/brew; do
  [ -x "$b" ] && eval "$("$b" shellenv)" && break
done
exec /usr/bin/caffeinate -is ./.venv/bin/python main.py
