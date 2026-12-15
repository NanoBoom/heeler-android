#!/usr/bin/env bash
# Runs HeelerAndroidTests (android/BRIDGE.md) on Linux glibc against the test
# host, once per backend: starts its host with test-host.sh, then runs the
# tests in the Linux image on the test host's docker network. Each backend
# gets a process of its own, as each phone runs one bridge.
# usage: test-bridge.sh                      every HeelerAndroidTests test
#        test-bridge.sh --filter NAME        other swift test arguments instead
#        BACKENDS=herdr test-bridge.sh       some backends (default: tmux herdr core)
# Logs: $WORK/logs/linux-tests-HeelerKit-<backend>.log
set -euo pipefail
source "$(dirname "$0")/common.sh"
[ $# -gt 0 ] || set -- --filter HeelerAndroidTests
status=0
for backend in ${BACKENDS:-tmux herdr core}; do
  "$ANDROID_DIR/scripts/test-host.sh" start "$backend" >/dev/null
  name="$(test_host_container "$backend")"
  key="$(docker exec "$name" ssh-keygen -lf /etc/ssh/ssh_host_ed25519_key.pub | awk '{print $2}')"
  echo "== $backend"
  PACKAGES=HeelerKit LOG_TAG="$backend" DOCKER_ARGS="--network heeler-android -e HEELER_ANDROID_TEST_BACKEND=$backend \
-e HEELER_ANDROID_TEST_HOST=$name -e HEELER_ANDROID_TEST_PORT=22 -e HEELER_ANDROID_TEST_HOST_KEY=$key" \
    "$ANDROID_DIR/scripts/test-linux.sh" "$@" || status=1
done
exit $status
