#!/bin/sh
# The test host's start (android/scripts/test-host.sh): the agent fixture for
# user heeler, then sshd in the foreground.
set -e
install -d -o heeler -g heeler /private/tmp/heeler-tmp-chat/probe-claude
su - heeler -c /opt/testhost/setup-user.sh
touch /run/heeler-testhost-ready
exec /usr/sbin/sshd -D -e
