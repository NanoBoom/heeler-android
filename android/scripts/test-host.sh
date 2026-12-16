#!/usr/bin/env bash
# Starts (or stops) a test host the bridge tests and the Android app use:
# Debian with OpenSSH, user heeler (password heeler-pass), and the agent
# fixture in android/testhost/ (see android/BRIDGE.md, "Test host"), on one
# backend:
#   tmux   tmux 3.5a: container heeler-android-host, Mac port 2222
#   herdr  Herdr TUI 0.9.5, headless, with Node.js and the repository's
#          Heeler plugin: container heeler-android-herdr, port 2224
#   core   Herdr Core 0.1.23: container heeler-android-core, port 2225
#   systemd  tmux on a host whose PID 1 is systemd, with Node.js, where the
#          Host Helper installs: container heeler-android-systemd, port 2226
# The host keys are made once, in each image, so a fingerprint stays the same
# across restarts. Port 22 is on the docker network heeler-android and on
# 127.0.0.1:$HEELER_TEST_HOST_PORT (default above) of the Mac, never on the
# LAN: the password login is public.
# A second set of test hosts runs beside the first with
# HEELER_TEST_HOST_SUFFIX (container names, common.sh) and
# HEELER_TEST_HOST_PORT_OFFSET (added to the default ports), for example
# -usage and 100 for ports 2322, 2324 and 2325.
# usage: test-host.sh start | stop | status [tmux | herdr | core | systemd]
set -euo pipefail
source "$(dirname "$0")/common.sh"
NETWORK=heeler-android
TMUX_IMAGE=heeler-android-host:1
HERDR_BASE=heeler-android-herdr:1
HERDR_VERSION=0.9.5
# GitHub's digest of the release asset herdr-linux-aarch64 (the release has
# no checksum file).
HERDR_SHA256=17d7536f2da50859523680ef279dffcac8e4a235f4e46fe8da6c2ec44141897c
CORE_VERSION=0.1.23
# From https://releases.herdr.dev/core/0.1.23/manifest.json, linux-aarch64.
CORE_SHA256=7ea2d4a3ed1d5b8b93331f72666aabf6e219dc73c1791a84ab4ff4a6ef93483d
BACKEND="${2:-tmux}"
case "$BACKEND" in
  tmux) IMAGE=$TMUX_IMAGE DEFAULT_PORT=2222 ;;
  herdr) IMAGE=heeler-android-herdr:2 DEFAULT_PORT=2224 ;;
  core) IMAGE=heeler-android-core:1 DEFAULT_PORT=2225 ;;
  systemd) IMAGE=heeler-android-systemd:1 DEFAULT_PORT=2226 ;;
  *) echo "usage: $0 start|stop|status [tmux|herdr|core|systemd]" >&2; exit 2 ;;
esac
NAME="$(test_host_container "$BACKEND")"
PORT="${HEELER_TEST_HOST_PORT:-$((DEFAULT_PORT + ${HEELER_TEST_HOST_PORT_OFFSET:-0}))}"
case "${1:-start}" in
  stop)
    docker rm -f "$NAME" >/dev/null 2>&1 || true
    exit 0 ;;
  status)
    docker ps --filter "name=^$NAME\$" --format '{{.Names}} {{.Status}} {{.Ports}}'
    exit 0 ;;
  start) ;;
  *) echo "usage: $0 start|stop|status [tmux|herdr|core|systemd]" >&2; exit 2 ;;
esac

# heeler-linux-base:1 (Debian 13, OpenSSH, python3) with tmux and user heeler.
build_tmux_image() {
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
  docker commit --change 'CMD ["/opt/testhost/entrypoint.sh"]' heeler-android-host-setup "$TMUX_IMAGE" >/dev/null
  docker rm heeler-android-host-setup >/dev/null
}

# The tmux image with the official herdr binary and a host key of its own.
build_herdr_base_image() {
  docker image inspect "$TMUX_IMAGE" >/dev/null 2>&1 || build_tmux_image
  local dl="$WORK/downloads/herdr-$HERDR_VERSION"
  mkdir -p "$dl"
  if [ ! -f "$dl/herdr-linux-aarch64" ]; then
    curl -fsSL -o "$dl/herdr-linux-aarch64.part" \
      "https://github.com/herdrdev/herdr/releases/download/v$HERDR_VERSION/herdr-linux-aarch64"
    mv "$dl/herdr-linux-aarch64.part" "$dl/herdr-linux-aarch64"
  fi
  echo "$HERDR_SHA256  $dl/herdr-linux-aarch64" | shasum -a 256 -c - >/dev/null
  docker rm -f heeler-android-herdr-setup >/dev/null 2>&1 || true
  docker run --name heeler-android-herdr-setup --memory 1g -v "$dl:/dl:ro" "$TMUX_IMAGE" sh -c '
    set -e
    install -m 0755 /dl/herdr-linux-aarch64 /usr/local/bin/herdr
    rm -f /etc/ssh/ssh_host_* && ssh-keygen -q -t ed25519 -N "" -f /etc/ssh/ssh_host_ed25519_key'
  docker commit --change 'CMD ["/opt/testhost/entrypoint.sh", "herdr"]' heeler-android-herdr-setup "$HERDR_BASE" >/dev/null
  docker rm heeler-android-herdr-setup >/dev/null
}

