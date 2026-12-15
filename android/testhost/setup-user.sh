#!/bin/sh
# Runs as heeler when the test host starts (entrypoint.sh). The Claude Code
# stand-in (./claude) runs in the directory its captured transcript was
# recorded in, beside a plain shell, on the test host's backend:
#   tmux   session `main`: window 0 the stand-in, window 1 the shell.
#   herdr  a headless herdr server, workspace `main` (w1): tab 1 the
#          stand-in (pane w1:p1), tab 2 the shell.
#   core   herdr-core with no desktop app: terminals `claude` and `shell`.
set -e
BACKEND="${1:-tmux}"
DIR=/private/tmp/heeler-tmp-chat/probe-claude
SESSION=faf3ddf8-b1aa-44b1-8285-b062ad473e0d
PROJECT="$HOME/.claude/projects/-private-tmp-heeler-tmp-chat-probe-claude"
mkdir -p "$PROJECT"
cp /opt/chatfixtures/probe1-transcript.jsonl "$PROJECT/$SESSION.jsonl"
# Named claude both as the process (comm) and as argv[0], as the native
# installer's binary is: python3 through a symlink called claude.
mkdir -p "$HOME/.fake" && ln -sf /usr/bin/python3 "$HOME/.fake/claude"
CLAUDE='PATH="$HOME/.fake:$PATH" exec claude /opt/testhost/claude'
case "$BACKEND" in
  tmux)
    tmux new-session -d -s main -x 120 -y 40 -c "$DIR"
    tmux send-keys -t main:0 "$CLAUDE" Enter
    tmux new-window -d -t main:1 -c "$HOME" ;;
  herdr)
    setsid -f herdr server >"$HOME/herdr-server.log" 2>&1 </dev/null
    tries=0
    until [ -S "$HOME/.config/herdr/herdr.sock" ]; do
      tries=$((tries + 1)) && [ "$tries" -le 50 ] || { echo "herdr server did not start" >&2; exit 1; }
      sleep 0.2
    done
    herdr workspace create --label main --cwd "$DIR" >/dev/null
    herdr pane run w1:p1 "$CLAUDE" >/dev/null
    herdr tab create --workspace w1 --cwd "$HOME" --no-focus >/dev/null ;;
  core)
    CORE="$HOME/.local/bin/herdr-core"
    "$CORE" server start >/dev/null
    # By path: the core's PATH does not hold ~/.fake.
    "$CORE" run --bg --name claude --cwd "$DIR" "$HOME/.fake/claude" /opt/testhost/claude >/dev/null
    "$CORE" run --bg --name shell --cwd "$HOME" bash >/dev/null ;;
  *) echo "unknown backend $BACKEND" >&2; exit 2 ;;
esac
