#!/usr/bin/env bash
# Drives the app's Usage tab on the emulator against the test hosts
# (BRIDGE.md, "Test host"), unattended: adds the Herdr TUI host, whose plugin
# reports 30 days of Token Usage and Usage Limits, and the tmux host, which
# Usage leaves out until it runs the Host Helper. Checks the figures, the
# limits with their resets, the chart, a day of the calendar and the scope
# menu, in dark and light. Prints PASS or FAIL; screenshots go to
# $WORK/logs/ui/usage.
# usage: smoke-usage.sh [APK]       default: the release APK from build-app.sh
# Needs: an emulator (ANDROID_SERIAL), test-host.sh start herdr and tmux, on
# their default ports plus HEELER_TEST_HOST_PORT_OFFSET.
set -euo pipefail
SMOKE_LIB=1 source "$(dirname "${BASH_SOURCE[0]}")/smoke-app.sh"
UI="$WORK/logs/ui/usage"
mkdir -p "$UI"
HERDR_PORT="$((2224 + ${HEELER_TEST_HOST_PORT_OFFSET:-0}))"
TMUX_PORT="$((2222 + ${HEELER_TEST_HOST_PORT_OFFSET:-0}))"
APK="${1:-$ANDROID_DIR/app/app/build/outputs/apk/release/app-release.apk}"

# add_named_host PORT NAME: Add Host with the password, trusting the key,
# every server on, named NAME.
add_named_host() {
  HOST_PORT="$1"
  log "add host $HOST_ADDRESS:$HOST_PORT as $2"
  tap "Hosts" 30
  tap "Add Host"
  fill field-address "$HOST_ADDRESS"
  tap field-port
  for _ in 1 2 3 4; do adb shell input keyevent KEYCODE_DEL; done
  type_text "$HOST_PORT"
  fill field-user heeler
  tap "Password"
  fill field-password heeler-pass
  back
  tap "Connect"
  wait_for "Trust this Host?" 30 || fail "no trust prompt"
  tap "Trust and Continue"
  wait_for "~Add Host with" 40 || fail "no servers step"
  check_all
  fill field-name "$2"
  hide_keyboard
  tap "~Add Host with"
  wait_for "$2" 30 || fail "$2 is not listed"
}

# scroll_to KEY: swipes the page up until KEY is on screen.
scroll_to() {
  for _ in 1 2 3 4 5 6 7 8; do
    dump
    find_node "$1" >/dev/null && return 0
    adb shell input swipe 540 1700 540 900 400
    sleep 0.8
  done
  return 1
}

top() {
  for _ in 1 2 3 4; do adb shell input swipe 540 700 540 1900 300; done
  sleep 0.5
}

for port in "$HERDR_PORT" "$TMUX_PORT"; do
  nc -z 127.0.0.1 "$port" 2>/dev/null || fail "no test host on port $port; run test-host.sh start"
done
[ -f "$APK" ] || fail "no APK at $APK; run build-app.sh release"
rm -f "$UI"/*.png
adb shell cmd uimode night yes >/dev/null

log "install $(basename "$APK")"
adb uninstall "$PACKAGE" >/dev/null 2>&1 || true
adb install "$APK" >/dev/null || fail "install"
adb shell am start -W -n "$PACKAGE/.MainActivity" >/dev/null

tap "Usage" 30
wait_for "Add a Host to read its Usage." 20 || fail "no empty state without Hosts"
shot 01-no-hosts

add_named_host "$HERDR_PORT" "Studio Mac"
add_named_host "$TMUX_PORT" "Build Box"

log "read Usage on All Hosts"
tap "Usage"
# The plugin scans the transcripts first; the page loads, then reports.
wait_for "~tokens on this Host" 180 || fail "no Token Usage from the Herdr TUI host"
wait_for "Not included: Build Box" 60 || fail "the tmux host is not named as left out"
dump
find_node "~\$" >/dev/null || fail "no estimated cost"
wait_for "57%" 120 || fail "no Codex limit"
wait_for "36%" 10 || fail "no Antigravity limit"
shot 02-all-hosts
scroll_to "Needs the Host Helper" || fail "the Hosts card does not say why the tmux host is left out"
shot 03-all-hosts-hosts

log "scope to the Herdr TUI host"
top
tap usage.scope
wait_for "Build Box" 10 || fail "no scope menu"
shot 04-scope-menu
tap "Studio Mac"
wait_for "~tokens on this Host" 30 || fail "the scope did not change"

log "turn on Claude Code limits in Usage Settings"
tap usage.limits.details
wait_for "~Resets " 20 || fail "no reset times in Details"
shot 05-details
tap usage.settings
tap usage.settings.host
tap usage.claude-limits
sleep 1
shot 06-settings
tap usage.sheet.close
wait_for "30%" 120 || fail "no Claude Code limit after turning it on"
shot 07-studio-mac-dark

log "hold the chart to read a day"
scroll_to usage.chart || fail "no chart"
# shellcheck disable=SC2046
set -- $(find_node usage.chart)
adb shell input swipe "$1" "$2" "$1" "$2" 4000 &
sleep 2.2
shot 08-chart-held
dump
find_node usage.readout >/dev/null || fail "holding the chart shows no readout"
wait

log "open a day of the calendar"
scroll_to usage.calendar || fail "no calendar"
# The fourth newest day, scrolled above the tab bar before it is tapped.
for _ in 1 2 3 4; do
  dump
  day=$(/usr/bin/python3 -I - "$UI/last.xml" <<'PY'
import re, sys, xml.etree.ElementTree as ET
days = [n for n in ET.parse(sys.argv[1]).getroot().iter("node")
        if n.get("resource-id", "").startswith("usage.day.") and n.get("enabled") == "true"]
if len(days) >= 4:
    x1, y1, x2, y2 = map(int, re.findall(r"\d+", days[-4].get("bounds")))
    print((x1 + x2) // 2, (y1 + y2) // 2)
PY
)
  [ -n "$day" ] || fail "no day to open in the calendar"
  [ "${day#* }" -lt 1600 ] && break
  adb shell input swipe 540 1600 540 900 500
  sleep 0.8
done
[ "${day#* }" -lt 1600 ] || fail "the calendar's days do not scroll above the tab bar"
shot 09-calendar
# shellcheck disable=SC2086
adb shell input tap $day
wait_for usage.daysheet 10 || fail "no day sheet"
wait_for "By program" 5 || fail "the day sheet lists no programs"
shot 10-day-sheet
back
sleep 1

log "Tokens and Today"
top
tap usage.metric.tokens
wait_for "~Estimated API cost \$" 10 || fail "Tokens does not name the cost"
tap usage.range.today
wait_for "Token Usage · Today" 10 || fail "Today does not change the figure"
shot 11-tokens-today
tap usage.metric.cost
tap usage.range.last30Days
wait_for "Estimated API cost · Last 30 days" 10 || fail "no way back to 30 days of cost"

log "light mode"
adb shell cmd uimode night no >/dev/null
sleep 2
shot 12-studio-mac-light
scroll_to usage.programs || fail "no Programs card"
shot 13-light-programs
adb shell cmd uimode night yes >/dev/null
top
sleep 1
shot 14-studio-mac-dark-top

echo PASS
