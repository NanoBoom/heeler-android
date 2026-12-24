#!/usr/bin/env bash
# The smoke-linux.sh check on the connected Android phone, as a command-line
# binary under adb. The phone reaches the test sshd (docker, published on the
# Mac's localhost:2222) through `adb reverse`, and a URLSession request in the
# same binary reaches a local HTTP server the same way.
set -euo pipefail
source "$(dirname "$0")/common.sh"
DIR=/data/local/tmp/heeler-smoke
"$ANDROID_DIR/scripts/prepare-packages.sh" android "$WORK/pkgs-android"
reset_stale_module_cache "$WORK/build-smoke-android"
HEELER_ANDROID_PKGS="$WORK/pkgs-android" "$TC/swift" build --build-system native \
  --package-path "$ANDROID_DIR/smoke-android" --scratch-path "$WORK/build-smoke-android" \
  "${SWIFT_SDK_PATH_ARGS[@]+"${SWIFT_SDK_PATH_ARGS[@]}"}" --swift-sdk "$ANDROID_SDK_NAME" --triple "$ANDROID_TRIPLE" --static-swift-stdlib -Xlinker -lssl \
  >"$WORK/logs/smoke-android.log" 2>&1
HTTP_DIR="$(mktemp -d)"; echo heeler-http-ok >"$HTTP_DIR/heeler-http-check.txt"
/usr/bin/python3 -m http.server 8088 --bind 127.0.0.1 --directory "$HTTP_DIR" >/dev/null 2>&1 &
HTTP_PID=$!
cleanup() {
  kill "$HTTP_PID" >/dev/null 2>&1 && wait "$HTTP_PID" 2>/dev/null || true
  adb reverse --remove tcp:8088 >/dev/null 2>&1 || true
  adb reverse --remove tcp:2222 >/dev/null 2>&1 || true
  adb shell rm -rf "$DIR" >/dev/null 2>&1 || true
  "$ANDROID_DIR/scripts/sshd-container.sh" stop
}
trap cleanup EXIT
"$ANDROID_DIR/scripts/sshd-container.sh" start -p 127.0.0.1:2222:22
echo "device: $(adb shell getprop ro.product.model | tr -d '\r'), Android $(adb shell getprop ro.build.version.release | tr -d '\r')"
adb reverse tcp:2222 tcp:2222 >/dev/null
adb reverse tcp:8088 tcp:8088 >/dev/null
adb shell mkdir -p "$DIR"
adb push "$WORK/build-smoke-android/$ANDROID_TRIPLE/debug/heeler-ssh-smoke" \
  "$NDK_BIN/sysroot/usr/lib/aarch64-linux-android/libc++_shared.so" "$DIR/" >/dev/null
output="$(adb shell "cd $DIR && chmod 755 heeler-ssh-smoke && LD_LIBRARY_PATH=$DIR ./heeler-ssh-smoke localhost 2222 heeler smoke-pass /tmp/herdr-mock.sock http://127.0.0.1:8088/heeler-http-check.txt" 2>&1 | tr -d '\r')"
echo "$output" | grep -v '<unknown>'
echo "$output" | grep -q 'streamlocal response: {"echo":{"id":1,"method":"ping"}}' &&
  echo "$output" | grep -q 'urlsession 200: heeler-http-ok' && echo PASS || { echo FAIL; exit 1; }
