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

"${ADB[@]}" logcat -c
"${ADB[@]}" shell input tap "$TX" "$TY"
sleep 0.4
LOG=$("${ADB[@]}" logcat -d -s AssistantMenu:I)
echo "$LOG" | grep -q "tile clicked: back" \
    && echo "PASS: floating button, panel and tile click all verified" \
    || { echo "FAIL: tile click not registered"; exit 1; }
echo "$LOG" | grep -q "panel hidden" \
    && { echo "FAIL: panel closed after Back tile"; exit 1; } \
    || echo "PASS: panel stays open after Back tile"

# Tapping outside the popup is what should dismiss it.
"${ADB[@]}" logcat -c
"${ADB[@]}" shell input tap 100 400
sleep 0.4
"${ADB[@]}" logcat -d -s AssistantMenu:I | grep -q "panel hidden" \
    && echo "PASS: panel closes on outside tap" \
    || { echo "FAIL: panel did not close on outside tap"; exit 1; }

# Brightness tile should replace the panel with the slider popup.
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

tile_center() {
    "${ADB[@]}" logcat -d -s AssistantMenu:I | python3 -c '
import re, sys
m = re.search(r"tile tile:" + re.escape(sys.argv[1]) + r" screen=(\d+),(\d+) (\d+)x(\d+)", sys.stdin.read())
if not m:
    raise SystemExit("tile not found: " + sys.argv[1])
x, y, w, h = map(int, m.groups())
print(x + w // 2, y + h // 2)
' "$1"
}

open_panel() {
    # Dismiss any popup left open by the previous check.
    "${ADB[@]}" shell input keyevent KEYCODE_HOME
    sleep 0.2
    "${ADB[@]}" shell input tap 100 400
    sleep 0.2
    "${ADB[@]}" logcat -c
    "${ADB[@]}" shell input tap $((BX + BW / 2)) $((BY + BH / 2))
    sleep 0.35
}

# Volume tile should replace the panel with its own slider popup.
open_panel
read -r VX VY <<<"$(tile_center volume)"
"${ADB[@]}" shell input tap "$VX" "$VY"
sleep 0.4
"${ADB[@]}" logcat -d -s AssistantMenu:I | grep -q "volume popup shown" \
    && echo "PASS: volume slider popup opened" \
    || { echo "FAIL: volume popup did not open"; exit 1; }

# Sound mode tile should show the three mode buttons.
open_panel
read -r RX RY <<<"$(tile_center ringer)"
"${ADB[@]}" shell input tap "$RX" "$RY"
sleep 0.4
LOG=$("${ADB[@]}" logcat -d -s AssistantMenu:I)
echo "$LOG" | grep -q "sound mode popup shown" || { echo "FAIL: sound popup did not open"; exit 1; }
for mode in General Vibrate Mute; do
    echo "$LOG" | grep -q "ringer button ringer:$mode screen=" \
        || { echo "FAIL: $mode button not shown"; exit 1; }
done
echo "PASS: sound mode popup opened with General / Vibrate / Mute"

read -r GX GY GW GH <<<"$(echo "$LOG" | python3 -c '
import re, sys
m = re.search(r"ringer button ringer:General screen=(\d+),(\d+) (\d+)x(\d+)", sys.stdin.read())
if not m:
    raise SystemExit("General button log not found")
print(*m.groups())
')"
"${ADB[@]}" shell input tap $((GX + GW / 2)) $((GY + GH / 2))
sleep 0.4
LOG=$("${ADB[@]}" logcat -d -s AssistantMenu:I)
if echo "$LOG" | grep -q "ringer write 2 result=true"; then
    echo "PASS: General sound mode applied"
    echo "$LOG" | grep -q "sound mode current=Current: General" \
        && echo "PASS: sound mode label refreshes after selection" \
        || { echo "FAIL: sound mode label stayed stale"; exit 1; }
elif echo "$LOG" | grep -q "requesting DND access for sound mode"; then
    echo "PASS: sound mode permission flow opened (permission not granted after fresh install)"
else
    echo "FAIL: General sound mode did nothing"
    exit 1
fi

"${ADB[@]}" exec-out screencap -p > /tmp/opencode/assistant-menu-final.png
echo "Screenshot: /tmp/opencode/assistant-menu-final.png"
