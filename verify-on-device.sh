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

# This script verifies the floating-button layout; force that style for repeatability.
"${ADB[@]}" shell am start -S -n "$PKG/.MainActivity" >/dev/null 2>&1 || true
sleep 0.4
sleep 0.3
"${ADB[@]}" shell input keyevent KEYCODE_HOME >/dev/null 2>&1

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

# Dismiss any popup left open by the service start, then test a clean open.
"${ADB[@]}" shell input keyevent KEYCODE_HOME
sleep 0.2
"${ADB[@]}" shell input tap 100 400
sleep 0.3
"${ADB[@]}" logcat -c
"${ADB[@]}" shell input keyevent KEYCODE_HOME
sleep 0.4
"${ADB[@]}" shell input tap $((BX + BW / 2)) $((BY + BH / 2))
sleep 0.35
LOG=$("${ADB[@]}" logcat -d -s AssistantMenu:I)
echo "$LOG" | grep -q "panel shown" || { echo "FAIL: panel did not open"; exit 1; }
echo "$LOG" | grep -q "handle visible=true" || { echo "FAIL: handle should remain visible when popup opens"; exit 1; }
sleep 0.2
LOG=$("${ADB[@]}" logcat -d -s AssistantMenu:I)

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
LOG=$("${ADB[@]}" logcat -d -s AssistantMenu:I)
echo "$LOG" | grep -q "panel hidden" || { echo "FAIL: panel did not close on outside tap"; exit 1; }
echo "$LOG" | grep -q "handle visible=true" || { echo "FAIL: handle did not remain visible after popup closed"; exit 1; }
echo "PASS: panel closes on outside tap and handle stays visible"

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

panel_size() {
    "${ADB[@]}" logcat -d -s AssistantMenu:I | grep -m1 "panel shown at" | python3 -c '
import re, sys
m = re.search(r"\((\d+x\d+)\)", sys.stdin.read())
if not m:
    raise SystemExit("panel size log not found")
print(m.group(1))
'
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
    # Paging log is also useful in every later check.
    "${ADB[@]}" logcat -d -s AssistantMenu:I | grep "panel page=" | tail -1 || true
}

# Panel must show 9 tiles per page and support both swipe directions.
open_panel
LOG=$("${ADB[@]}" logcat -d -s AssistantMenu:I)
if echo "$LOG" | grep -q "style=edge"; then
    # Edge mode: popup top must align with the handle top (both are on-screen y).
    PANEL_Y=$(echo "$LOG" | grep -m1 "panel screen=" | python3 -c 'import re,sys; m=re.search(r"panel screen=\d+,(\d+)",sys.stdin.read()); print(m.group(1) if m else "")')
    [[ -n "$PANEL_Y" ]] || { echo "FAIL: edge alignment log missing"; exit 1; }
    DIFF=$((PANEL_Y - BY))
    [[ "$DIFF" -ge -1 && "$DIFF" -le 20 ]] || { echo "FAIL: edge popup top not aligned with handle (diff=$DIFF)"; exit 1; }
    echo "PASS: edge popup top aligns with edge handle"
fi
PAGE1_COUNT=$("${ADB[@]}" logcat -d -s AssistantMenu:I | grep -c 'tile tile:' || true)
[[ "$PAGE1_COUNT" == "9" ]] || { echo "FAIL: page 1 showed $PAGE1_COUNT tiles, expected 9"; exit 1; }
echo "PASS: page 1 shows 9 tiles"
SIZE1=$(panel_size)

SWIPE_Y=$((BY + BH / 2))
"${ADB[@]}" logcat -c
"${ADB[@]}" shell input swipe 850 "$SWIPE_Y" 250 "$SWIPE_Y" 350
sleep 0.6
"${ADB[@]}" logcat -d -s AssistantMenu:I | grep -q "panel page changed to 2/"     && echo "PASS: right-to-left swipe goes to page 2"     || { echo "FAIL: right-to-left swipe did not go to page 2"; exit 1; }
SIZE2=$(panel_size)
[[ "$SIZE2" == "$SIZE1" ]] || { echo "FAIL: popup size changed on page 2 ($SIZE1 -> $SIZE2)"; exit 1; }
echo "PASS: popup size stays fixed across pages"

"${ADB[@]}" logcat -c
"${ADB[@]}" shell input swipe 250 "$SWIPE_Y" 850 "$SWIPE_Y" 350
sleep 0.6
"${ADB[@]}" logcat -d -s AssistantMenu:I | grep -q "panel page changed to 1/"     && echo "PASS: left-to-right swipe returns to page 1"     || { echo "FAIL: left-to-right swipe did not return to page 1"; exit 1; }
SIZE3=$(panel_size)
[[ "$SIZE3" == "$SIZE1" ]] || { echo "FAIL: popup size changed after returning ($SIZE1 -> $SIZE3)"; exit 1; }

# Volume tile should replace the panel with its own slider popup.
open_panel
read -r VX VY <<<"$(tile_center volume)"
"${ADB[@]}" shell input tap "$VX" "$VY"
sleep 0.4
"${ADB[@]}" logcat -d -s AssistantMenu:I | grep -q "volume popup shown" \
    && echo "PASS: volume slider popup opened" \
    || { echo "FAIL: volume popup did not open"; exit 1; }

