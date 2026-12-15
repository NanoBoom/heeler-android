#!/usr/bin/env bash
# Copies Packages/HeelerKit and Packages/HeelerSSH into a build directory and
# swaps HeelerSSH's Apple xcframework binary targets for C targets over the
# native build from build-native.sh. The repository itself stays untouched.
# usage: prepare-packages.sh android|musl|linux DEST
set -euo pipefail
source "$(dirname "$0")/common.sh"
case "${1:?android, musl or linux}" in
  android) NATIVE="$WORK/native/android-arm64" ;;
  musl) NATIVE="$WORK/native/linux-musl-aarch64" ;;
  linux) NATIVE="$WORK/native/linux-gnu-aarch64" ;;
esac
DEST="${2:?destination}"
mkdir -p "$DEST"
rsync -a --delete --exclude '.build' --exclude 'Artifacts/*.xcframework' \
  "$REPO/Packages/HeelerKit" "$REPO/Packages/HeelerSSH" "$DEST/"
SSH="$DEST/HeelerSSH"
# Outside Sources/, which keeps the repository's files only (a HeelerKit test
# scans it for private key entry points that libssh2's headers declare).
TARGETS="$SSH/NativeTargets"
for mod in CLibSSH2 COpenSSL; do
  mkdir -p "$TARGETS/$mod/include/$mod"
  echo "// placeholder so SwiftPM treats $mod as a C target" >"$TARGETS/$mod/shim.c"
  printf 'module %s [system] {\n    umbrella header "%s/%s.h"\n    export *\n}\n' "$mod" "$mod" "$mod" \
    >"$TARGETS/$mod/include/module.modulemap"
done
cp "$NATIVE"/include/libssh2*.h "$SSH/NativeSupport/CLibSSH2.h" "$TARGETS/CLibSSH2/include/CLibSSH2/"
cp -R "$NATIVE/include/openssl" "$TARGETS/COpenSSL/include/"
cp "$SSH/NativeSupport/COpenSSL.h" "$TARGETS/COpenSSL/include/COpenSSL/"
# libssh2 links the libcrypto the SDK ships (BoringSSL on Android, OpenSSL in
# the musl sysroot, the system OpenSSL on glibc), the same one FoundationNetworking uses.
python3 -I - "$SSH/Package.swift" "$NATIVE/lib/libssh2.a" <<'PY'
import re, sys
path, ssh2 = sys.argv[1:]
src = open(path).read()
src, n = re.subn(r'\.binaryTarget\(\s*name: "(\w+)",\s*path: "[^"]+"\s*\)', r'.target(name: "\1", path: "NativeTargets/\1")', src)
assert n == 2, n
old = 'linkerSettings: [.linkedLibrary("z")]'
assert old in src
src = src.replace(old, f'linkerSettings: [.linkedLibrary("z"), .unsafeFlags(["{ssh2}", "-lcrypto"])]')
open(path, "w").write(src)
PY
