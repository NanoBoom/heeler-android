#!/usr/bin/env bash
# Runs HeelerAndroidTests (android/BRIDGE.md) on Linux glibc against the test
# host: starts it with test-host.sh, then runs the tests in the Linux image
# on the test host's docker network.
# usage: test-bridge.sh                      every HeelerAndroidTests test
#        test-bridge.sh --filter NAME        other swift test arguments instead
# Log: $WORK/logs/linux-tests-HeelerKit.log
set -euo pipefail
source "$(dirname "$0")/common.sh"
"$ANDROID_DIR/scripts/test-host.sh" start >/dev/null
KEY="$(docker exec heeler-android-host ssh-keygen -lf /etc/ssh/ssh_host_ed25519_key.pub | awk '{print $2}')"
export PACKAGES=HeelerKit
export DOCKER_ARGS="--network heeler-android -e HEELER_ANDROID_TEST_HOST=heeler-android-host -e HEELER_ANDROID_TEST_PORT=22 -e HEELER_ANDROID_TEST_HOST_KEY=$KEY"
[ $# -gt 0 ] || set -- --filter HeelerAndroidTests
exec "$ANDROID_DIR/scripts/test-linux.sh" "$@"
