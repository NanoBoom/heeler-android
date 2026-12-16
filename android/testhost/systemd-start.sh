#!/bin/sh
# The systemd test host's start (test-host.sh start systemd), run by
# heeler-testhost.service once systemd is up: the tmux fixture as on the tmux
# host (entrypoint.sh, setup-user.sh), with 30 days of transcripts and the
# programs whose Usage Limits the Host Helper asks for, as on the Herdr TUI
# host. sshd runs as systemd's ssh.service.
set -e
install -d -o heeler -g heeler /private/tmp/heeler-tmp-chat/probe-claude
install -d -o heeler -g heeler /home/heeler/.local /home/heeler/.local/bin
su - heeler -c '/opt/testhost/setup-user.sh tmux && /opt/testhost/usage-fixture.py &&
  mkdir -p ~/.antigravity/bin && ln -sf /opt/testhost/cli ~/.local/bin/claude &&
  ln -sf /opt/testhost/cli ~/.local/bin/codex && ln -sf /opt/testhost/cli ~/.antigravity/bin/agy'
touch /run/heeler-testhost-ready
