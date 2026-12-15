#!/bin/sh
# Runs as heeler when the test host starts. One tmux session, `main`:
# window 0 runs the Claude Code stand-in (./claude) in the directory its
# captured transcript was recorded in, window 1 is a plain shell.
set -e
DIR=/private/tmp/heeler-tmp-chat/probe-claude
SESSION=faf3ddf8-b1aa-44b1-8285-b062ad473e0d
PROJECT="$HOME/.claude/projects/-private-tmp-heeler-tmp-chat-probe-claude"
mkdir -p "$PROJECT"
cp /opt/chatfixtures/probe1-transcript.jsonl "$PROJECT/$SESSION.jsonl"
tmux new-session -d -s main -x 120 -y 40 -c "$DIR"
# Named claude both as the process (comm) and as argv[0], as the native
# installer's binary is: python3 through a symlink called claude.
mkdir -p "$HOME/.fake" && ln -sf /usr/bin/python3 "$HOME/.fake/claude"
tmux send-keys -t main:0 'PATH="$HOME/.fake:$PATH" exec claude /opt/testhost/claude' Enter
tmux new-window -d -t main:1 -c "$HOME"
