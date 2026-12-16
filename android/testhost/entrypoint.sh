#!/bin/sh
# The test host's start (android/scripts/test-host.sh): the agent fixture for
# user heeler on the backend named by $1 (tmux, the default, herdr or core),
# then sshd in the foreground.
set -e
install -d -o heeler -g heeler /private/tmp/heeler-tmp-chat/probe-claude
# Before the login, so its PATH holds ~/.local/bin, where herdr's host has
# claude and codex (setup-user.sh).
install -d -o heeler -g heeler /home/heeler/.local /home/heeler/.local/bin
su - heeler -c "/opt/testhost/setup-user.sh ${1:-tmux}"
touch /run/heeler-testhost-ready
exec /usr/sbin/sshd -D -e
