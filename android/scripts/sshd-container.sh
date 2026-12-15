#!/usr/bin/env bash
# Starts (or stops) the OpenSSH test server the smoke checks use: password
# login heeler/smoke-pass, forwarding on, and a Unix socket at
# /tmp/herdr-mock.sock that answers each line with {"echo":<line>}.
# usage: sshd-container.sh start [docker run args...] | stop
set -euo pipefail
if [ "$1" = stop ]; then
  docker rm -f heeler-sshd >/dev/null 2>&1 || true
  docker network rm heeler-smoke >/dev/null 2>&1 || true
  exit 0
fi
shift
"$0" stop
docker network create heeler-smoke >/dev/null
# The first run installs OpenSSH into an image; later runs start offline.
if ! docker image inspect heeler-smoke-sshd:1 >/dev/null 2>&1; then
  docker run --name heeler-sshd-setup alpine:3.20 sh -c '
    apk add --no-cache openssh socat >/dev/null && ssh-keygen -A >/dev/null &&
    adduser -D heeler && echo "heeler:smoke-pass" | chpasswd &&
    sed -i "s/^#\?PasswordAuthentication.*/PasswordAuthentication yes/; s/^AllowTcpForwarding no/AllowTcpForwarding yes/" /etc/ssh/sshd_config &&
    printf "#!/bin/sh\nread -r line\nprintf \"{\\\\\"echo\\\\\":%%s}\\\\n\" \"\$line\"\n" >/tmp/reply.sh && chmod +x /tmp/reply.sh'
  docker commit --change 'CMD ["sh","-c","(socat UNIX-LISTEN:/tmp/herdr-mock.sock,fork,mode=777 EXEC:/tmp/reply.sh &) && exec /usr/sbin/sshd -D -e"]' \
    heeler-sshd-setup heeler-smoke-sshd:1 >/dev/null
  docker rm heeler-sshd-setup >/dev/null
fi
docker run -d --name heeler-sshd --network heeler-smoke "$@" heeler-smoke-sshd:1 >/dev/null
for _ in $(seq 1 30); do docker logs heeler-sshd 2>&1 | grep -q 'Server listening' && exit 0; sleep 2; done
echo "sshd did not start" >&2; exit 1
