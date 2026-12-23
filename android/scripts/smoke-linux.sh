#!/usr/bin/env bash
# Checks the ported HeelerSSH off Apple platforms: built for Linux musl, run in
# a container against OpenSSH. DNS by hostname, handshake, password auth, exec,
# and a Herdr-style direct-streamlocal exchange. Needs docker (colima works).
set -euo pipefail
source "$(dirname "$0")/common.sh"
"$ANDROID_DIR/scripts/prepare-packages.sh" musl "$WORK/pkgs-musl"
reset_stale_module_cache "$WORK/build-smoke-musl"
HEELER_ANDROID_PKGS="$WORK/pkgs-musl" "$TC/swift" build --build-system native \
  --package-path "$ANDROID_DIR/smoke" --scratch-path "$WORK/build-smoke-musl" \
  "${SWIFT_SDK_PATH_ARGS[@]+"${SWIFT_SDK_PATH_ARGS[@]}"}" --swift-sdk "$MUSL_SDK_NAME" --triple "$MUSL_TRIPLE" >"$WORK/logs/smoke-musl.log" 2>&1
BIN="$WORK/build-smoke-musl/$MUSL_TRIPLE/debug"
trap '"$ANDROID_DIR/scripts/sshd-container.sh" stop' EXIT
"$ANDROID_DIR/scripts/sshd-container.sh" start
output="$(docker run --rm -t --network heeler-smoke -v "$BIN:/smoke:ro" alpine:3.20 \
  /smoke/heeler-ssh-smoke heeler-sshd 22 heeler smoke-pass /tmp/herdr-mock.sock 2>&1 | tr -d '\r')"
echo "$output" | grep -v '<unknown>'
echo "$output" | grep -q 'streamlocal response: {"echo":{"id":1,"method":"ping"}}' && echo PASS || { echo FAIL; exit 1; }
