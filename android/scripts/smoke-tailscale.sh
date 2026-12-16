#!/usr/bin/env bash
# The Android app's built-in Tailscale end to end, offline: a tailnet of its
# own (test-tailnet.sh: Headscale, its DERP relay, the tmux test host joined
# with tailscaled), no Tailscale account.
#
#   native  libtailscale.so alone on the device (tailscale-probe.c): a node
#           joins with a pre-auth key and reads the test host's SSH banner
#           over the tailnet; a node without a key gets a sign-in URL.
#   app     the APK: Settings › Overlay Networks › Add Network with the
#           tailnet's server and a pre-auth key, Connected; the test host
#           from the network's machines added as a Host routed through it;
#           its agent listed and its terminal answering; then a second
#           network signed in through its sign-in link, approved on Headscale.
#
# usage: smoke-tailscale.sh [native|app|all] [APK]   default: all, the debug APK
# Prints PASS or FAIL; screenshots go to $WORK/logs/ui/tailscale.
# Needs: an emulator or device (ANDROID_SERIAL), docker, build-overlay-native.sh
# and, for app, build-app.sh.
set -euo pipefail
source "$(dirname "${BASH_SOURCE[0]}")/common.sh"
export ANDROID_SERIAL="${ANDROID_SERIAL:-emulator-5554}"
SMOKE_LIB=1 source "$ANDROID_DIR/scripts/smoke-app.sh"
UI="$WORK/logs/ui/tailscale"
mkdir -p "$UI"
# A dump that fails now and then (uiautomator waiting for the screen to idle)
# is retried by the caller's loop, not fatal under set -e.
dump() { adb exec-out uiautomator dump /dev/tty 2>/dev/null | sed 's/UI hierchary dumped to.*//' >"$UI/last.xml" || true; }
STAGE="${1:-all}"
APK="${2:-$ANDROID_DIR/app/app/build/outputs/apk/debug/app-debug.apk}"
TAILSCALE="$WORK/overlay-native/android-arm64"

log "start the test tailnet"
TAILNET="$("$ANDROID_DIR/scripts/test-tailnet.sh" start)" || fail "the test tailnet did not start"
CONTROL_URL="$(sed -n 's/^CONTROL_URL=//p' <<<"$TAILNET")"
HOST_TAILNET_ADDRESS="$(sed -n 's/^HOST_ADDRESS=//p' <<<"$TAILNET")"
log "tailnet $CONTROL_URL, test host $HOST_TAILNET_ADDRESS"
adb get-state >/dev/null 2>&1 || fail "no device $ANDROID_SERIAL"

native() {
  [ -f "$TAILSCALE/libtailscale.so" ] || "$ANDROID_DIR/scripts/build-overlay-native.sh"
  local probe="$WORK/overlay-native/tailscale-probe" dir=/data/local/tmp/heeler-tailscale out key
  "$NDK_BIN/bin/aarch64-linux-android28-clang" -O2 -I"$TAILSCALE" -o "$probe" \
    "$ANDROID_DIR/scripts/tailscale-probe.c" -L"$TAILSCALE" -ltailscale
  adb shell "rm -rf $dir && mkdir -p $dir"
  adb push "$probe" "$TAILSCALE/libtailscale.so" "$dir/" >/dev/null
  key="$("$ANDROID_DIR/scripts/test-tailnet.sh" key)"
  log "native: join with a pre-auth key, dial $HOST_TAILNET_ADDRESS:22"
  out="$(adb shell "cd $dir && mkdir keyed && LD_LIBRARY_PATH=. ./tailscale-probe keyed $CONTROL_URL heeler-probe $key $HOST_TAILNET_ADDRESS:22" 2>&1)"
  printf '%s\n' "$out" | grep -E '^(state|ips|banner|FAIL)' | sed 's/^/  /'
  grep -q '^state Running' <<<"$out" || fail "native: the node did not come online"
  grep -q '^banner SSH-2.0-' <<<"$out" || fail "native: no SSH banner from the test host over the tailnet"
  log "native: no key, expect a sign-in URL"
  out="$(adb shell "cd $dir && mkdir login && LD_LIBRARY_PATH=. timeout 60 ./tailscale-probe login $CONTROL_URL heeler-probe-login -" 2>&1)"
  printf '%s\n' "$out" | grep -E '^(state|authURL|FAIL)' | sed 's/^/  /'
  grep -q "^authURL ${CONTROL_URL}/register/" <<<"$out" || fail "native: no sign-in URL"
  adb shell "rm -rf $dir"
}

# node_text KEY: the text of the first node whose resource-id is KEY.
node_text() {
  dump
  /usr/bin/python3 -I - "$UI/last.xml" "$1" <<'PY'
import sys, xml.etree.ElementTree as ET
for node in ET.parse(sys.argv[1]).getroot().iter("node"):
    if node.get("resource-id") == sys.argv[2]:
        print(node.get("text", ""))
        sys.exit(0)
sys.exit(1)
PY
}

