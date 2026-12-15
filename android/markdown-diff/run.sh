#!/usr/bin/env bash
# Rerunnable check: HeelerPlatformCompat's AttributedString(markdown:) (Linux
# musl, run in alpine) against Apple's Foundation (macOS), run for run, over
# corpus.md. Prints the diff and exits 1 when the dumps differ. Needs colima.
set -euo pipefail
source "$(dirname "$0")/../scripts/common.sh"
HERE="$ANDROID_DIR/markdown-diff"
OUT="$WORK/markdown-diff"
CORPUS="$(cd "$(dirname "${1:-$HERE/corpus.md}")" && pwd)/$(basename "${1:-$HERE/corpus.md}")"
mkdir -p "$OUT"

reset_stale_module_cache "$WORK/build-markdown-diff-linux"
swift build --package-path "$HERE" --scratch-path "$WORK/build-markdown-diff-macos" -c release \
  >"$WORK/logs/markdown-diff-macos.log" 2>&1
"$TC/swift" build --package-path "$HERE" --scratch-path "$WORK/build-markdown-diff-linux" \
  --swift-sdk "$MUSL_SDK_NAME" --triple "$MUSL_TRIPLE" \
  >"$WORK/logs/markdown-diff-linux.log" 2>&1

"$WORK/build-markdown-diff-macos/release/Dump" "$CORPUS" >"$OUT/apple.txt"
docker run --rm -v "$WORK/build-markdown-diff-linux/debug:/dump:ro" -v "$(dirname "$CORPUS"):/corpus:ro" \
  alpine:3.20 /dump/Dump "/corpus/$(basename "$CORPUS")" >"$OUT/compat.txt"

cases=$(grep -c '^=== ' "$OUT/apple.txt")
# Known: corelibs URL(string:) percent-encodes a non-ASCII host where Apple's
# applies IDNA (punycode, 。 to .). Anything else is a regression.
diff "$OUT/apple.txt" "$OUT/compat.txt" >"$OUT/runs.diff" || true
if [ ! -s "$OUT/runs.diff" ] || cmp -s "$OUT/runs.diff" "$HERE/known-runs.diff"; then
  echo "PASS: $cases cases, identical runs (apart from known URL host differences)"
else
  cat "$OUT/runs.diff"; echo "FAIL: runs differ ($cases cases)"; exit 1
fi
