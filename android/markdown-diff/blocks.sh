#!/usr/bin/env bash
# Rerunnable check: ChatMarkdown.blocks(from:) and plainText on Linux musl
# (HeelerPlatformCompat's parser, run in alpine) against macOS (Apple's
# Foundation), over corpus.md, or the corpus given as the first argument. Builds a dump executable inside a copy of
# HeelerKit, since ChatMarkdown is package-internal. Needs colima.
set -euo pipefail
source "$(dirname "$0")/../scripts/common.sh"
HERE="$ANDROID_DIR/markdown-diff"
OUT="$WORK/markdown-diff"
CORPUS="$(cd "$(dirname "${1:-$HERE/corpus.md}")" && pwd)/$(basename "${1:-$HERE/corpus.md}")"
mkdir -p "$OUT"

rsync -a --delete --exclude '.build' "$REPO/Packages/HeelerKit" "$REPO/Packages/HeelerSSH" "$WORK/pkgs-mdblocks/"
mkdir -p "$WORK/pkgs-mdblocks/HeelerKit/Sources/ChatMarkdownDump"
cp "$HERE/blocks/ChatMarkdownDump.swift" "$WORK/pkgs-mdblocks/HeelerKit/Sources/ChatMarkdownDump/main.swift"
python3 -I - "$WORK/pkgs-mdblocks/HeelerKit/Package.swift" <<'PY'
import sys
path = sys.argv[1]
src = open(path).read()
end = src.rindex("    ]\n)")
target = '''        .executableTarget(
            name: "ChatMarkdownDump",
            dependencies: ["HeelerCore", "HeelerChatCore"],
            swiftSettings: heelerSwiftSettings
        ),
'''
open(path, "w").write(src[:end] + target + src[end:])
PY

reset_stale_module_cache "$WORK/build-mdblocks-linux"
swift build --package-path "$WORK/pkgs-mdblocks/HeelerKit" --scratch-path "$WORK/build-mdblocks-macos" \
  --product ChatMarkdownDump >"$WORK/logs/mdblocks-macos.log" 2>&1
"$TC/swift" build --build-system native --package-path "$WORK/pkgs-mdblocks/HeelerKit" --scratch-path "$WORK/build-mdblocks-linux" \
  --swift-sdk "$MUSL_SDK_NAME" --triple "$MUSL_TRIPLE" \
  --product ChatMarkdownDump >"$WORK/logs/mdblocks-linux.log" 2>&1

"$WORK/build-mdblocks-macos/debug/ChatMarkdownDump" "$CORPUS" >"$OUT/blocks-apple.txt"
docker run --rm -v "$WORK/build-mdblocks-linux/aarch64-swift-linux-musl/debug:/dump:ro" \
  -v "$(dirname "$CORPUS"):/corpus:ro" alpine:3.20 \
  /dump/ChatMarkdownDump "/corpus/$(basename "$CORPUS")" >"$OUT/blocks-compat.txt"

cases=$(grep -c '^=== ' "$OUT/blocks-apple.txt")
# Known: corelibs URL(string:) percent-encodes a non-ASCII host where Apple's
# applies IDNA (punycode, 。 to .). Anything else is a regression.
diff "$OUT/blocks-apple.txt" "$OUT/blocks-compat.txt" >"$OUT/blocks.diff" || true
if [ ! -s "$OUT/blocks.diff" ] || cmp -s "$OUT/blocks.diff" "$HERE/known-blocks.diff"; then
  echo "PASS: $cases cases, identical blocks (apart from known URL host differences)"
else
  cat "$OUT/blocks.diff"; echo "FAIL: blocks differ ($cases cases)"; exit 1
fi