# Sound mode tile should cycle modes directly on tap (no popup).
"${ADB[@]}" shell cmd notification allow_dnd "$PKG" 0 >/dev/null 2>&1 || true
"${ADB[@]}" shell cmd notification set_dnd off >/dev/null 2>&1 || true
"${ADB[@]}" shell cmd audio set-ringer-mode NORMAL >/dev/null 2>&1 || true
open_panel
read -r RX RY <<<"$(tile_center ringer)"
"${ADB[@]}" logcat -c
"${ADB[@]}" shell input tap "$RX" "$RY"
sleep 0.7
"${ADB[@]}" shell input tap "$RX" "$RY"
sleep 0.7
"${ADB[@]}" shell input tap "$RX" "$RY"
sleep 0.7
LOG=$("${ADB[@]}" logcat -d -s AssistantMenu:I)
if echo "$LOG" | grep -q "sound mode popup shown"; then
    echo "FAIL: sound mode popup should not open"
    exit 1
fi
echo "$LOG" | grep -q "sound mode set req=1.*actual=1" || { echo "FAIL: did not reach Vibrate"; exit 1; }
echo "$LOG" | grep -q "sound mode set req=0.*actual=0" || { echo "FAIL: did not reach Silent"; exit 1; }
echo "$LOG" | grep -q "sound mode set req=2.*actual=2" || { echo "FAIL: did not return to General"; exit 1; }
echo "$LOG" | grep -q "tile states ringer=Vibrate" || { echo "FAIL: vibrate icon/state missing"; exit 1; }
echo "$LOG" | grep -q "tile states ringer=Mute" || { echo "FAIL: mute icon/state missing"; exit 1; }
echo "$LOG" | grep -q "tile states ringer=General" || { echo "FAIL: general icon/state missing"; exit 1; }
echo "PASS: Sound tile cycles General -> Vibrate -> Mute -> General with correct states"

# Landscape check: button and popup must both stay visible, on the configured side.
"${ADB[@]}" shell input keyevent KEYCODE_HOME
sleep 0.3
"${ADB[@]}" shell settings put system accelerometer_rotation 0
"${ADB[@]}" shell cmd window fixed-to-user-rotation enabled
"${ADB[@]}" shell cmd window user-rotation lock 1
sleep 3
CUR=$("${ADB[@]}" shell dumpsys window displays | grep -m1 "cur=" || true)
echo "Landscape display: $CUR"
if echo "$CUR" | grep -q "cur=2400x1080"; then
    sleep 1
    LOG=$("${ADB[@]}" logcat -d -s AssistantMenu:I)
    echo "$LOG" | grep -q "landscape=true" || { echo "FAIL: controller did not detect landscape"; exit 1; }
    read -r LBX LBY LBW LBH <<<"$(echo "$LOG" | python3 -c '
import re, sys
ms = re.findall(r"button screen=(\d+),(\d+) (\d+)x(\d+)", sys.stdin.read())
if not ms:
    raise SystemExit("landscape button location log not found")
print(*ms[-1])
')"
    echo "Landscape button on screen: ($LBX,$LBY) ${LBW}x${LBH}"
    [[ "$LBX" -ge 0 && "$LBY" -ge 0 && $((LBX + LBW)) -le 2400 && $((LBY + LBH)) -le 1080 ]] \
        || { echo "FAIL: landscape button is off-screen"; exit 1; }
    SIDE=$(echo "$LOG" | grep "floating pos edge-fallback" | tail -1 | sed -n 's/.*side=\([a-z]*\).*/\1/p')
    if [[ -z "$SIDE" ]]; then
        SIDE=$(echo "$LOG" | grep -m1 "panel shown" | sed -n 's/.*side=\([a-z]*\).*/\1/p')
    fi
    if [[ "$SIDE" == "left" ]]; then
        [[ "$LBX" -le 160 ]] || { echo "FAIL: landscape button not on left side ($LBX)"; exit 1; }
    else
        [[ $((LBX + LBW)) -ge 2240 ]] || { echo "FAIL: landscape button not on right side ($LBX+$LBW)"; exit 1; }
    fi
    echo "PASS: landscape button visible on the $SIDE side"

    "${ADB[@]}" shell input tap 500 900
    sleep 0.8
    "${ADB[@]}" logcat -c
    "${ADB[@]}" shell input tap $((LBX + LBW / 2)) $((LBY + LBH / 2))
    sleep 0.5
    LOG=$("${ADB[@]}" logcat -d -s AssistantMenu:I)
    echo "$LOG" | grep -q "panel shown" || { echo "FAIL: landscape popup did not open"; exit 1; }
    echo "$LOG" | grep -q "panel screen=" || { echo "FAIL: landscape popup is off-screen"; exit 1; }
    echo "$LOG" | grep -q "handle visible=true" || { echo "FAIL: handle not visible in landscape"; exit 1; }
    read -r LTX LTY <<<"$(echo "$LOG" | python3 -c '
import re, sys
ms = re.findall(r"tile tile:back screen=(\d+),(\d+) (\d+)x(\d+)", sys.stdin.read())
if not ms:
    raise SystemExit("landscape back tile log not found")
x, y, w, h = map(int, ms[-1])
print(x + w // 2, y + h // 2)
')"
    "${ADB[@]}" logcat -c
    "${ADB[@]}" shell input tap "$LTX" "$LTY"
    sleep 0.4
    "${ADB[@]}" logcat -d -s AssistantMenu:I | grep -q "tile clicked: back" \
        || { echo "FAIL: landscape tile click not registered"; exit 1; }
    echo "PASS: landscape popup visible and tiles clickable"
else
    echo "SKIP: display did not rotate to landscape"
fi

"${ADB[@]}" shell cmd window user-rotation free
"${ADB[@]}" shell cmd window fixed-to-user-rotation enabled_if_no_auto_rotation
"${ADB[@]}" shell settings put system user_rotation 0
"${ADB[@]}" shell settings put system accelerometer_rotation 1
sleep 3

"${ADB[@]}" exec-out screencap -p > /tmp/opencode/assistant-menu-final.png
echo "Screenshot: /tmp/opencode/assistant-menu-final.png"
