#!/usr/bin/env bash
# Installs the spike APK on the connected phone, launches it, and checks that
# Heeler's Swift core works inside an app process: @MainActor work on the UI
# thread (the main-queue Looper hook), Chat's Markdown parser,
# the smoke-linux.sh SSH steps and a URLSession request, reported to logcat
# (tag HeelerSpike) and on screen.
# Uninstalls the app afterwards.
set -euo pipefail
source "$(dirname "$0")/common.sh"
APK="$WORK/build-apk/heeler-spike.apk"
SHOT="$WORK/logs/apk-smoke.png"
HTTP_DIR="$(mktemp -d)"; echo heeler-http-ok >"$HTTP_DIR/heeler-http-check.txt"
/usr/bin/python3 -m http.server 8088 --bind 127.0.0.1 --directory "$HTTP_DIR" >/dev/null 2>&1 &
HTTP_PID=$!
cleanup() {
  kill "$HTTP_PID" >/dev/null 2>&1 && wait "$HTTP_PID" 2>/dev/null || true
  adb reverse --remove tcp:8088 >/dev/null 2>&1 || true
  adb shell am force-stop dev.heeler.spike >/dev/null 2>&1 || true
  adb uninstall dev.heeler.spike >/dev/null 2>&1 || true
  adb reverse --remove tcp:2222 >/dev/null 2>&1 || true
  "$ANDROID_DIR/scripts/sshd-container.sh" stop
}
trap cleanup EXIT
"$ANDROID_DIR/scripts/sshd-container.sh" start -p 127.0.0.1:2222:22
adb reverse tcp:2222 tcp:2222 >/dev/null
adb reverse tcp:8088 tcp:8088 >/dev/null
adb install -r "$APK" >/dev/null
adb logcat -c
adb shell am start -W -n dev.heeler.spike/.MainActivity >/dev/null
for _ in $(seq 1 60); do adb logcat -d -s HeelerSpike:I | grep -q 'HeelerSpike' && break; sleep 1; done
sleep 1
adb exec-out screencap -p >"$SHOT"
adb logcat -d -s HeelerSpike:I '*:S' | tail -n +2 | cut -c1-200
echo "screenshot: $SHOT"
adb logcat -d | grep -q 'HeelerSpike: PASS' &&
  adb logcat -d | grep -q 'streamlocal: {"echo":{"id":1,"method":"ping"}}' &&
  adb logcat -d | grep -q 'urlsession 200: heeler-http-ok' &&
  adb logcat -d | grep -q 'markdown: heading(level: 1), listItem' &&
  adb logcat -d | grep -q 'mainactor: ran on the UI thread' && echo PASS || { echo FAIL; exit 1; }
