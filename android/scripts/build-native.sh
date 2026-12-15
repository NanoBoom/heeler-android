#!/usr/bin/env bash
# Builds libssh2 with the pin and flags of Packages/HeelerSSH/Scripts/build-native.sh,
# against the libcrypto the Swift SDK already links for FoundationNetworking, so
# one binary never carries two libcryptos.
# usage: build-native.sh android   libssh2 for Android arm64 on the SDK's BoringSSL
#        build-native.sh musl      libssh2 for Linux musl on the SDK sysroot's OpenSSL
#        build-native.sh linux     libssh2 for Linux glibc aarch64 on the system OpenSSL 3, in $LINUX_IMAGE
set -euo pipefail
source "$(dirname "$0")/common.sh"
KIND="${1:?android, musl or linux}"
SRC="$WORK/native/src"
source "$REPO/Packages/HeelerSSH/Sources.lock"
mkdir -p "$SRC"
fetch() { # name url sha256
  local archive="$SRC/$1.tar.gz"
  [ -f "$archive" ] || curl -fsSL -o "$archive" "$2"
  echo "$3  $archive" | shasum -a 256 -c - >/dev/null
  rm -rf "${SRC:?}/$1" && mkdir -p "$SRC/$1" && tar -xzf "$archive" -C "$SRC/$1" --strip-components 1
}
fetch libssh2 "$LIBSSH2_URL" "$LIBSSH2_SHA256"
LIBSSH2_FLAGS=(-DCMAKE_BUILD_TYPE=Release -DCMAKE_C_FLAGS=-DLIBSSH2_NO_AES_CBC
  -DBUILD_SHARED_LIBS=OFF -DBUILD_STATIC_LIBS=ON -DBUILD_EXAMPLES=OFF -DBUILD_TESTING=OFF
  -DENABLE_ZLIB_COMPRESSION=ON -DENABLE_DEBUG_LOGGING=OFF -DCRYPTO_BACKEND=OpenSSL -DOPENSSL_USE_STATIC_LIBS=TRUE)

if [ "$KIND" = android ]; then
  # The headers must match the BoringSSL the SDK was built with; its SBOM names it.
  BSSL=fips-20220613
  python3 -I - "$SWIFT_SDKS/$ANDROID_SDK_NAME.artifactbundle/sbom.spdx.json" "$BSSL" <<'PY2'
import json, sys
found = [p.get("versionInfo") for p in json.load(open(sys.argv[1]))["packages"] if p.get("name") == "boringssl"]
if found != [sys.argv[2]]:
    sys.exit(f"the SDK links BoringSSL {found}, these headers are {sys.argv[2]}: update BSSL")
PY2
  if [ ! -d "$SRC/boringssl/include/openssl" ]; then
    rm -rf "$SRC/boringssl"
    git clone -q --depth 1 --branch "$BSSL" --filter=blob:none --sparse https://github.com/google/boringssl.git "$SRC/boringssl"
    git -C "$SRC/boringssl" sparse-checkout set include
  fi
  OUT="$WORK/native/android-arm64"; rm -rf "$OUT"; mkdir -p "$OUT/include" "$OUT/lib"
  cmake -S "$SRC/libssh2" -B "$SRC/libssh2-android" -G Ninja \
    -DCMAKE_TOOLCHAIN_FILE="$ANDROID_NDK_HOME/build/cmake/android.toolchain.cmake" \
    -DANDROID_ABI=arm64-v8a -DANDROID_PLATFORM=android-28 -DCMAKE_INSTALL_PREFIX="$OUT" \
    -DOPENSSL_ROOT_DIR="$SRC/boringssl" -DOPENSSL_INCLUDE_DIR="$SRC/boringssl/include" \
    -DOPENSSL_CRYPTO_LIBRARY="$ANDROID_RESOURCES/swift_static-aarch64/android/libcrypto.a" \
    -DCMAKE_FIND_ROOT_PATH_MODE_PACKAGE=BOTH -DCMAKE_FIND_ROOT_PATH="$SRC/boringssl" "${LIBSSH2_FLAGS[@]}" >/dev/null
  cmake --build "$SRC/libssh2-android" --parallel >/dev/null && cmake --install "$SRC/libssh2-android" >/dev/null
  cp -R "$SRC/boringssl/include/openssl" "$OUT/include/"
elif [ "$KIND" = linux ]; then
  OUT="$WORK/native/linux-gnu-aarch64"; rm -rf "$OUT"; mkdir -p "$OUT"
  # Debian keeps OpenSSL's configuration.h under the multiarch include directory.
  # Position-independent, so it links into libheelerandroid.so as on Android.
  docker run --rm -v "$WORK:$WORK" "$LINUX_IMAGE" bash -euc '
    cmake -S "$1/libssh2" -B "$1/libssh2-linux" -G Ninja -DCMAKE_INSTALL_PREFIX="$2" \
      -DCMAKE_POSITION_INDEPENDENT_CODE=ON "${@:3}" >/dev/null
    cmake --build "$1/libssh2-linux" --parallel 2 >/dev/null && cmake --install "$1/libssh2-linux" >/dev/null
    cp -R /usr/include/openssl "$2/include/" && cp /usr/include/aarch64-linux-gnu/openssl/*.h "$2/include/openssl/"
  ' _ "$SRC" "$OUT" "${LIBSSH2_FLAGS[@]}"
else
  OUT="$WORK/native/linux-musl-aarch64"; mkdir -p "$OUT/include" "$OUT/lib"
  cmake -S "$SRC/libssh2" -B "$SRC/libssh2-musl" -G Ninja \
    -DCMAKE_SYSTEM_NAME=Linux -DCMAKE_SYSTEM_PROCESSOR=aarch64 -DCMAKE_C_COMPILER="$TC/clang" \
    -DCMAKE_C_COMPILER_TARGET=aarch64-unknown-linux-musl -DCMAKE_SYSROOT="$MUSL_SYSROOT" \
    -DCMAKE_FIND_ROOT_PATH="$MUSL_SYSROOT" -DCMAKE_FIND_ROOT_PATH_MODE_LIBRARY=ONLY \
    -DCMAKE_FIND_ROOT_PATH_MODE_INCLUDE=ONLY -DCMAKE_FIND_ROOT_PATH_MODE_PACKAGE=ONLY \
    -DCMAKE_FIND_ROOT_PATH_MODE_PROGRAM=NEVER -DCMAKE_TRY_COMPILE_TARGET_TYPE=STATIC_LIBRARY \
    -DCMAKE_INSTALL_PREFIX="$OUT" -DOPENSSL_ROOT_DIR="$MUSL_SYSROOT/usr" "${LIBSSH2_FLAGS[@]}" >/dev/null
  cmake --build "$SRC/libssh2-musl" --parallel >/dev/null && cmake --install "$SRC/libssh2-musl" >/dev/null
  cp -R "$MUSL_SYSROOT/usr/include/openssl" "$OUT/include/"
fi
ls -l "$OUT/lib"/*.a
