#!/usr/bin/env bash
# Builds the Android app in android/app: the Swift core first (build-jni.sh,
# into .work/jniLibs), the Host Helper's archive (pack-helper.py) and i18n
# dictionaries (pack-i18n.py) into .work/assets, then Gradle.
# usage: build-app.sh [debug|release]     SKIP_JNI=1 reuses the last Swift build
# Output: android/app/app/build/outputs/apk/<variant>/
set -euo pipefail
source "$(dirname "$0")/common.sh"
case "${1:-debug}" in
  debug) TASK=assembleDebug ;;
  release) TASK=assembleRelease ;;
  *) echo "usage: build-app.sh [debug|release]" >&2; exit 2 ;;
esac
if [ "${SKIP_JNI:-0}" != 1 ] && [ -x "$ANDROID_DIR/scripts/build-jni.sh" ]; then
  "$ANDROID_DIR/scripts/build-jni.sh"
fi
export JAVA_HOME="$JDK" GRADLE_USER_HOME="$WORK/gradle-home"
printf 'sdk.dir=%s\n' "$WORK/android-sdk" >"$ANDROID_DIR/app/local.properties"
# Google's build-tools zip unpacks as android-15; AGP looks for its version.
[ -e "$WORK/android-sdk/build-tools/35.0.0" ] || ln -s android-15 "$WORK/android-sdk/build-tools/35.0.0"
[ -f "$WORK/jniLibs/arm64-v8a/libheelerandroid.so" ] ||
  { echo "no $WORK/jniLibs/arm64-v8a/libheelerandroid.so; run build-jni.sh" >&2; exit 1; }
# The Host Helper's files, packed as the iOS app packs them.
python3 -I "$ANDROID_DIR/scripts/pack-helper.py" "$WORK/assets" >/dev/null
python3 -I "$ANDROID_DIR/scripts/pack-i18n.py" "$WORK/assets" >/dev/null
(cd "$ANDROID_DIR/app" && ./gradlew --no-daemon -q "-PheelerJniLibs=$WORK/jniLibs" "-PheelerAssets=$WORK/assets" "$TASK") >"$WORK/logs/gradle-$TASK.log" 2>&1 || {
  grep -E '^e: |What went wrong|error:' -A3 "$WORK/logs/gradle-$TASK.log" | head -30
  echo "gradle $TASK failed; log: $WORK/logs/gradle-$TASK.log" >&2
  exit 1
}
# An APK without the Swift core installs fine and crashes on launch: refuse it.
VARIANT_DIR=$(printf '%s' "${TASK#assemble}" | tr '[:upper:]' '[:lower:]')
for apk in "$ANDROID_DIR"/app/app/build/outputs/apk/"$VARIANT_DIR"/*.apk; do
  # unzip lists the one entry or fails; a pipe into grep -q would break under pipefail.
  unzip -Z1 "$apk" lib/arm64-v8a/libheelerandroid.so >/dev/null 2>&1 ||
    { echo "$apk has no libheelerandroid.so" >&2; exit 1; }
  unzip -Z1 "$apk" assets/helper.zlib >/dev/null 2>&1 || { echo "$apk has no assets/helper.zlib" >&2; exit 1; }
  unzip -Z1 "$apk" assets/i18n/zh-Hans.json >/dev/null 2>&1 || { echo "$apk has no assets/i18n/zh-Hans.json" >&2; exit 1; }
done
ls -l "$ANDROID_DIR"/app/app/build/outputs/apk/*/*.apk
