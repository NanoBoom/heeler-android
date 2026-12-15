#!/usr/bin/env bash
# Starts (or stops) the test host the bridge tests and the Android app use:
# Debian with OpenSSH and tmux 3.5, user heeler (password heeler-pass), and
# the agent fixture in android/testhost/ (see android/BRIDGE.md, "Test host").
# The host keys are made once, in the image, so the fingerprint stays the same
# across restarts. Port 22 is on the docker network heeler-android and on
# 127.0.0.1:$HEELER_TEST_HOST_PORT (default 2222) of the Mac, never on the LAN:
# the password login is public.
# usage: test-host.sh start | stop | status
set -euo pipefail
source "$(dirname "$0")/common.sh"
NAME=heeler-android-host
NETWORK=heeler-android
IMAGE=heeler-android-host:1
PORT="${HEELER_TEST_HOST_PORT:-2222}"
case "${1:-start}" in
  stop)
    docker rm -f "$NAME" >/dev/null 2>&1 || true
    exit 0 ;;
  status)
    docker ps --filter "name=^$NAME\$" --format '{{.Names}} {{.Status}} {{.Ports}}'
    exit 0 ;;
  start) ;;
  *) echo "usage: $0 start|stop|status" >&2; exit 2 ;;
esac
docker network inspect "$NETWORK" >/dev/null 2>&1 || docker network create "$NETWORK" >/dev/null
# The first run installs tmux into heeler-linux-base:1 (Debian 13, OpenSSH,
# python3); later runs start offline.
if ! docker image inspect "$IMAGE" >/dev/null 2>&1; then
  docker rm -f heeler-android-host-setup >/dev/null 2>&1 || true
  docker run --name heeler-android-host-setup --memory 1g heeler-linux-base:1 bash -c '
    set -e
    export DEBIAN_FRONTEND=noninteractive
    apt-get update -qq
    apt-get install -y -qq --no-install-recommends tmux procps less locales >/dev/null
    apt-get clean
    mkdir -p /run/sshd
    rm -f /etc/ssh/ssh_host_* && ssh-keygen -q -t ed25519 -N "" -f /etc/ssh/ssh_host_ed25519_key
    useradd --create-home --shell /bin/bash heeler
    echo heeler:heeler-pass | chpasswd'
  docker commit --change 'CMD ["/opt/testhost/entrypoint.sh"]' heeler-android-host-setup "$IMAGE" >/dev/null
  docker rm heeler-android-host-setup >/dev/null
fi
docker rm -f "$NAME" >/dev/null 2>&1 || true
docker run -d --name "$NAME" --network "$NETWORK" --memory 512m -p "127.0.0.1:$PORT:22" \
  -v "$ANDROID_DIR/testhost:/opt/testhost:ro" \
  -v "$REPO/Tests/HeelerTests/ChatFixtures/claude:/opt/chatfixtures:ro" "$IMAGE" >/dev/null
for _ in $(seq 1 30); do
  if docker exec "$NAME" test -f /run/heeler-testhost-ready 2>/dev/null; then
    docker exec "$NAME" ssh-keygen -lf /etc/ssh/ssh_host_ed25519_key.pub | awk '{print "host key " $2}'
    echo "ssh heeler@localhost -p $PORT (password heeler-pass); in docker: $NAME:22 on network $NETWORK"
    exit 0
  fi
  sleep 1
done
docker logs "$NAME" 2>&1 | tail -20
echo "test host did not start" >&2
exit 1
