#!/usr/bin/env bash
# Builds the local docker image the Linux checks run in: Debian stable with the
# swift.org toolchain (PGP-verified) and the packages HeelerKit's build and
# tests need. Builds from debian:stable-slim, so no Docker Hub pull of a Swift
# image is needed. Skips the work when the image exists.
# Set APT_MIRROR (e.g. http://mirrors.ustc.edu.cn) when deb.debian.org is slow.
set -euo pipefail
source "$(dirname "$0")/common.sh"
IMAGE="${HEELER_LINUX_IMAGE:-heeler-swift-linux:$SWIFT_VERSION}"
docker image inspect "$IMAGE" >/dev/null 2>&1 && { echo "$IMAGE exists"; exit 0; }

DL="$WORK/downloads/swift-linux"; mkdir -p "$DL"
URL="https://download.swift.org/swift-$SWIFT_VERSION-release/debian13-aarch64/swift-$SWIFT_VERSION-RELEASE/swift-$SWIFT_VERSION-RELEASE-debian13-aarch64.tar.gz"
[ -f "$DL/swift.tar.gz" ] || curl -fSL -o "$DL/swift.tar.gz" "$URL"
curl -fsSL -o "$DL/swift.tar.gz.sig" "$URL.sig"
GNUPGHOME="$(mktemp -d)"; export GNUPGHOME
curl -fsSL https://www.swift.org/keys/all-keys.asc | gpg --quiet --import
gpg --verify "$DL/swift.tar.gz.sig" "$DL/swift.tar.gz" 2>&1 | grep -q 'Good signature'
rm -rf "$GNUPGHOME"

docker rm -f heeler-linux-image-build >/dev/null 2>&1 || true
docker run --name heeler-linux-image-build -e APT_MIRROR="${APT_MIRROR:-}" -v "$DL:/dl:ro" debian:stable-slim bash -c '
  set -e
  [ -n "$APT_MIRROR" ] && sed -i "s#http://deb.debian.org#$APT_MIRROR#g" /etc/apt/sources.list.d/debian.sources
  export DEBIAN_FRONTEND=noninteractive
  apt-get update -qq
  apt-get install -y -qq --no-install-recommends binutils git gnupg2 libc6-dev libcurl4-openssl-dev \
    libedit2 libgcc-14-dev libncurses6 libpython3-dev libsqlite3-0 libsqlite3-dev libstdc++-14-dev \
    libxml2-dev libz3-dev pkg-config tzdata unzip zlib1g-dev ca-certificates cmake ninja-build \
    libssl-dev python3 openssh-server socat >/dev/null
  apt-get clean
  mkdir -p /opt/swift && tar -xzf /dl/swift.tar.gz -C /opt/swift --strip-components=1'
docker commit --change 'ENV PATH=/opt/swift/usr/bin:/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin' \
  heeler-linux-image-build "$IMAGE" >/dev/null
docker rm heeler-linux-image-build >/dev/null
docker run --rm "$IMAGE" swift --version | head -1
