#!/usr/bin/env bash
# Drives the Android app on the emulator through the whole journey against the
# test host (BRIDGE.md, "Test host"), unattended: install, add the host, trust
# its key, see the stand-in agent, type into its terminal, read and send in its
# chat. Prints PASS or FAIL; screenshots and UI dumps go to .work/logs/ui/smoke.
# usage: smoke-app.sh [APK]          default: the debug APK from build-app.sh
#        source it with SMOKE_LIB=1 to get the helpers only
# Needs: emulator.sh start, test-host.sh start (port 2222 on the Mac).
# Use a fresh test host each run (test-host.sh stop, then start): a run leaves
# the agent New Agent started behind, and the next run's agent switcher then
# opens that one instead of the fixture's second agent.
set -euo pipefail
source "$(dirname "${BASH_SOURCE[0]}")/common.sh"
export ANDROID_SERIAL="${ANDROID_SERIAL:-emulator-5554}"
PACKAGE=dev.heeler.android
UI="$WORK/logs/ui/smoke"
mkdir -p "$UI"
HOST_ADDRESS="${HEELER_SMOKE_ADDRESS:-10.0.2.2}"
HOST_PORT="${HEELER_TEST_HOST_PORT:-2222}"

# --- helpers -----------------------------------------------------------------

log() { printf '%s %s\n' "$(date +%H:%M:%S)" "$*"; }
fail() { log "FAIL: $*"; shot "fail"; echo FAIL; exit 1; }
shot() { adb exec-out screencap -p >"$UI/$1.png"; }
dump() { adb shell "uiautomator dump /data/local/tmp/ui.xml >/dev/null 2>&1 && cat /data/local/tmp/ui.xml" >"$UI/last.xml"; }

