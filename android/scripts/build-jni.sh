#!/usr/bin/env bash
# Builds libheelerandroid.so: HeelerKit's `heelerandroid` product (the whole
# core plus the JNI bridge in android/BRIDGE.md, Swift runtime linked
# statically) for arm64, and copies it with the NDK's libc++_shared.so and
# libtailscale.so (build-overlay-native.sh) to $WORK/jniLibs/arm64-v8a, where
# the Gradle app picks them up.
# usage: build-jni.sh            release build
#        CONFIG=debug build-jni.sh
#        HEELER_SWIFT_JOBS=3 build-jni.sh   fewer parallel jobs
# Log: $WORK/logs/build-jni.log
set -euo pipefail
source "$(dirname "$0")/common.sh"
CONFIG="${CONFIG:-release}"
OUT="$WORK/jniLibs/arm64-v8a"
LOG="$WORK/logs/build-jni.log"
[ -f "$WORK/native/android-arm64/lib/libssh2.a" ] || "$ANDROID_DIR/scripts/build-native.sh" android
TAILSCALE="$WORK/overlay-native/android-arm64"
[ -f "$TAILSCALE/libtailscale.so" ] || "$ANDROID_DIR/scripts/build-overlay-native.sh"
"$ANDROID_DIR/scripts/prepare-packages.sh" android "$WORK/pkgs-android"
# SwiftPM's --static-swift-stdlib does not reach dynamic library products, and
# it points -resource-dir at the shared runtime; point it at swift_static.
# FoundationNetworking's curl needs -lssl, which its autolink omits; -z defs
# makes any symbol still missing a link error instead of a load-time crash.
reset_stale_module_cache "$WORK/build-jni"
if ! "$TC/swift" build --build-system native --package-path "$WORK/pkgs-android/HeelerKit" \
  --scratch-path "$WORK/build-jni" \
  "${SWIFT_SDK_PATH_ARGS[@]+"${SWIFT_SDK_PATH_ARGS[@]}"}" --swift-sdk "$ANDROID_SDK_NAME" --triple "$ANDROID_TRIPLE" --static-swift-stdlib \
  -Xswiftc -static-stdlib -Xswiftc -resource-dir -Xswiftc "$ANDROID_RESOURCES/swift_static-aarch64" \
  -Xlinker -lssl -Xlinker -z -Xlinker defs -Xlinker -L"$TAILSCALE" \
  ${HEELER_SWIFT_JOBS:+-j "$HEELER_SWIFT_JOBS"} --product heelerandroid -c "$CONFIG" >"$LOG" 2>&1; then
  grep -E 'error:' "$LOG" | sort -u | head -20
  echo "build failed, log $LOG" >&2
  exit 1
fi
mkdir -p "$OUT"
"$NDK_BIN/bin/llvm-strip" -o "$OUT/libheelerandroid.so" \
  "$WORK/build-jni/$ANDROID_TRIPLE/$CONFIG/libheelerandroid.so"
cp "$NDK_BIN/sysroot/usr/lib/aarch64-linux-android/libc++_shared.so" "$TAILSCALE/libtailscale.so" "$OUT/"
ls -l "$OUT"
