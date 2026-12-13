#!/bin/bash
# Makes the UrbanClay office AI start automatically when you log in, and restart if it stops.
set -e
cd "$(dirname "$0")"
DIR="$(pwd)"

if ! grep -E '^SUPABASE_(SECRET|SERVICE)_KEY=sb_secret_' .env 2>/dev/null | grep -vq 'paste'; then
  echo "The Supabase secret key is not in .env yet. Opening it: paste the key, save, then run this again."
  open -e .env; read -p "Press Enter to close"; exit 1
fi

# macOS does not let background programs run from Documents, Desktop or Downloads,
# so the office AI runs from its own folder in your home folder: ~/UrbanClay-AI
SRC="$DIR"
DIR="$HOME/UrbanClay-AI"
mkdir -p "$DIR"
# Never overwrite the live settings or rate card (they hold your keys and prices)
rsync -a --exclude 'archive/' --exclude 'backups/' --exclude '*.log' --exclude '.env' --exclude 'rates.txt' "$SRC/" "$DIR/"
[ -f "$DIR/.env" ] || cp "$SRC/.env" "$DIR/.env"
[ -f "$DIR/rates.txt" ] || cp "$SRC/rates.txt" "$DIR/rates.txt"
chmod +x "$DIR/start_mac.sh"
echo "Office AI installed in: $DIR"
PLIST="$HOME/Library/LaunchAgents/com.urbanclay.worker.plist"
mkdir -p "$HOME/Library/LaunchAgents"
cat > "$PLIST" <<EOF
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0">
<dict>
  <key>Label</key><string>com.urbanclay.worker</string>
  <key>ProgramArguments</key><array><string>/bin/bash</string><string>$DIR/start_mac.sh</string></array>
  <key>WorkingDirectory</key><string>$DIR</string>
  <key>RunAtLoad</key><true/>
  <key>KeepAlive</key><true/>
  <key>ThrottleInterval</key><integer>30</integer>
  <key>StandardOutPath</key><string>$DIR/worker-console.log</string>
  <key>StandardErrorPath</key><string>$DIR/worker-console.log</string>
</dict>
</plist>
EOF
launchctl unload "$PLIST" 2>/dev/null || true
launchctl load "$PLIST"
sleep 8
echo ""
echo "=== The office AI is running ==="
tail -n 5 "$DIR/worker.log" 2>/dev/null || tail -n 5 "$DIR/worker-console.log"
echo ""
echo "It starts by itself after every restart. Keep this Mac plugged in, lid open, during work hours."
echo "To stop it: double-click 'stop_mac.command'."
read -p "Press Enter to close"
