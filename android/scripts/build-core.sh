#!/usr/bin/env bash
# Cross-compiles one HeelerKit target (default HeelerDomain, which builds every
# core target) and summarizes the errors.
# usage: build-core.sh [TARGET] [--files]          Android arm64
#        PLATFORM=musl build-core.sh [TARGET]       Linux musl aarch64
set -uo pipefail
source "$(dirname "$0")/common.sh"
PLATFORM="${PLATFORM:-android}"
TARGET="${1:-HeelerDomain}"
PKGS="$WORK/pkgs-$PLATFORM"
LOG="$WORK/logs/$PLATFORM-$TARGET.log"
"$ANDROID_DIR/scripts/prepare-packages.sh" "$PLATFORM" "$PKGS" || exit 1
if [ "$PLATFORM" = android ]; then SDK=(--swift-sdk "$ANDROID_SDK_NAME" --triple "$ANDROID_TRIPLE" --static-swift-stdlib)
else SDK=(--swift-sdk "$MUSL_SDK_NAME" --triple "$MUSL_TRIPLE"); fi
# The native build system reports every error in a module, not only the first.
reset_stale_module_cache "$WORK/build-$PLATFORM"
"$TC/swift" build --build-system native --package-path "$PKGS/HeelerKit" --scratch-path "$WORK/build-$PLATFORM" \
  "${SWIFT_SDK_PATH_ARGS[@]+"${SWIFT_SDK_PATH_ARGS[@]}"}" "${SDK[@]}" --target "$TARGET" -Xswiftc -continue-building-after-errors >"$LOG" 2>&1
status=$?
echo "exit $status  log $LOG"
python3 -I "$ANDROID_DIR/scripts/triage.py" "$LOG" "${@:2}"
exit $status