# add_network NAME [AUTH_KEY]: Settings › Overlay Networks › Add Network.
add_network() {
  tap "Settings" 30
  tap settings-overlays
  tap "Add Network"
  fill field-network-name "$1"
  tap field-device-name
  adb shell input keyevent KEYCODE_MOVE_END
  for _ in $(seq 1 10); do adb shell input keyevent KEYCODE_DEL; done
  type_text "heeler-android"
  tap overlay-advanced
  fill field-control-url "$CONTROL_URL"
  [ -n "${2:-}" ] && fill field-auth-key "$2"
  hide_keyboard
  shot "network-advanced-${1// /-}"
  tap "Back"
}

app() {
  [ -f "$APK" ] || fail "no APK at $APK; run build-app.sh"
  log "install $(basename "$APK")"
  adb uninstall "$PACKAGE" >/dev/null 2>&1 || true
  adb install "$APK" >/dev/null || fail "install"
  adb logcat -c
  adb shell am start -W -n "$PACKAGE/.MainActivity" >/dev/null

  log "add a Tailscale network with a pre-auth key"
  tap "Hosts" 30
  add_network "Test Tailnet" "$("$ANDROID_DIR/scripts/test-tailnet.sh" key)"
  wait_for "Add and Connect" 10 || fail "the form does not offer Add and Connect with an auth key"
  shot 01-add-network
  tap overlay-add
  wait_for "Connected" 60 || fail "the network did not connect"
  wait_for "~100.64." 20 || fail "no tailnet address for this device"
  wait_for heeler-test-host 30 || fail "the test host is not among the tailnet's machines"
  shot 02-network-connected

  log "add the test host from the tailnet's machines, routed through the network"
  tap overlay-machine-add
  wait_for field-address 10 || fail "Add Host did not open"
  [ "$(node_text field-address)" = "$HOST_TAILNET_ADDRESS" ] || fail "Add Host is not filled with $HOST_TAILNET_ADDRESS"
  wait_for "~Test Tailnet (Tailscale)" 5 || fail "Add Host does not route through Test Tailnet"
  fill field-user heeler
  hide_keyboard
  tap "Password"
  fill field-password heeler-pass
  hide_keyboard
  shot 03-add-host
  tap "Connect"
  wait_for "Trust this Host?" 60 || fail "no trust prompt over the tailnet"
  shot 04-trust
  tap "Trust and Continue"
  wait_for "~Add Host with" 60 || fail "no servers step"
  check_all
  tap "~Add Host with"
  # Back on the network's screen, the machine is now this Host.
  wait_for "Host" 30 || fail "the network's machine is not marked as a Host"
  shot 05-machine-is-host
  tap "Back"
  tap "Back"
  tap "Back"
  tap "Hosts" 10
  wait_for "~heeler@" 30 || fail "the host is not listed"
  wait_for "Connected" 60 || fail "the host is not connected over the tailnet"
  shot 06-hosts

  log "its agent, over the tailnet"
  tap "Agents"
  wait_for agent-row 60 || fail "no agent listed"
  shot 07-agents
  tap agent-row
  wait_for "~Claude Code v" 30 || fail "the agent's terminal shows nothing"
  tap "~id/terminal_view"
  sleep 1
  type_text "echo heeler-tailnet"
  adb shell input keyevent KEYCODE_ENTER
  wait_for "~Echo from the test host: echo heeler-tailnet" 30 || fail "the agent's terminal did not answer over the tailnet"
  shot 08-agent-terminal
  tap "Back"

  log "a second network, signed in through its sign-in link"
  tap "Hosts" 10
  add_network "Sign-in Test"
  wait_for "Continue to Sign In" 10 || fail "the form does not offer Continue to Sign In without a key"
  tap overlay-add
  wait_for overlay-signin-url 60 || fail "no sign-in link surfaced"
  local url
  url="$(node_text overlay-signin-url)"
  log "sign-in link $url"
  case "$url" in "$CONTROL_URL"/register/*) ;; *) fail "unexpected sign-in link $url" ;; esac
  front
  shot 09-sign-in
  # As a person signing in would: away in the browser past the 15 s the app
  # keeps its connections, so the node that waited for the login is stopped,
  # then back once the login went through.
  adb shell input keyevent KEYCODE_HOME
  sleep 20
  "$ANDROID_DIR/scripts/test-tailnet.sh" approve "$url" >/dev/null || fail "Headscale did not take the registration"
  adb shell am start -n "$PACKAGE/.MainActivity" >/dev/null
  wait_for "Connected" 60 || fail "the network did not connect after the sign-in"
  shot 10-signed-in

  log "dark appearance"
  adb shell cmd uimode night yes >/dev/null
  sleep 2
  shot 11-dark-detail
  tap "Back"
  wait_for overlay-row 10 || fail "no network list"
  shot 12-dark-list
  adb shell cmd uimode night no >/dev/null
}

case "$STAGE" in
  native) native ;;
  app) app ;;
  all) native; app ;;
  *) echo "usage: $0 [native|app|all] [APK]" >&2; exit 2 ;;
esac
echo PASS
