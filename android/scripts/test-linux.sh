#!/usr/bin/env bash
# Runs HeelerSSH's and HeelerKit's own unit tests on Linux glibc aarch64 (the
# corelibs Foundation Android uses) in $LINUX_IMAGE, on a copy of the packages
# with libssh2 built from the pin. Build products stay in a docker volume.
# usage: test-linux.sh [swift test args]            both packages
#        PACKAGES=HeelerKit test-linux.sh --filter HeelerCoreTests
#        DOCKER_ARGS="--network x -e A=b" test-linux.sh   extra docker run arguments
#        HEELER_LINUX_TESTS_VOLUME=name test-linux.sh      build products in another volume
#                                                         (default heeler-linux-tests)
# Logs: $WORK/logs/linux-tests-<package>[-$LOG_TAG].log. Exits non-zero if any run fails.
set -uo pipefail
source "$(dirname "$0")/common.sh"
# Tests find fixtures from #filePath up at the repository root, so the copy
# keeps the repository's layout and the fixtures they read.
ROOT="$WORK/linux-repo"
PKGS="$ROOT/Packages"
[ -f "$WORK/native/linux-gnu-aarch64/lib/libssh2.a" ] || "$ANDROID_DIR/scripts/build-native.sh" linux || exit 1
"$ANDROID_DIR/scripts/prepare-packages.sh" linux "$PKGS" || exit 1
(cd "$REPO" && rsync -aR --delete --exclude node_modules plugin integrations Tests/HeelerTests/ChatFixtures "$ROOT/") || exit 1
# A work directory whose native/ links to another one (shared prebuilt
# libraries) needs the link's target mounted too, read-only.
NATIVE_MOUNT=""
if [ -L "$WORK/native" ]; then
  NATIVE_REAL="$(cd "$WORK/native" && pwd -P)"
  NATIVE_MOUNT="-v $NATIVE_REAL:$NATIVE_REAL:ro"
fi
status=0
for pkg in ${PACKAGES:-HeelerSSH HeelerKit}; do
  log="$WORK/logs/linux-tests-$pkg${LOG_TAG:+-$LOG_TAG}.log"
  # Two compile jobs and a memory cap: the VM is shared and has no swap.
  # The native build system, as build-core.sh uses. A hung test ends the run
  # after an hour instead of holding the shared VM.
  # shellcheck disable=SC2086 # DOCKER_ARGS and NATIVE_MOUNT are lists of arguments.
  docker run --rm --memory 4g ${DOCKER_ARGS:-} $NATIVE_MOUNT -v "$WORK:$WORK" -v "${HEELER_LINUX_TESTS_VOLUME:-heeler-linux-tests}:/build" "$LINUX_IMAGE" \
    timeout -k 30 3600 swift test --build-system native --package-path "$PKGS/$pkg" --scratch-path "/build/$pkg" -j 2 "$@" \
    >"$log" 2>&1
  code=$?
  [ $code -eq 0 ] || status=1
  echo "$pkg: exit $code  log $log"
  grep -E '^error:|: error:' "$log" | sort -u | head -20
  grep -E 'Test run with|Executed [0-9]+ tests' "$log" | grep -v 'Executed 0 tests'
  # Each failing test once, by name.
  grep -E '^✘ Test ' "$log" | grep -v 'Test run with' | sed -E 's/ (recorded an issue|with [0-9]+ test cases?|failed after).*//' | sort -u
done
exit $status
