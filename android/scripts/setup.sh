#!/usr/bin/env bash
# Installs what the Android port's builds need, skipping anything present:
# the swift.org toolchain (per user, next to Xcode's), the Swift SDKs for
# Android and static Linux, Android NDK r30, and build-tools/platform 35.
set -euo pipefail
source "$(dirname "$0")/common.sh"
DL="$WORK/downloads"; mkdir -p "$DL"
SWIFT_DL="https://download.swift.org/swift-$SWIFT_VERSION-release"
GOOGLE="https://dl.google.com/android/repository"

if [ ! -x "$TC/swift" ]; then
  curl -fSL -o "$DL/swift.pkg" "$SWIFT_DL/xcode/swift-$SWIFT_VERSION-RELEASE/swift-$SWIFT_VERSION-RELEASE-osx.pkg"
  pkgutil --check-signature "$DL/swift.pkg" | grep -q 'Swift Open Source'
  installer -pkg "$DL/swift.pkg" -target CurrentUserHomeDirectory
fi
if [ "$SWIFT_SDKS" != "$HOME/Library/org.swift.swiftpm/swift-sdks" ]; then
  mkdir -p "$SWIFT_SDKS"
fi
if ! "$TC/swift" sdk list "${SWIFT_SDK_PATH_ARGS[@]+"${SWIFT_SDK_PATH_ARGS[@]}"}" | grep -qx "$ANDROID_SDK_NAME"; then
  "$TC/swift" sdk install "${SWIFT_SDK_PATH_ARGS[@]+"${SWIFT_SDK_PATH_ARGS[@]}"}" "$SWIFT_DL/android-sdk/swift-$SWIFT_VERSION-RELEASE/${ANDROID_SDK_NAME}.artifactbundle.tar.gz" \
    --checksum a78839edf4ec161e03b9f1e22a0ef94e565ece3f3ce5c03e3c79246c6b71f0a9
fi
if ! "$TC/swift" sdk list "${SWIFT_SDK_PATH_ARGS[@]+"${SWIFT_SDK_PATH_ARGS[@]}"}" | grep -qx "$MUSL_SDK_NAME"; then
  curl -fSL -o "$DL/musl.tar.gz" "$SWIFT_DL/static-sdk/swift-$SWIFT_VERSION-RELEASE/${MUSL_SDK_NAME}.artifactbundle.tar.gz"
  "$TC/swift" sdk install "${SWIFT_SDK_PATH_ARGS[@]+"${SWIFT_SDK_PATH_ARGS[@]}"}" "$DL/musl.tar.gz" --checksum 529e6982974de78793c8348c1459105a772f54b464a51edf074e5b9c4bfe7c73
fi
if [ ! -d "$ANDROID_NDK_HOME" ]; then
  curl -fSL -o "$DL/ndk.zip" "$GOOGLE/android-ndk-r30-darwin.zip"
  mkdir -p "$WORK/ndk" && unzip -q "$DL/ndk.zip" -d "$WORK/ndk"
fi
# The SDK finds the NDK's sysroot through links its own script makes.
[ -e "$SWIFT_SDKS/$ANDROID_SDK_NAME.artifactbundle/swift-android/ndk-sysroot/usr/include" ] ||
  bash "$SWIFT_SDKS/$ANDROID_SDK_NAME.artifactbundle/swift-android/scripts/setup-android-sdk.sh"
fetch_google() { # zip sha1 destination
  [ -d "$3" ] && return
  curl -fSL -o "$DL/$1" "$GOOGLE/$1"
  echo "$2  $DL/$1" | shasum -a 1 -c - >/dev/null
  mkdir -p "$(dirname "$3")" && unzip -q "$DL/$1" -d "$(dirname "$3")"
}
fetch_google platform-35_r02.zip 0bb560a90a7a2cbd0dd8348224d518b638fe7949 "$WORK/android-sdk/platforms/android-35"
fetch_google build-tools_r35_macosx.zip 93ab8ce91230e067b5add4bfa79919c52b27f072 "$BUILD_TOOLS"
[ -x "$JDK/bin/javac" ] || echo "note: the spike app needs a JDK 17 at \$HEELER_JDK (brew install openjdk@17)"
echo "ready: $("$TC/swift" --version 2>&1 | head -1)"
