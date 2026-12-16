#!/usr/bin/env bash
# A tailnet of its own for the Android app's built-in Tailscale: Headscale
# (the open-source coordination server) with its embedded DERP relay, and the
# tmux test host joined to it with tailscaled in userspace networking, so
# the host's SSH is on its tailnet address. No Tailscale account involved.
#
# usage: test-tailnet.sh start      # prints CONTROL_URL, AUTH_KEY, HOST_ADDRESS
#        test-tailnet.sh key        # a new reusable pre-auth key
#        test-tailnet.sh approve URL   # signs in the node waiting at a login URL
#        test-tailnet.sh nodes      # the nodes Headscale knows
#        test-tailnet.sh stop
#
# Headscale listens on the Mac's en0 address (HEELER_TAILNET_HOST_IP), which
# the emulator and the containers both reach: control on :2480 (plain HTTP,
# which tsnet accepts), DERP on :2443. Clients reach DERP only over TLS, so
# tls-relay.py terminates TLS for the embedded DERP with a self-signed
# certificate the DERP map pins by hash. Colima forwards no UDP, so there is
# no STUN and every packet goes through DERP.
set -euo pipefail
source "$(dirname "$0")/common.sh"

HEADSCALE_VERSION=0.29.8
# From the release's checksums.txt.
HEADSCALE_SHA256=0b02e6f23e0fc3cbe679f9fd3abf9933f6c579e1cb7fca94e2d921d15948b755
TAILSCALE_VERSION=1.106.6
# From https://pkgs.tailscale.com/stable/tailscale_1.106.6_arm64.tgz.sha256.
TAILSCALE_SHA256=76acc25127c51ea02241030e996e986144d8b9e1097140bba84bd37853ed0c28
SERVER=heeler-headscale-ts
NETWORK=heeler-ts
HOST_SUFFIX=-ts
HOST_PORT=2422
HOST_NAME="heeler-android-host$HOST_SUFFIX"
CONTROL_PORT=2480
DERP_PORT=2443
HOST_IP="${HEELER_TAILNET_HOST_IP:-$(ipconfig getifaddr en0 2>/dev/null || true)}"
DL="$WORK/downloads/tailnet"
STATE="$WORK/tailnet"
USER_NAME=heeler

hs() { docker exec "$SERVER" headscale "$@"; }

fetch() { # file sha256 url
  [ -f "$DL/$1" ] || { mkdir -p "$DL"; curl -fsSL -o "$DL/$1.part" "$3" && mv "$DL/$1.part" "$DL/$1"; }
  echo "$2  $DL/$1" | shasum -a 256 -c - >/dev/null
}

new_key() {
  local id
  id="$(hs users list -o json | python3 -c 'import json,sys; print([u["id"] for u in json.load(sys.stdin) if u["name"]=="'"$USER_NAME"'"][0])')"
  hs preauthkeys create --user "$id" --reusable --expiration 24h -o json \
    | python3 -c 'import json,sys; print(json.load(sys.stdin)["key"])'
}