# The herdr image with Node.js and npm for the Heeler plugin, and heeler's
# npm cache holding the plugin's runtime dependencies, so each start builds
# the plugin offline.
build_herdr_image() {
  docker image inspect "$HERDR_BASE" >/dev/null 2>&1 || build_herdr_base_image
  docker rm -f "$NAME-setup" >/dev/null 2>&1 || true
  docker run --name "$NAME-setup" --memory 512m -v "$REPO/plugin:/opt/heeler-plugin:ro" "$HERDR_BASE" sh -c '
    set -e
    export DEBIAN_FRONTEND=noninteractive
    apt-get update -qq
    apt-get install -y -qq --no-install-recommends nodejs npm >/dev/null
    apt-get clean
    install -d -o heeler -g heeler /tmp/deps
    cp /opt/heeler-plugin/package.json /opt/heeler-plugin/package-lock.json /tmp/deps/
    su heeler -c "cd /tmp/deps && npm ci --omit=dev --silent"
    rm -rf /tmp/deps'
  docker commit --change 'CMD ["/opt/testhost/entrypoint.sh", "herdr"]' "$NAME-setup" "$IMAGE" >/dev/null
  docker rm "$NAME-setup" >/dev/null
}

# The tmux image with the official herdr-core binary where its installer puts
# it, ~/.local/bin, and a host key of its own.
build_core_image() {
  docker image inspect "$TMUX_IMAGE" >/dev/null 2>&1 || build_tmux_image
  local dl="$WORK/downloads/herdr-core-$CORE_VERSION" archive=herdr-core-linux-aarch64.tar.gz
  mkdir -p "$dl"
  if [ ! -f "$dl/$archive" ]; then
    curl -fsSL -o "$dl/$archive.part" "https://releases.herdr.dev/core/$CORE_VERSION/$archive"
    mv "$dl/$archive.part" "$dl/$archive"
  fi
  echo "$CORE_SHA256  $dl/$archive" | shasum -a 256 -c - >/dev/null
  docker rm -f heeler-android-core-setup >/dev/null 2>&1 || true
  docker run --name heeler-android-core-setup --memory 1g -v "$dl:/dl:ro" "$TMUX_IMAGE" sh -c "
    set -e
    tar -xzf /dl/$archive -C /tmp herdr-core
    install -d -o heeler -g heeler /home/heeler/.local /home/heeler/.local/bin
    install -m 0755 -o heeler -g heeler /tmp/herdr-core /home/heeler/.local/bin/herdr-core
    rm -f /tmp/herdr-core /etc/ssh/ssh_host_* && ssh-keygen -q -t ed25519 -N '' -f /etc/ssh/ssh_host_ed25519_key"
  docker commit --change 'CMD ["/opt/testhost/entrypoint.sh", "core"]' heeler-android-core-setup "$IMAGE" >/dev/null
  docker rm heeler-android-core-setup >/dev/null
}

# The tmux image with systemd as PID 1 (the Host Helper is a systemd user
# service), Node.js for the Helper (Debian 13's 20.19; it needs 20 or newer),
# a polkit rule that lets heeler turn linger on for itself (the Helper sheet's
# Turn On Linger, `loginctl --no-ask-password enable-linger`), sshd as
# ssh.service, and a host key of its own. systemd-start.sh sets the fixture up.
build_systemd_image() {
  docker image inspect "$TMUX_IMAGE" >/dev/null 2>&1 || build_tmux_image
  docker rm -f "$NAME-setup" >/dev/null 2>&1 || true
  docker run --name "$NAME-setup" --memory 768m "$TMUX_IMAGE" bash -c '
    set -e
    export DEBIAN_FRONTEND=noninteractive
    apt-get update -qq
    apt-get install -y -qq --no-install-recommends systemd systemd-sysv dbus dbus-user-session \
      libpam-systemd polkitd nodejs >/dev/null
    apt-get clean
    printf "%s\n" "[Unit]" "Description=Heeler test host fixture" "After=systemd-logind.service" \
      "[Service]" "Type=oneshot" "RemainAfterExit=yes" "ExecStart=/opt/testhost/systemd-start.sh" \
      "[Install]" "WantedBy=multi-user.target" >/etc/systemd/system/heeler-testhost.service
    printf "%s\n" "polkit.addRule(function (action, subject) {" \
      "  if (action.id == \"org.freedesktop.login1.set-self-linger\" && subject.user == \"heeler\") return polkit.Result.YES;" \
      "});" >/etc/polkit-1/rules.d/50-heeler-linger.rules
    systemctl enable ssh.service heeler-testhost.service >/dev/null 2>&1
    systemctl mask getty.target console-getty.service systemd-udevd.service systemd-udev-trigger.service \
      systemd-firstboot.service systemd-modules-load.service >/dev/null 2>&1
    rm -f /etc/ssh/ssh_host_* && ssh-keygen -q -t ed25519 -N "" -f /etc/ssh/ssh_host_ed25519_key'
  docker commit --change 'CMD ["/sbin/init"]' --change 'STOPSIGNAL SIGRTMIN+3' "$NAME-setup" "$IMAGE" >/dev/null
  docker rm "$NAME-setup" >/dev/null
}

docker network inspect "$NETWORK" >/dev/null 2>&1 || docker network create "$NETWORK" >/dev/null
# The first run builds the image; later runs start offline.
docker image inspect "$IMAGE" >/dev/null 2>&1 || "build_${BACKEND}_image"
docker rm -f "$NAME" >/dev/null 2>&1 || true
# systemd as PID 1 wants /run on tmpfs and a cgroup tree of its own to write.
RUN_ARGS=(--memory 512m)
[ "$BACKEND" != systemd ] ||
  RUN_ARGS=(--memory 768m --cgroupns private --privileged --tmpfs /run --tmpfs /run/lock)
docker run -d --name "$NAME" --network "$NETWORK" "${RUN_ARGS[@]}" -p "127.0.0.1:$PORT:22" \
  -v "$ANDROID_DIR/testhost:/opt/testhost:ro" -v "$REPO/plugin:/opt/heeler-plugin:ro" \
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
