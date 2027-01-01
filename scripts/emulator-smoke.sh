#!/usr/bin/env bash
# Emulator smoke test (CI): install the debug APK, enable the accessibility service, open a text field with the
# keyboard, and check that the bubble appears, starts, stops and hides. Collects logcat, screenshots and a UI dump.
set -uo pipefail
APK=${1:-app/build/outputs/apk/debug/app-debug.apk}
OUT=${2:-build/emulator}
PKG=app.goftar
SVC=$PKG/app.goftar.service.GoftarAccessibilityService
mkdir -p "$OUT"
fail=0
step() { echo "== $*"; }
shot() { adb exec-out screencap -p > "$OUT/$1.png" || true; }
# The bubble is an accessibility overlay, which uiautomator dump does not list; find it from the window list and
# from Goftar's own log line "[bubble] shown at X,Y size=Ndp".
bubble_bounds() {
  adb shell dumpsys window windows > "$OUT/windows-$1.txt" 2>/dev/null
  if ! grep -qE "Window\{[0-9a-f]+ u0 app\.goftar\}" "$OUT/windows-$1.txt"; then return; fi
  local line; line=$(adb logcat -d -s GoftarDiag:D | grep "\[bubble\] shown at" | tail -1)
  [ -z "$line" ] && return
  local x y dp dens px
  x=$(echo "$line" | sed -E 's/.*shown at ([0-9-]+),([0-9-]+) size=([0-9]+)dp.*/\1/')
  y=$(echo "$line" | sed -E 's/.*shown at ([0-9-]+),([0-9-]+) size=([0-9]+)dp.*/\2/')
  dp=$(echo "$line" | sed -E 's/.*size=([0-9]+)dp.*/\1/')
  dens=$(adb shell wm density | grep -o '[0-9]*' | tail -1)
  px=$(( dp * dens / 160 ))
  echo "bounds=\"[$x,$y][$((x+px)),$((y+px))]\""
}
center() { echo "$1" | sed -E 's/bounds="\[([0-9]+),([0-9]+)\]\[([0-9]+),([0-9]+)\]"/\1 \2 \3 \4/' | awk '{print int(($1+$3)/2), int(($2+$4)/2)}'; }

adb logcat -c
step "install"
adb install -r -g "$APK" || { echo "install failed"; exit 1; }
adb shell appops set $PKG RECORD_AUDIO allow
adb shell pm grant $PKG android.permission.POST_NOTIFICATIONS 2>/dev/null || true
adb shell cmd deviceidle whitelist +$PKG >/dev/null 2>&1 || true

step "start app once (copies models, onboarding)"
adb shell am start -W -n $PKG/.ui.MainActivity
sleep 8
shot 01-app

step "enable accessibility service"
adb shell settings put secure enabled_accessibility_services $SVC
adb shell settings put secure accessibility_enabled 1
sleep 3
adb shell dumpsys accessibility | grep -i goftar | head -5 > "$OUT/a11y.txt"
cat "$OUT/a11y.txt"
grep -qi goftar "$OUT/a11y.txt" || { echo "FAIL: service not bound"; fail=1; }

step "open text field with keyboard"
adb shell am start -W -n $PKG/app.goftar.debug.TestFieldActivity
sleep 4
adb shell input tap 300 150
sleep 4
shot 02-field
B=$(bubble_bounds field)
echo "bubble: $B"
if [ -z "$B" ]; then echo "FAIL: bubble not shown over the keyboard"; fail=1; fi

if [ -n "$B" ]; then
  read -r X Y <<<"$(center "$B")"
  step "tap bubble to start (emulator mic gives silence)"
  T0=$(date +%s%3N); adb shell input tap "$X" "$Y"; T1=$(date +%s%3N)
  echo "tap took $((T1-T0)) ms"
  sleep 5
  shot 03-recording
  adb shell dumpsys window windows | grep -B2 -A12 "app.goftar" | grep -E "Window #|mFrame|frame=|mHasSurface|isVisible|mAttrs" | head -20
  adb shell wm size; adb shell wm density
  step "tap bubble to stop"
  adb shell input tap "$X" "$Y"
  sleep 6
  shot 04-after
  adb logcat -d -s GoftarDiag:D | grep -E "\[dict\]" | tail -20
  adb logcat -d -s GoftarDiag:D | grep -q "\[dict\] start" || { echo "FAIL: tap did not start dictation"; fail=1; }
  adb logcat -d -s GoftarDiag:D | grep -qE "\[dict\] (stop|final|failed)" || { echo "FAIL: second tap did not stop"; fail=1; }
  step "press-and-hold push-to-talk for 3 s"
  adb shell input swipe "$X" "$Y" "$X" "$Y" 3000
  sleep 5
fi

step "hide keyboard: bubble must go away"
adb shell input keyevent KEYCODE_BACK
sleep 3
adb shell dumpsys window windows > "$OUT/windows-hidden.txt" 2>/dev/null
grep -qE "Window\{[0-9a-f]+ u0 app\.goftar\}" "$OUT/windows-hidden.txt" && { echo "FAIL: bubble still shown without keyboard"; fail=1; }

step "ANR / crash check"
adb logcat -d > "$OUT/logcat-full.txt"
adb logcat -d -s GoftarDiag:D GoftarAsr:* GoftarDictation:* AndroidRuntime:E > "$OUT/logcat-goftar.txt"
echo "---- Goftar log ----"; grep -E "GoftarDiag|GoftarAsr|GoftarDictation|AndroidRuntime" "$OUT/logcat-goftar.txt" | cut -c1-220 | tail -80
if grep -qE "ANR in $PKG|FATAL EXCEPTION.*|Process: $PKG" "$OUT/logcat-full.txt"; then
  grep -E -A20 "ANR in $PKG|FATAL EXCEPTION" "$OUT/logcat-full.txt" | head -60
  echo "FAIL: crash or ANR"; fail=1
fi
adb shell dumpsys gfxinfo $PKG > "$OUT/gfxinfo.txt" 2>/dev/null || true
grep -E "Janky frames|90th|99th" "$OUT/gfxinfo.txt" || true
exit $fail
