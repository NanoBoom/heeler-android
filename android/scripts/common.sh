# Sourced by every script here. Paths for the Android port's tooling.
# Downloads, native builds and build products go to $WORK (git-ignored).
ANDROID_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
REPO="$(cd "$ANDROID_DIR/.." && pwd)"
WORK="${HEELER_ANDROID_WORK:-$ANDROID_DIR/.work}"
SWIFT_VERSION=6.4.3
TC="${HEELER_SWIFT_TC:-$HOME/Library/Developer/Toolchains/swift-$SWIFT_VERSION-RELEASE.xctoolchain/usr/bin}"
ANDROID_SDK_NAME="swift-$SWIFT_VERSION-RELEASE_android"
MUSL_SDK_NAME="swift-$SWIFT_VERSION-RELEASE_static-linux-0.1.0"
SWIFT_SDKS="${HEELER_SWIFT_SDKS:-$HOME/Library/org.swift.swiftpm/swift-sdks}"
SWIFT_SDK_PATH_ARGS=()
if [ "$SWIFT_SDKS" != "$HOME/Library/org.swift.swiftpm/swift-sdks" ]; then
  SWIFT_SDK_PATH_ARGS=(--swift-sdks-path "$SWIFT_SDKS")
fi
ANDROID_RESOURCES="$SWIFT_SDKS/$ANDROID_SDK_NAME.artifactbundle/swift-android/swift-resources/usr/lib"
MUSL_SYSROOT="$SWIFT_SDKS/$MUSL_SDK_NAME.artifactbundle/$MUSL_SDK_NAME/swift-linux-musl/musl-1.2.5.sdk/aarch64"
ANDROID_TRIPLE=aarch64-unknown-linux-android28
MUSL_TRIPLE=aarch64-swift-linux-musl
# Debian aarch64 with the swift.org toolchain, XCTest and swift-testing (glibc).
LINUX_IMAGE="${HEELER_LINUX_IMAGE:-heeler-swift-linux:$SWIFT_VERSION}"
export ANDROID_NDK_HOME="$WORK/ndk/android-ndk-r30"
NDK_BIN="$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/darwin-x86_64"
ANDROID_SDK="${HEELER_ANDROID_SDK:-$WORK/android-sdk}"
if [ -d "$ANDROID_SDK/build-tools/36.0.0" ]; then
  BUILD_TOOLS="$ANDROID_SDK/build-tools/36.0.0"
elif [ -d "$ANDROID_SDK/build-tools" ]; then
  BUILD_TOOLS="$(find "$ANDROID_SDK/build-tools" -mindepth 1 -maxdepth 1 \( -type d -o -type l \) | sort -V | tail -1)"
else
  BUILD_TOOLS="$ANDROID_SDK/build-tools/36.0.0"
fi
if [ -f "$ANDROID_SDK/platforms/android-36/android.jar" ]; then
  ANDROID_JAR="$ANDROID_SDK/platforms/android-36/android.jar"
else
  ANDROID_JAR="$ANDROID_SDK/platforms/android-35/android.jar"
fi
JDK="${HEELER_JDK:-/opt/homebrew/opt/openjdk@17}"
mkdir -p "$WORK/logs"

# The container test-host.sh runs for a backend (tmux, herdr or core).
# HEELER_TEST_HOST_SUFFIX (for example -usage) names a second set of test
# hosts, so two checkouts can run theirs side by side.
test_host_container() {
  case "$1" in
    tmux) echo "heeler-android-host${HEELER_TEST_HOST_SUFFIX:-}" ;;
    *) echo "heeler-android-$1${HEELER_TEST_HOST_SUFFIX:-}" ;;
  esac
}

# Clang module caches record absolute paths. After the work directory, the NDK
# or the toolchain moves, a stale cache fails the build with "module ... is
# defined in both". Each build directory remembers the paths it was built
# with and drops its module caches when they change.
reset_stale_module_cache() { # build directory
  local stamp="$1/.heeler-paths" want="$WORK|$ANDROID_NDK_HOME|$TC|$SWIFT_SDKS"
  if [ -d "$1" ] && [ "$(cat "$stamp" 2>/dev/null)" != "$want" ]; then
    find "$1" -type d -name ModuleCache -prune -exec rm -rf {} +
  fi
  mkdir -p "$1" && printf '%s' "$want" >"$stamp"
}
