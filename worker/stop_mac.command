#!/bin/bash
# Stops the UrbanClay office AI and turns off auto-start. Run install_autostart_mac.command to turn it on again.
PLIST="$HOME/Library/LaunchAgents/com.urbanclay.worker.plist"
launchctl unload "$PLIST" 2>/dev/null && echo "Stopped." || echo "It was not running."
read -p "Press Enter to close"
