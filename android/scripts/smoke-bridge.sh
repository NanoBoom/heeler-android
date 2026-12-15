#!/usr/bin/env bash
# Runs libheelerandroid.so through android/BRIDGE.md on the connected device
# or emulator: a Java app (smoke-bridge/, no Gradle) adds the test host over
# adb reverse, types into its shell and chats with its stand-in Claude Code,
# checking that every callback arrives on the main thread. Reports logcat tag
# BridgeSmoke, then uninstalls the app.
# usage: smoke-bridge.sh        uses $WORK/jniLibs from build-jni.sh
set -euo pipefail
source "$(dirname "$0")/common.sh"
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
"$ANDROID_DIR/scripts/test-host.sh" start >/dev/null
adb reverse tcp:2222 tcp:2222 >/dev/null
adb install -r "$OUT/bridge-smoke.apk" >/dev/null
adb logcat -c
adb shell am start -W -n "$PACKAGE/.MainActivity" >/dev/null
status=FAIL
for _ in $(seq 1 90); do
  log="$(adb logcat -d -s BridgeSmoke:I '*:S')"
  if grep -q 'FAIL' <<<"$log"; then break; fi
  if grep -q 'PASS chat' <<<"$log" && grep -q 'PASS terminal' <<<"$log"; then status=PASS; break; fi
  sleep 1
done
adb logcat -d -s BridgeSmoke:I '*:S' | tail -n +2 | cut -c1-200
adb logcat -d -s HeelerCore:I '*:S' | tail -n +2 | cut -c1-200 | tail -5
echo "$status"
[ "$status" = PASS ]
