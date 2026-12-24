#!/usr/bin/env bash
# Runs libheelerandroid.so through android/BRIDGE.md on the connected device
# or emulator: a Java app (smoke-bridge/, no Gradle) adds the test host over
# adb reverse, types into its shell and chats with its stand-in Claude Code,
# checking that every callback arrives on the main thread. Then it kills the
# app and starts it again: the Host must still be there and connect with its
# pinned key. Reports logcat tag BridgeSmoke, then uninstalls the app.
# usage: smoke-bridge.sh [core]   the herdr-core test host (Android supports herdr-core only);
#        uses $WORK/jniLibs from build-jni.sh
set -euo pipefail
source "$(dirname "$0")/common.sh"
BACKEND="${1:-core}"
case "$BACKEND" in
  core) PORT=2225 ;;
  *) echo "usage: $0 [core]  (Android supports herdr-core only)" >&2; exit 2 ;;
esac
APP="$ANDROID_DIR/smoke-bridge"
OUT="$WORK/smoke-bridge"
LIBS="$WORK/jniLibs/arm64-v8a"
PACKAGE=dev.heeler.bridgesmoke
export JAVA_HOME="$JDK" PATH="$JDK/bin:$PATH"
[ -f "$LIBS/libheelerandroid.so" ] || "$ANDROID_DIR/scripts/build-jni.sh"
rm -rf "$OUT" && mkdir -p "$OUT/classes" "$OUT/stage/lib/arm64-v8a"
cp "$LIBS/libheelerandroid.so" "$LIBS/libc++_shared.so" "$OUT/stage/lib/arm64-v8a/"
javac -source 11 -target 11 -Xlint:-options -cp "$ANDROID_JAR" -d "$OUT/classes" $(find "$APP/java" -name '*.java')
"$BUILD_TOOLS/d8" --min-api 28 --lib "$ANDROID_JAR" --output "$OUT/stage" $(find "$OUT/classes" -name '*.class')
"$BUILD_TOOLS/aapt2" link -o "$OUT/base.apk" -I "$ANDROID_JAR" --manifest "$APP/AndroidManifest.xml" \
  --min-sdk-version 28 --target-sdk-version 35 --version-code 1 --version-name 0.1
(cd "$OUT/stage" && zip -qr "$OUT/base.apk" classes.dex lib)
KEY="$WORK/debug.keystore"
[ -f "$KEY" ] || keytool -genkeypair -keystore "$KEY" -storepass android -keypass android \
  -alias debug -keyalg RSA -keysize 2048 -validity 3650 -dname "CN=Heeler Spike Debug" >/dev/null 2>&1
"$BUILD_TOOLS/zipalign" -P 16 -f 4 "$OUT/base.apk" "$OUT/aligned.apk"
"$BUILD_TOOLS/apksigner" sign --ks "$KEY" --ks-pass pass:android --out "$OUT/bridge-smoke.apk" "$OUT/aligned.apk"

cleanup() {
  adb shell am force-stop "$PACKAGE" >/dev/null 2>&1 || true
  adb uninstall "$PACKAGE" >/dev/null 2>&1 || true
  adb reverse --remove tcp:2222 >/dev/null 2>&1 || true
}
trap cleanup EXIT
# A test host that is running stays as it is: something else may be using it.
[ -n "$("$ANDROID_DIR/scripts/test-host.sh" status "$BACKEND")" ] ||
  "$ANDROID_DIR/scripts/test-host.sh" start "$BACKEND" >/dev/null
# The app always dials localhost:2222.
adb reverse tcp:2222 "tcp:$PORT" >/dev/null
adb install -r "$OUT/bridge-smoke.apk" >/dev/null

# The device's clock now: logs are read from here on, never cleared, since
# others may be reading the same device's log.
now() { adb shell "date '+%m-%d %H:%M:%S.%3N'"; }
# Waits until the app logged PASS for each of "$@" since $SINCE, or any FAIL.
verdict() {
  for _ in $(seq 1 90); do
    local log missing=0
    log="$(adb logcat -d -T "$SINCE" -s BridgeSmoke:I '*:S')"
    if grep -q 'FAIL' <<<"$log"; then return 1; fi
    for step in "$@"; do grep -q "PASS $step" <<<"$log" || missing=1; done
    [ $missing = 1 ] || return 0
    sleep 1
  done
  return 1
}
show_log() {
  adb logcat -d -T "$SINCE" -s BridgeSmoke:I '*:S' | grep -v '^-' | cut -c1-200
  adb logcat -d -T "$SINCE" -s HeelerCore:I '*:S' | grep -v '^-' | cut -c1-200 | tail -5
}

SINCE="$(now)"
adb shell am start -W -n "$PACKAGE/.MainActivity" >/dev/null
status=FAIL
if verdict chat terminal; then
  show_log
  # Android kills the process without warning; the next start must find the Host.
  adb shell am force-stop "$PACKAGE"
  SINCE="$(now)"
  adb shell am start -W -n "$PACKAGE/.MainActivity" --ez restarted true >/dev/null
  if verdict restart; then status=PASS; fi
fi
show_log
echo "$status"
[ "$status" = PASS ]