start_server() {
  fetch "headscale_${HEADSCALE_VERSION}_linux_arm64" "$HEADSCALE_SHA256" \
    "https://github.com/juanfont/headscale/releases/download/v$HEADSCALE_VERSION/headscale_${HEADSCALE_VERSION}_linux_arm64"
  rm -rf "$STATE" && mkdir -p "$STATE/config"
  cp "$DL/headscale_${HEADSCALE_VERSION}_linux_arm64" "$STATE/headscale" && chmod 755 "$STATE/headscale"
  cp "$ANDROID_DIR/scripts/tls-relay.py" "$STATE/"
  /usr/bin/openssl req -x509 -newkey rsa:2048 -nodes -days 30 \
    -subj /CN=heeler-derp -addext subjectAltName=DNS:heeler-derp -keyout "$STATE/config/derp.key" -out "$STATE/config/derp.crt" 2>/dev/null
  local pin
  pin="$(/usr/bin/openssl x509 -in "$STATE/config/derp.crt" -outform der | shasum -a 256 | awk '{print $1}')"
  cat >"$STATE/config/derp.yaml" <<EOF
regions:
  900:
    regionid: 900
    regioncode: heeler
    regionname: Heeler test
    nodes:
      - name: 900a
        regionid: 900
        hostname: heeler-derp
        ipv4: $HOST_IP
        derpport: $DERP_PORT
        stunport: -1
        certname: sha256-raw:$pin
EOF
  cat >"$STATE/config/config.yaml" <<EOF
server_url: http://$HOST_IP:$CONTROL_PORT
listen_addr: 0.0.0.0:8080
metrics_listen_addr: 127.0.0.1:9090
grpc_listen_addr: 127.0.0.1:50443
noise:
  private_key_path: /var/lib/headscale/noise_private.key
prefixes:
  v4: 100.64.0.0/10
  v6: fd7a:115c:a1e0::/48
  allocation: sequential
derp:
  server:
    enabled: true
    region_id: 900
    region_code: heeler
    region_name: Heeler test
    stun_listen_addr: 0.0.0.0:3478
    private_key_path: /var/lib/headscale/derp_server_private.key
    automatically_add_embedded_derp_region: false
  urls: []
  paths: [/etc/headscale/derp.yaml]
  auto_update_enabled: false
disable_check_updates: true
database:
  type: sqlite
  sqlite:
    path: /var/lib/headscale/db.sqlite
dns:
  magic_dns: false
  base_domain: heeler-ts.example
  override_local_dns: false
unix_socket: /var/run/headscale/headscale.sock
unix_socket_permission: "0770"
EOF
  docker network inspect "$NETWORK" >/dev/null 2>&1 || docker network create "$NETWORK" >/dev/null
  docker rm -f "$SERVER" >/dev/null 2>&1 || true
  docker volume rm "$SERVER-data" >/dev/null 2>&1 || true
  docker run -d --name "$SERVER" --network "$NETWORK" --memory 256m \
    -p "$CONTROL_PORT:8080" -p "$DERP_PORT:8443" \
    -v "$STATE/config:/etc/headscale:ro" -v "$STATE/headscale:/usr/local/bin/headscale:ro" \
    -v "$STATE/tls-relay.py:/opt/tls-relay.py:ro" -v "$SERVER-data:/var/lib/headscale" \
    heeler-linux-base:1 sh -c 'mkdir -p /var/run/headscale
      python3 /opt/tls-relay.py 8443 8080 /etc/headscale/derp.crt /etc/headscale/derp.key &
      exec headscale serve' >/dev/null
  for _ in $(seq 1 30); do
    hs users create "$USER_NAME" >/dev/null 2>&1 && return 0
    sleep 1
  done
  docker logs "$SERVER" 2>&1 | tail -20 >&2
  echo "Headscale did not start" >&2
  exit 1
}

# The tmux test host (test-host.sh) with tailscaled joined to the tailnet.
start_host() {
  fetch "tailscale_${TAILSCALE_VERSION}_arm64.tgz" "$TAILSCALE_SHA256" \
    "https://pkgs.tailscale.com/stable/tailscale_${TAILSCALE_VERSION}_arm64.tgz"
  HEELER_TEST_HOST_SUFFIX="$HOST_SUFFIX" HEELER_TEST_HOST_PORT="$HOST_PORT" \
    "$ANDROID_DIR/scripts/test-host.sh" start tmux >/dev/null
  rm -rf "$STATE/tailscale" && mkdir -p "$STATE/tailscale"
  tar -xzf "$DL/tailscale_${TAILSCALE_VERSION}_arm64.tgz" -C "$STATE/tailscale" --strip-components 1
  docker cp "$STATE/tailscale/tailscaled" "$HOST_NAME:/usr/local/bin/tailscaled" >/dev/null
  docker cp "$STATE/tailscale/tailscale" "$HOST_NAME:/usr/local/bin/tailscale" >/dev/null
  # Userspace networking: the tailnet's port 22 reaches the host's sshd on localhost.
  docker exec -d "$HOST_NAME" sh -c 'mkdir -p /var/lib/tailscale
    exec tailscaled --tun=userspace-networking --statedir=/var/lib/tailscale >/var/log/tailscaled.log 2>&1'
  local key
  key="$(new_key)"
  for _ in $(seq 1 20); do
    docker exec "$HOST_NAME" tailscale up --login-server "http://$HOST_IP:$CONTROL_PORT" \
      --authkey "$key" --hostname heeler-test-host --timeout 20s >/dev/null 2>&1 && return 0
    sleep 1
  done
  docker exec "$HOST_NAME" tail -20 /var/log/tailscaled.log >&2
  echo "the test host did not join the tailnet" >&2
  exit 1
}

case "${1:-}" in
  start)
    [ -n "$HOST_IP" ] || { echo "set HEELER_TAILNET_HOST_IP to an address the emulator and docker reach" >&2; exit 1; }
    start_server
    start_host
    echo "CONTROL_URL=http://$HOST_IP:$CONTROL_PORT"
    echo "AUTH_KEY=$(new_key)"
    echo "HOST_ADDRESS=$(docker exec "$HOST_NAME" tailscale ip -4)"
    ;;
  key) new_key ;;
  approve)
    # The login URL ends in the registration ID Headscale waits on.
    hs auth register --auth-id "${2##*/}" --user "$USER_NAME" ;;
  nodes) hs nodes list ;;
  stop)
    docker rm -f "$SERVER" "$HOST_NAME" >/dev/null 2>&1 || true
    docker volume rm "$SERVER-data" >/dev/null 2>&1 || true
    docker network rm "$NETWORK" >/dev/null 2>&1 || true
    ;;
  *) echo "usage: $0 start|key|approve URL|nodes|stop" >&2; exit 2 ;;
esac