# find KEY: prints the centre "x y" of the first node whose resource-id,
# content-desc or text equals KEY ("~KEY" matches a text that contains it).
find_node() {
  /usr/bin/python3 -I - "$UI/last.xml" "$1" <<'PY'
import re, sys, xml.etree.ElementTree as ET
path, key = sys.argv[1], sys.argv[2]
try:
    root = ET.parse(path).getroot()
except ET.ParseError:
    sys.exit(1)
contains = key.startswith("~")
want = key[1:] if contains else key
for node in root.iter("node"):
    values = [node.get("resource-id", ""), node.get("content-desc", ""), node.get("text", "")]
    if any((want in v) if contains else (v == want) for v in values):
        x1, y1, x2, y2 = map(int, re.findall(r"\d+", node.get("bounds")))
        if x2 > x1 and y2 > y1:
            print((x1 + x2) // 2, (y1 + y2) // 2)
            sys.exit(0)
sys.exit(1)
PY
}

# front: brings the app back if something else took the screen (the
# emulator may be shared with other test runs).
front() {
  adb shell dumpsys activity activities 2>/dev/null | grep -m1 topResumedActivity | grep -q "$PACKAGE/" && return 0
  log "(the app lost the screen; bringing it back)"
  adb shell am start -n "$PACKAGE/.MainActivity" >/dev/null
  sleep 1
}

# wait_for KEY [SECONDS]: waits until KEY is on screen.
wait_for() {
  local deadline=$((SECONDS + ${2:-20}))
  while [ $SECONDS -lt $deadline ]; do
    front
    dump
    find_node "$1" >/dev/null && return 0
    sleep 1
  done
  return 1
}

# tap KEY [SECONDS]: waits for KEY, then taps its centre.
tap() {
  wait_for "$1" "${2:-20}" || fail "no \"$1\" on screen"
  # shellcheck disable=SC2046
  adb shell input tap $(find_node "$1")
}

# type_text TEXT: types into the focused field. `input text` wants spaces as
# %s, and the device's shell must not see & > ; or quotes, so the text goes in
# single quotes.
type_text() {
  local text
  text=$(printf '%s' "$1" | sed -e 's/ /%s/g' -e "s/'/'\\\\''/g")
  adb shell "input text '$text'"
}

# check_all: ticks every check box on screen that is not ticked yet.
check_all() {
  dump
  /usr/bin/python3 -I - "$UI/last.xml" <<'PY' | while read -r x y; do adb shell input tap "$x" "$y"; sleep 0.5; done
import re, sys, xml.etree.ElementTree as ET
for node in ET.parse(sys.argv[1]).getroot().iter("node"):
    if node.get("checkable") == "true" and node.get("checked") == "false":
        x1, y1, x2, y2 = map(int, re.findall(r"\d+", node.get("bounds")))
        print((x1 + x2) // 2, (y1 + y2) // 2)
PY
}

# fill TAG TEXT: focuses the field tagged TAG and types TEXT into it.
fill() {
  tap "$1"
  sleep 0.3
  type_text "$2"
}

# replace TAG TEXT: focuses the field tagged TAG, empties it and types TEXT.
# The cursor lands where the tap does, at times before a default such as the
# port's 22, where deleting backwards removes nothing: move to the end first.
replace() {
  tap "$1"
  sleep 0.3
  adb shell input keyevent KEYCODE_MOVE_END
  for _ in $(seq 1 12); do adb shell input keyevent KEYCODE_DEL; done
  type_text "$2"
}

back() { adb shell input keyevent KEYCODE_BACK; }

# press KEY: waits for KEY, then long-presses its centre.
press() {
  wait_for "$1" "${2:-20}" || fail "no \"$1\" on screen"
  local xy
  xy=$(find_node "$1")
  # shellcheck disable=SC2086
  adb shell input swipe $xy $xy 900
}

# hide_keyboard: closes the soft keyboard if it is up, so the timeline gets
# the whole screen; Back with no keyboard would leave the screen.
hide_keyboard() {
  if adb shell dumpsys input_method | grep -Eq 'mInputShown=true|mIsInputViewShown=true'; then
    back
    sleep 1
  fi
}

# add_host [NAME]: adds the test host at $HOST_ADDRESS:$HOST_PORT from the
# Hosts tab as iOS's Add Host goes: the address and user, the port under More
# Options, the password; trusts its key, turns on every server found, names
# the Host NAME when given, and waits for it in the list.
add_host() {
  log "add host $HOST_ADDRESS:$HOST_PORT${1:+ as $1}"
  tap "Hosts" 30
  tap "Add Host"
  fill hosts.wizard.address "$HOST_ADDRESS"
  fill hosts.wizard.user heeler
  hide_keyboard
  tap hosts.wizard.moreOptions
  replace route.port "$HOST_PORT"
  hide_keyboard
  tap route.back
  tap segment-password
  fill hosts.wizard.password heeler-pass
  hide_keyboard
  shot 01-connect
  tap hosts.wizard.primary

  log "trust the host key"
  wait_for "Trust this Host?" 30 || fail "no trust prompt"
  wait_for "~SHA256:" 5 || fail "no fingerprint on the trust prompt"
  shot 02-trust
  tap "Trust and Continue"

  # Every server found, running or not: on the Herdr TUI and Herdr Core
  # hosts tmux is installed but not running, so the Host has a server that
  # stays down beside the one that connects, as on a Mac with Herdr and tmux.
  log "turn on every server found and save"
  wait_for "~Add Host with" 40 || fail "no servers step"
  check_all
  if [ -n "${1:-}" ]; then
    fill hosts.wizard.name "$1"
    hide_keyboard
  fi
  shot 03-servers
  tap "~Add Host with"
  wait_for "${1:-~heeler@}" 30 || fail "the host is not listed"
}

[ "${SMOKE_LIB:-0}" = 1 ] && return 0

# --- the journey ---------------------------------------------------------------

APK="${1:-$ANDROID_DIR/app/app/build/outputs/apk/debug/app-debug.apk}"
[ -f "$APK" ] || fail "no APK at $APK; run build-app.sh"
adb get-state >/dev/null 2>&1 || fail "no emulator; run emulator.sh start"
nc -z 127.0.0.1 "$HOST_PORT" 2>/dev/null || fail "no test host on port $HOST_PORT; run test-host.sh start"
rm -f "$UI"/*.png
TERMINAL="~id/terminal_view"

log "install $(basename "$APK")"
adb uninstall "$PACKAGE" >/dev/null 2>&1 || true
adb install "$APK" >/dev/null || fail "install"
if [ -n "${HEELER_SMOKE_LOCALE:-}" ]; then
  adb shell cmd locale set-app-locales "$PACKAGE" --locales "$HEELER_SMOKE_LOCALE" >/dev/null 2>&1 || true
fi
adb logcat -c
adb shell am start -W -n "$PACKAGE/.MainActivity" >/dev/null

add_host
# One connected server makes the Host connected, as on iOS (ADR 0058).
wait_for "Connected" 30 || fail "the host is not under Connected"
dump
find_node "~Trying" >/dev/null && fail "the host is under Trying while a server of it is connected"
shot 04-hosts

log "see the agent"
tap "Agents"
wait_for agent-row 40 || fail "no agent listed"
shot 05-agents

log "group the agents By Host and By Workspace as on iOS"
tap Presentation
tap "By Host"
wait_for host-section 10 || fail "no Host header By Host"
tap Presentation
tap "By Workspace"
wait_for workspace-heading 10 || fail "no workspace card By Workspace"
shot 05-agents-by-workspace
tap Presentation
tap "All Agents"
wait_for agent-row 10 || fail "no agents listed after going back to All Agents"
tap agent-row

log "read the status line, switch agents and open the agent's menu as on iOS"
wait_for "~Claude Code v" 30 || fail "the agent's terminal shows nothing"
# The test folders are Checkouts with changes (testhost/setup-user.sh).
wait_for agent-status-git 30 || fail "no branch on the status line"
wait_for "~main" 5 || fail "the status line does not name the branch"
wait_for "~ ms" 30 || fail "no latency on the status line"
shot 05a-agent-status
tap More
wait_for "Back to Console" 10 || fail "the agent's menu did not open"
tap Agent
wait_for "~Close Agent" 10 || fail "no Close Agent in the agent's menu"
shot 05b-agent-menu
back
# The second agent runs in ~/web-app; its chip opens it in this screen's place.
wait_for switcher-chip 10 || fail "no agent switcher"
dump
chip=$(/usr/bin/python3 -I - "$UI/last.xml" <<'PY'
import re, sys, xml.etree.ElementTree as ET
chips = [n for n in ET.parse(sys.argv[1]).getroot().iter("node") if n.get("resource-id") == "switcher-chip"]
if len(chips) > 1:
    x1, y1, x2, y2 = map(int, re.findall(r"\d+", chips[1].get("bounds")))
    print((x1 + x2) // 2, (y1 + y2) // 2)
PY
)
[ -n "$chip" ] || fail "the switcher lists one agent"
# shellcheck disable=SC2086
adb shell input tap $chip
wait_for "~feature/login" 30 || fail "switching did not open the second agent"
shot 05c-switched
tap "Back"
tap agent-row

log "type into its terminal"
wait_for "~Claude Code v" 30 || fail "the agent's terminal shows nothing"
tap "$TERMINAL"
sleep 1
type_text "echo heeler-ok"
adb shell input keyevent KEYCODE_ENTER
# The stand-in agent echoes what it is sent.
wait_for "~Echo from the test host: echo heeler-ok" 20 || fail "the agent's terminal did not echo heeler-ok"
shot 06-agent-terminal

log "read its chat"
tap "Show Chat"
# The reply to what was typed above, read back from the agent's transcript.
wait_for "~Echo from the test host: echo heeler-ok" 40 || fail "no transcript in chat"
shot 07-chat

log "send a message"
wait_for "Message Agent" 20 || fail "no composer"
fill composer "hello from android"
tap "Send"
wait_for "~Echo from the test host: hello from android" 40 || fail "no reply to the message in chat"
shot 08-chat-sent

log "read Markdown as iOS draws it"
fill composer "markdown"
tap "Send"
wait_for "~That is all." 40 || fail "no reply to markdown"
hide_keyboard
# Styled runs, not Markdown source: no asterisks or backticks, and a table.
wait_for markdown-table 10 || fail "no Markdown table"
# On a short screen the paragraph sits above the table: scroll back to it.
for _ in 1 2 3; do
  find_node "~The bold claim, an aside, a retracted line and inline_code() sit" >/dev/null && break
  adb shell input swipe 540 900 540 1500 400
  sleep 1
  dump
done
find_node "~The bold claim, an aside, a retracted line and inline_code() sit" >/dev/null \
  || fail "the Markdown reply is not drawn from its runs"
shot 08a-chat-markdown

log "fold a finished turn's tool calls as iOS does"
fill composer "tools"
tap "Send"
wait_for "~now returns 2" 40 || fail "no reply to tools"
hide_keyboard
# The turn folds behind its header; opening it shows the calls' group.
tap turn-header 20
wait_for "~Ran 2 commands, Edited 1 file" 10 || fail "no tool group in the opened turn"
shot 08b-chat-tools

log "copy a row's text and jump between prompts as on iOS"
press tool-group
tap "Select Text"
wait_for select-text-done 10 || fail "no Select Text sheet"
shot 08b2-select-text
tap select-text-done
wait_for "Earlier message" 10 || fail "no jump control over a long conversation"
tap "Collapse Current Trajectory"

log "answer a question form on its card, a multi-select question first"
fill composer "askform"
tap "Send"
wait_for blocked-card 40 || fail "no question card"
hide_keyboard
tap "Red"
tap "Blue"
shot 08c-chat-question
tap blocked-submit
tap "Small"
tap blocked-submit
wait_for "~Colors: Red, Blue; Size: Small" 60 || fail "the form's answers did not reach the agent"
tap "Show Agent Terminal"
tap "Back"

log "type into the shell"
tap "Terminals"
# The test hosts list one plain shell, the agent's pane being an agent.
wait_for terminal-row 15 || fail "no shell listed"
shot 08d-terminals
# By Host, as on iOS: the Host's header over its workspaces.
tap "Terminal list presentation"
tap "By Host"
wait_for terminal-host-section 10 || fail "no Host header in the Terminals list By Host"
tap "Terminal list presentation"
tap "By Workspace"
tap terminal-row
wait_for "$TERMINAL" 20 || fail "no shell terminal"
# No title over the shell, as on iOS; its menu closes it.
tap More
wait_for "Close Terminal" 10 || fail "no Close Terminal in the shell's menu"
back
sleep 2
tap "$TERMINAL"
sleep 1
type_text "echo heeler-ok"
adb shell input keyevent KEYCODE_ENTER
wait_for "~$(printf '\nheeler-ok')" 20 || fail "the shell did not echo heeler-ok"
shot 09-shell
tap "Back"

log "start an agent from the Agents list's New menu"
tap "Agents"
tap New
tap "New Agent"
# The test hosts' login PATH has a claude (testhost/setup-user.sh).
wait_for "Claude Code" 60 || fail "New Agent found no agents on the host"
tap new-agent-start
wait_for "~Claude Code v" 60 || fail "the new agent's terminal shows nothing"
shot 09a-new-agent
tap "Back"

log "restart: the host and its trusted key must survive the process"
adb shell input keyevent KEYCODE_HOME
sleep 3
adb shell am force-stop "$PACKAGE"
# A release build is not debuggable, so only a debug build can show the file.
if adb shell run-as "$PACKAGE" true 2>/dev/null; then
  adb shell run-as "$PACKAGE" ls files/config | grep -q 'defaults\.plist' || fail "no files/config/defaults.plist"
fi
adb shell am start -W -n "$PACKAGE/.MainActivity" >/dev/null
tap "Hosts" 30
wait_for "~heeler@" 20 || fail "the host was not kept across a restart (bridge-issues.md #2)"
wait_for "Connected" 30 || fail "the host did not reconnect after a restart"
dump
find_node "~host key" >/dev/null && fail "the host key is no longer trusted after a restart"
shot 10-restart

echo PASS
