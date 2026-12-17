#!/usr/bin/env bash
# Drives the Host Helper on the emulator against a fresh systemd test host
# (BRIDGE.md, "Host Helper", "Updates" and "Test host"), unattended: adds the
# host, sees Host detail's Plugin & Helper and Usage wait on the Helper and
# lead to its sheet on the Server page, browses what an install writes,
# installs it, turns linger on, sees it running and Usage read its figures
# through it, updates it from Plugin & Helper once it reads older, repairs it
# once the Node.js it was set up with is gone, then removes it, in dark and
# light. Prints PASS or FAIL; screenshots go to $WORK/logs/ui/helper.
# usage: smoke-helper.sh [APK]       default: the release APK from build-app.sh
# Needs: an emulator (ANDROID_SERIAL). Restarts the systemd test host itself
# (test-host.sh start systemd), on 2226 plus HEELER_TEST_HOST_PORT_OFFSET.
set -euo pipefail
SMOKE_LIB=1 source "$(dirname "${BASH_SOURCE[0]}")/smoke-app.sh"
UI="$WORK/logs/ui/helper"
mkdir -p "$UI"
HOST_PORT="$((2226 + ${HEELER_TEST_HOST_PORT_OFFSET:-0}))"
APK="${1:-$ANDROID_DIR/app/app/build/outputs/apk/release/app-release.apk}"
NAME="Helper Box"
CONTAINER="$(test_host_container systemd)"

# add_named_host NAME: Add Host with the password, trusting the key, every
# server on, named NAME.
add_named_host() {
  log "add host $HOST_ADDRESS:$HOST_PORT as $1"
  tap "Hosts" 30
  tap "Add Host"
  fill field-address "$HOST_ADDRESS"
  replace field-port "$HOST_PORT"
  fill field-user heeler
  tap "Password"
  fill field-password heeler-pass
  back
  tap "Connect"
  wait_for "Trust this Host?" 30 || fail "no trust prompt"
  tap "Trust and Continue"
  wait_for "~Add Host with" 40 || fail "no servers step"
  check_all
  fill field-name "$1"
  hide_keyboard
  tap "~Add Host with"
  wait_for "$1" 30 || fail "$1 is not listed"
}

# status TEXT [SECONDS]: waits until the sheet's status capsule reads TEXT.
status() {
  local deadline=$((SECONDS + ${2:-60}))
  while [ $SECONDS -lt $deadline ]; do
    dump
    /usr/bin/python3 -I - "$UI/last.xml" "$1" <<'PY' && return 0
import sys, xml.etree.ElementTree as ET
path, want = sys.argv[1], sys.argv[2]
nodes = ET.parse(path).getroot().iter("node")
sys.exit(0 if any(n.get("resource-id") == "helper.status" and n.get("text") == want for n in nodes) else 1)
PY
    sleep 1
  done
  return 1
}

# gone KEY [SECONDS]: waits until KEY is off screen.
gone() {
  local deadline=$((SECONDS + ${2:-10}))
  while [ $SECONDS -lt $deadline ]; do
    dump
    find_node "$1" >/dev/null || return 0
    sleep 0.5
  done
  return 1
}

# dismiss_sheet: Done, once the sheet is gone (Back while it closes does nothing).
dismiss_sheet() {
  tap helper.done
  for _ in $(seq 1 10); do
    dump
    find_node helper.done >/dev/null || break
    sleep 0.5
  done
}

# close_sheet: Done, and back past the Server page and Host detail to the
# Hosts list (their titles are the Server's and the Host's, so tapping the
# name there does nothing).
close_sheet() {
  dismiss_sheet
  back
  sleep 1
  back
  wait_for "Add Host" 10 || fail "Back does not leave Host detail"
}

# server_page: from Host detail, the tmux Server's page with its Host Helper row.
server_page() {
  tap host.serverPage.tmux.default 30
  wait_for helper.row 30 || fail "the Server page has no Host Helper row"
}

