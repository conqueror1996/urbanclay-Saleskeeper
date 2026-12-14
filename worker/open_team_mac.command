#!/bin/bash
# Opens the UrbanClay team list in TextEdit. One line per person: email = Name, role. Then Cmd+S.
F="$HOME/UrbanClay-AI/team.txt"
[ -f "$F" ] || F="$(dirname "$0")/team.txt"
open -e "$F"
