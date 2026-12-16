#!/bin/sh
# Runs as heeler when the test host starts (entrypoint.sh). The Claude Code
# stand-in (./claude) runs in the directory its captured transcript was
# recorded in, beside a plain shell, on the test host's backend:
#   tmux   session `main`: window 0 the stand-in, window 1 the shell.
#   herdr  a headless herdr server, workspace `main` (w1): tab 1 the
#          stand-in (pane w1:p1), tab 2 the shell.
#   core   herdr-core with no desktop app: terminals `claude` and `shell`.
# A second stand-in runs in ~/web-app, in a workspace of its own (tmux
# session and herdr workspace `web`, herdr-core terminal `web`), so the app
# has agents to switch between and group. Both folders are Git checkouts
# with uncommitted changes, so rows and the agent screen show a branch and
# diff totals. `claude` on the login PATH (~/.local/bin) starts one more
# stand-in, in a session of its own, for New Agent.
# On herdr, the one backend whose Usage the app reads without the Host
# Helper, the repository's plugin/ is linked and enabled, with 30 days of
# Claude Code, Codex and Antigravity CLI transcripts (usage-fixture.py) and,
# where their installers put them, the programs the plugin asks for Usage
# Limits (./cli): ~/.local/bin/claude and codex, ~/.antigravity/bin/agy. There
# ~/.local/bin/claude is ./cli, which also starts New Agent's stand-in.
# The plugin's startup hook records them as on a real Host.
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
WEB="$HOME/web-app"
WEB_SESSION=0b7d6c1e-2f4a-4c3b-9e8d-5a6b7c8d9e0f
WEB_CLAUDE="FAKE_CLAUDE_SESSION=$WEB_SESSION $CLAUDE"
# checkout DIR BRANCH: a repository with one commit, then 3 lines added, 1
# removed and a file not yet tracked.
checkout() {
  mkdir -p "$1"
  git -C "$1" init -q -b "$2"
  printf 'line %s\n' 1 2 3 4 5 6 >"$1/notes.md"
  git -C "$1" add notes.md
  git -C "$1" -c user.name=heeler -c user.email=heeler@test-host commit -q -m start
  printf 'line %s\n' 1 2 3 4 5 7 8 9 >"$1/notes.md"
  echo draft >"$1/todo.md"
}
checkout "$DIR" main
checkout "$WEB" feature/login
mkdir -p "$HOME/.local/bin"
cat >"$HOME/.local/bin/claude" <<'EOF2'
#!/bin/sh
FAKE_CLAUDE_SESSION=$(cat /proc/sys/kernel/random/uuid) exec "$HOME/.fake/claude" /opt/testhost/claude "$@"
EOF2
chmod +x "$HOME/.local/bin/claude"
# The servers started below look agents up on this PATH, as a login shell's.
export PATH="$HOME/.local/bin:$PATH"
case "$BACKEND" in
  tmux)
    tmux new-session -d -s main -x 120 -y 40 -c "$DIR"
    tmux send-keys -t main:0 "$CLAUDE" Enter
    tmux new-window -d -t main:1 -c "$HOME"
    tmux new-session -d -s web -x 120 -y 40 -c "$WEB"
    tmux send-keys -t web:0 "$WEB_CLAUDE" Enter ;;
  herdr)
    /opt/testhost/usage-fixture.py
    mkdir -p "$HOME/.antigravity/bin"
    # In place of the New Agent wrapper above; ./cli starts that stand-in too.
    ln -sf /opt/testhost/cli "$HOME/.local/bin/claude"
    ln -s /opt/testhost/cli "$HOME/.local/bin/codex"
    ln -s /opt/testhost/cli "$HOME/.antigravity/bin/agy"
    # The plugin, built as its manifest's [[build]] says (from the image's
    # npm cache; the network only for what a newer lock file adds), and
    # linked before the server starts its startup hook.
    cp -R /opt/heeler-plugin "$HOME/heeler-plugin"
    (cd "$HOME/heeler-plugin" && npm ci --omit=dev --prefer-offline --silent)
    herdr plugin link "$HOME/heeler-plugin" >/dev/null
    setsid -f herdr server >"$HOME/herdr-server.log" 2>&1 </dev/null
    tries=0
    until [ -S "$HOME/.config/herdr/herdr.sock" ]; do
      tries=$((tries + 1)) && [ "$tries" -le 50 ] || { echo "herdr server did not start" >&2; exit 1; }
      sleep 0.2
    done
    herdr workspace create --label main --cwd "$DIR" >/dev/null
    herdr pane run w1:p1 "$CLAUDE" >/dev/null
    herdr tab create --workspace w1 --cwd "$HOME" --no-focus >/dev/null
    herdr workspace create --label web --cwd "$WEB" >/dev/null
    herdr pane run w2:p1 "$WEB_CLAUDE" >/dev/null ;;
  core)
    CORE="$HOME/.local/bin/herdr-core"
    "$CORE" server start >/dev/null
    # By path: the core's PATH does not hold ~/.fake.
    "$CORE" run --bg --name claude --cwd "$DIR" "$HOME/.fake/claude" /opt/testhost/claude >/dev/null
    "$CORE" run --bg --name shell --cwd "$HOME" bash >/dev/null
    "$CORE" run --bg --name web --cwd "$WEB" env FAKE_CLAUDE_SESSION=$WEB_SESSION "$HOME/.fake/claude" /opt/testhost/claude >/dev/null ;;
  *) echo "unknown backend $BACKEND" >&2; exit 2 ;;
esac