[ -f "$APK" ] || fail "no APK at $APK; run build-app.sh release"
log "start a fresh systemd test host"
"$ANDROID_DIR/scripts/test-host.sh" start systemd >/dev/null || fail "the systemd test host did not start"
# A second Node.js ahead of Debian's on the PATH: the Helper is set up with
# it, and deleting it later leaves the service naming a Node.js that is gone.
docker exec "$CONTAINER" cp /usr/bin/node /usr/local/bin/node
rm -f "$UI"/*.png
adb shell cmd uimode night yes >/dev/null

log "install $(basename "$APK")"
adb uninstall "$PACKAGE" >/dev/null 2>&1 || true
adb install "$APK" >/dev/null || fail "install"
adb shell am start -W -n "$PACKAGE/.MainActivity" >/dev/null

add_named_host "$NAME"

log "Host detail lists the Helper as not installed and leads to its sheet"
tap "$NAME"
wait_for host.updates.row.helper 60 || fail "Host detail has no Plugin & Helper row"
wait_for "Not Installed" 60 || fail "the Plugin & Helper row does not read Not Installed"
shot 01-host-detail-not-installed
tap host.updates.row.helper
wait_for helper.install 30 || fail "the Plugin & Helper row does not open the Host Helper sheet"
dismiss_sheet
wait_for helper.row 10 || fail "the Server page has no Host Helper row"
wait_for "Not Installed" 30 || fail "the Server page's row does not read Not Installed"
shot 01-server-page-not-installed
back
sleep 1
back

log "Usage waits on the Helper and leads to its sheet"
tap "Usage"
wait_for "Usage needs the Host Helper. See this Host's details." 120 || fail "Usage does not say it needs the Host Helper"
shot 02-usage-needs-helper
tap usage.message
wait_for helper.install 30 || fail "the message does not open the Host Helper sheet"
status "Not Installed" 30 || fail "the sheet does not read Not Installed"
wait_for "A background service for Agent Notifications, Live Activity, Usage, and Pi and Oh My Pi Chat." 5 ||
  fail "the sheet does not say what the Helper does"
wait_for "Files This Writes" 5 || fail "the sheet does not list what it writes"
shot 03-sheet-not-installed

log "browse what an install writes"
tap helper.location.0
wait_for "~/.local/share/heeler/host-helper" 10 || fail "the Helper folder shows no path"
shot 04-files-helper
tap "app"
wait_for "main.js" 10 || fail "the app folder does not list main.js"
shot 05-files-app
back
back
wait_for helper.install 10 || fail "Back does not return to the sheet"

log "install"
tap helper.install
status "Linger Off" 240 || fail "the Helper did not install (or linger was already on)"
wait_for "Turn On Linger" 5 || fail "no Turn On Linger"
shot 06-installed-linger-off
tap helper.linger
status "0.5.25" 120 || fail "linger did not go on"
wait_for "The Host Helper is running." 10 || fail "the sheet does not say the Helper runs"
shot 07-running
dismiss_sheet
wait_for "0.5.25" 10 || fail "the row does not show the version"
shot 08-row-running
back
gone helper.row 10 || fail "Back does not leave the Server page"

log "Usage reads through the Helper"
tap "Usage"
wait_for "~tokens on this Host" 240 || fail "no Token Usage through the Host Helper"
dump
find_node "~\$" >/dev/null || fail "no estimated cost"
shot 09-usage-through-helper

log "update a Helper that reads older, from Plugin & Helper"
docker exec -u heeler "$CONTAINER" sed -i 's/"version": "0.5.25"/"version": "0.5.20"/' \
  /home/heeler/.local/share/heeler/host-helper/app/manifest.json
tap "Hosts"
tap "$NAME"
server_page
wait_for "0.5.20" 60 || fail "the row does not read the older version"
dump
find_node "Update available" >/dev/null || fail "the row has no update mark"
shot 10-row-update
tap helper.row
wait_for "Update" 30 || fail "the sheet offers no Update"
wait_for "This app carries a newer Host Helper." 5 || fail "the sheet does not say a newer one is bundled"
shot 11-sheet-update
dismiss_sheet
back
wait_for "~0.5.20 → 0.5.25" 30 || fail "Plugin & Helper does not offer the update"
shot 11-host-detail-update
tap host.updates.pill
wait_for "0.5.25" 240 || fail "Plugin & Helper did not update the Helper"
shot 11-host-detail-updated
server_page
wait_for "0.5.25" 60 || fail "the Server page does not read the updated Helper"
back
sleep 1
back
wait_for "Add Host" 10 || fail "Back does not leave Host detail"

log "repair a Helper whose Node.js is gone"
docker exec "$CONTAINER" rm /usr/local/bin/node
tap "$NAME"
server_page
wait_for "Node.js Moved" 60 || fail "the row does not say the Node.js moved"
shot 12-row-node-moved
tap helper.row
wait_for "Repair" 30 || fail "the sheet offers no Repair"
shot 13-sheet-repair
tap helper.install
status "0.5.25" 240 || fail "Repair did not set the Helper up again"
wait_for "The Host Helper is running." 10 || fail "the Helper does not run after Repair"
shot 14-repaired
close_sheet

log "light mode, remove"
adb shell cmd uimode night no >/dev/null
sleep 2
tap "Hosts"
tap "$NAME"
server_page
tap helper.row 30
status "0.5.25" 60 || fail "the sheet does not read the version"
shot 15-sheet-running-light
tap helper.remove
wait_for "Remove the Host Helper?" 10 || fail "Remove does not ask first"
shot 16-remove-confirm
tap helper.remove.confirm
status "Not Installed" 120 || fail "the Helper was not removed"
shot 17-removed-light
close_sheet

log "Usage waits on the Helper again"
tap "Usage"
wait_for "Usage needs the Host Helper. See this Host's details." 120 || fail "Usage does not wait on the Helper again"
shot 18-usage-needs-helper-light
adb shell cmd uimode night yes >/dev/null

echo PASS
