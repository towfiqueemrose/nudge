#!/usr/bin/env bash
# Install + enable the accessibility service + verify the floating menu on a real device.
# Usage: ADB_SERIAL=<device-id> ./verify-on-device.sh
set -euo pipefail

source /home/falcon/android-dev/env.sh
cd "$(dirname "$0")"

ADB=(adb)
if [[ -n "${ADB_SERIAL:-}" ]]; then
    ADB+=(-s "$ADB_SERIAL")
fi

PKG="com.example.assistantmenu"
COMP="$PKG/.AssistantService"
A11Y="com.android.systemui.accessibility.accessibilitymenu/.AccessibilityMenuService"
APK="app/build/outputs/apk/debug/app-debug.apk"

./gradlew :app:assembleDebug -q
"${ADB[@]}" install -r "$APK"

# Preserve the user's existing accessibility services. Re-toggle so the
# system actually binds our service after a reinstall.
"${ADB[@]}" shell settings put secure enabled_accessibility_services "$A11Y"
sleep 1
"${ADB[@]}" logcat -c
"${ADB[@]}" shell settings put secure enabled_accessibility_services "$A11Y:$COMP"
"${ADB[@]}" shell settings put secure accessibility_enabled 1
sleep 4

LOG=$("${ADB[@]}" logcat -d -s AssistantMenu:I)
echo "$LOG" | grep -q "onServiceConnected" || { echo "FAIL: service not connected"; exit 1; }
echo "$LOG" | tail -6

read -r BX BY BW BH <<<"$(echo "$LOG" | python3 -c '
import re, sys
m = re.search(r"button screen=(\d+),(\d+) (\d+)x(\d+)", sys.stdin.read())
if not m:
    raise SystemExit("button location log not found")
print(*m.groups())
')"
echo "Button on screen: ($BX,$BY) ${BW}x${BH}"

# The reinstall created a fresh controller, so the panel starts closed.
"${ADB[@]}" logcat -c
"${ADB[@]}" shell input keyevent KEYCODE_HOME
sleep 0.4
"${ADB[@]}" shell input tap $((BX + BW / 2)) $((BY + BH / 2))
sleep 0.35
LOG=$("${ADB[@]}" logcat -d -s AssistantMenu:I)
echo "$LOG" | grep -q "panel shown" || { echo "FAIL: panel did not open"; exit 1; }

read -r TX TY <<<"$(echo "$LOG" | python3 -c '
import re, sys
text = sys.stdin.read()
m = re.search(r"tile tile:back screen=(\d+),(\d+) (\d+)x(\d+)", text)
if not m:
    raise SystemExit("tile location log not found")
x, y, w, h = map(int, m.groups())
print(x + w // 2, y + h // 2)
')"
echo "Back tile center: ($TX,$TY)"

"${ADB[@]}" shell input tap "$TX" "$TY"
sleep 0.4

"${ADB[@]}" logcat -d -s AssistantMenu:I | grep -q "tile clicked: back" \
    && echo "PASS: floating button, panel and tile click all verified" \
    || { echo "FAIL: tile click not registered"; exit 1; }

# Brightness tile should replace the panel with the slider popup.
sleep 0.3
"${ADB[@]}" logcat -c
"${ADB[@]}" shell input tap $((BX + BW / 2)) $((BY + BH / 2))
sleep 0.35
read -r LX LY LW LH <<<"$("${ADB[@]}" logcat -d -s AssistantMenu:I | python3 -c '
import re, sys
m = re.search(r"tile tile:brightness screen=(\d+),(\d+) (\d+)x(\d+)", sys.stdin.read())
if not m:
    raise SystemExit("brightness tile log not found")
print(*m.groups())
')"
"${ADB[@]}" shell input tap $((LX + LW / 2)) $((LY + LH / 2))
sleep 0.4
"${ADB[@]}" logcat -d -s AssistantMenu:I | grep -q "brightness popup shown" \
    && echo "PASS: brightness slider popup opened" \
    || { echo "FAIL: brightness popup did not open"; exit 1; }

"${ADB[@]}" exec-out screencap -p > /tmp/opencode/assistant-menu-final.png
echo "Screenshot: /tmp/opencode/assistant-menu-final.png"
