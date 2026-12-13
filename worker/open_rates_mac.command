#!/bin/bash
# Opens the UrbanClay rate card in TextEdit. Type a rate after each = sign, then Cmd+S.
F="$HOME/UrbanClay-AI/rates.txt"
[ -f "$F" ] || F="$(dirname "$0")/rates.txt"
open -e "$F"
