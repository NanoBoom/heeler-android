#!/usr/bin/env bash
# Checks NSData `.zlib` both ways between Apple's Foundation (macOS) and
# HeelerPlatformCompat (Linux glibc in the heeler-swift-linux image, same
# corelibs and system zlib API as Android): each side decompresses what the
# other compressed. Needs docker and the image from scripts/linux-image.sh.
set -euo pipefail
source "$(dirname "$0")/../scripts/common.sh"
HERE="$ANDROID_DIR/zlib-interop"
OUT="$WORK/zlib-interop"
COMPAT="$REPO/Packages/HeelerKit/Sources"
rm -rf "$OUT" && mkdir -p "$OUT/data"
xcrun swiftc -O "$HERE/main.swift" -o "$OUT/apple" 2>"$WORK/logs/zlib-interop-apple.log"
"$OUT/apple" compress "$OUT/data" apple
docker run --rm -v "$HERE:/src:ro" -v "$COMPAT:/compat:ro" -v "$OUT:/out" "${HEELER_LINUX_IMAGE:-heeler-swift-linux:6.4.3}" bash -c '
  swiftc -O -I /compat/CZlib -module-name ZlibInterop /compat/HeelerPlatformCompat/Compression.swift /src/main.swift -o /tmp/compat 2>/dev/null &&
  /tmp/compat compress /out/data compat && /tmp/compat check /out/data apple'
"$OUT/apple" check "$OUT/data" compat
echo PASS
