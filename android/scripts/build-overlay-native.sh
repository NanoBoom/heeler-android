#!/usr/bin/env bash
# libtailscale (tsnet behind a C API) for Android arm64, from the pins
# heeler-overlay-natives builds the iOS app's CTailscale from: its
# sources.lock names the Go toolchain, the libtailscale commit, the
# tailscale.com module (its go.mod and go.sum) and the patches. Built with the
# NDK's clang for aarch64-linux-android28.
#
# usage: build-overlay-native.sh        # $WORK/overlay-native/android-arm64
#
# Go builds a shared library here, not the c-archive iOS links: the Go
# toolchain supports -buildmode=c-archive on no Android target. The C API
# (tailscale.h and Heeler's heeler_tailscale_* calls) is the same. tailcat
# (heeler_tailcat.go) is left out: the Android app embeds Tailscale only.
# heeler_tailscale_android.go (beside this script) joins the package: it lists
# network interfaces with getifaddrs, as Android's app sandbox requires.
#
# Every download is checked: the heeler-overlay-natives and libtailscale
# archives and the Go toolchain by SHA-256, Go modules by the pinned go.sum.
set -euo pipefail
source "$(dirname "$0")/common.sh"

NATIVES_COMMIT=3af22f75a78f5b52fd41c50773af0b8c46831590 # tag v1.2.0, Packages/HeelerOverlay/Package.swift
NATIVES_ARCHIVE_SHA256=88ed7c84da91ff52e1355fb37b5d87ba713ac9fd1d31016e9806af83abf99a13
NATIVES_URL="https://github.com/ZingerLittleBee/heeler-overlay-natives/archive/$NATIVES_COMMIT.tar.gz"
API=28

DL="$WORK/downloads/overlay"
OUT="$WORK/overlay-native/android-arm64"
SCRATCH="$WORK/overlay-native/work"
mkdir -p "$DL" "$OUT"

die() { echo "build-overlay-native: $*" >&2; exit 1; }
sha256_of() { shasum -a 256 "$1" | awk '{print $1}'; }

# fetch <file> <sha256> <url>...: downloads once, from the first URL that
# answers, and refuses a file whose hash differs.
fetch() {
  local file="$DL/$1" want="$2" url
  shift 2
  if [ ! -f "$file" ] || [ "$(sha256_of "$file")" != "$want" ]; then
    rm -f "$file"
    for url in "$@"; do
      curl -fsSL --retry 2 -o "$file.part" "$url" && mv "$file.part" "$file" && break
    done
  fi
  [ -f "$file" ] || die "could not download $1"
  [ "$(sha256_of "$file")" = "$want" ] || die "$1: SHA-256 $(sha256_of "$file"), expected $want"
  echo "$file"
}

# lock <NAME>: a value from heeler-overlay-natives' sources.lock, read as
# text (the file is never sourced).
lock() {
  sed -n "s/^$1=\"\(.*\)\"$/\1/p" "$NATIVES/sources.lock" | head -1 | grep . || die "sources.lock has no $1"
}

rm -rf "$SCRATCH" && mkdir -p "$SCRATCH"
SCRATCH="$(cd "$SCRATCH" && pwd -P)"

NATIVES="$SCRATCH/natives"
mkdir -p "$NATIVES"
tar -xzf "$(fetch natives-$NATIVES_COMMIT.tar.gz "$NATIVES_ARCHIVE_SHA256" "$NATIVES_URL")" \
  -C "$NATIVES" --strip-components 1

GO_VERSION="$(lock GO_VERSION)"
LIBTAILSCALE_COMMIT="$(lock LIBTAILSCALE_COMMIT)"
TAILSCALE_MODULE_VERSION="$(lock TAILSCALE_MODULE_VERSION)"
GO_TARBALL="$(basename "$(lock GO_URL)")"
[ "$GO_TARBALL" = "$GO_VERSION.darwin-arm64.tar.gz" ] || die "unexpected Go archive $GO_TARBALL"

GO_ARCHIVE="$(fetch "$GO_TARBALL" "$(lock GO_SHA256)" \
  "https://dl.google.com/go/$GO_TARBALL" "https://golang.google.cn/dl/$GO_TARBALL")"
LIBTAILSCALE_ARCHIVE="$(fetch "libtailscale-$LIBTAILSCALE_COMMIT.tar.gz" "$(lock LIBTAILSCALE_ARCHIVE_SHA256)" \
  "https://github.com/tailscale/libtailscale/archive/$LIBTAILSCALE_COMMIT.tar.gz")"

mkdir -p "$SCRATCH/go" "$SCRATCH/libtailscale"
tar -xzf "$GO_ARCHIVE" -C "$SCRATCH/go" --strip-components 1
SOURCE="$SCRATCH/libtailscale"
tar -xzf "$LIBTAILSCALE_ARCHIVE" -C "$SOURCE" --strip-components 1

# The committed go.mod and go.sum replace libtailscale's (an older
# tailscale.com); heeler_tailscale.go joins its package main.
[ "$(sha256_of "$NATIVES/native/tailscale/go.mod")" = "$(lock LIBTAILSCALE_GO_MOD_SHA256)" ] || die "go.mod hash"
[ "$(sha256_of "$NATIVES/native/tailscale/go.sum")" = "$(lock LIBTAILSCALE_GO_SUM_SHA256)" ] || die "go.sum hash"
cp "$NATIVES/native/tailscale/go.mod" "$NATIVES/native/tailscale/go.sum" "$SOURCE/"
cp "$NATIVES/native/tailscale/heeler_tailscale.go" "$SOURCE/"
cp "$ANDROID_DIR/scripts/heeler_tailscale_android.go" "$SOURCE/"

export GOROOT="$SCRATCH/go"
export PATH="$GOROOT/bin:$PATH"
export GOTOOLCHAIN=local GOPATH="$SCRATCH/gopath"
export GOMODCACHE="$WORK/downloads/go-mod" GOCACHE="$WORK/cache/go-build"
export GOFLAGS="-mod=readonly -modcacherw"
export GOPROXY="${HEELER_GOPROXY:-https://proxy.golang.org,https://goproxy.cn}"
export GOSUMDB=sum.golang.org GONOSUMDB="" GOPRIVATE="" GOINSECURE=""
unset GOEXPERIMENT GOWORK
[ "$(go env GOVERSION)" = "$GO_VERSION" ] || die "Go reports $(go env GOVERSION), expected $GO_VERSION"

# tailscale.com from the module cache (checked against go.sum), patched as
# for iOS, and used through a go.work.
TS_DIR="$(cd "$SOURCE" && go mod download -json "tailscale.com@$TAILSCALE_MODULE_VERSION" \
  | sed -n 's/^[[:space:]]*"Dir": "\(.*\)",$/\1/p')"
[ -d "$TS_DIR" ] || die "tailscale.com module not found"
TS_WORK="$SCRATCH/tailscale.com"
cp -R "$TS_DIR" "$TS_WORK" && chmod -R u+w "$TS_WORK"
for entry in $(lock TAILSCALE_PATCHES); do
  name="${entry%%:*}"
  patch_file="$NATIVES/patches/tailscale/$name"
  [ "$(sha256_of "$patch_file")" = "${entry##*:}" ] || die "$name hash"
  patch -d "$TS_WORK" -p1 --fuzz=0 --batch --forward --silent <"$patch_file" || die "$name does not apply"
done
printf 'go %s\n\nuse (\n\t%s\n\t%s\n)\n' "${GO_VERSION#go}" "$SOURCE" "$TS_WORK" >"$SCRATCH/go.work"

# The iOS build's feature list (scripts/lib/tailscale.sh) without its `ios` tag.
TAGS="$(sed -n '/local -a tailscale_tag_list=(/,/)/p' "$NATIVES/scripts/lib/tailscale.sh" \
  | grep -o 'ts_omit_[a-z0-9_]*' | paste -sd, -)"
[ -n "$TAGS" ] || die "no build tags found"

CC="$NDK_BIN/bin/aarch64-linux-android$API-clang"
[ -x "$CC" ] || die "no NDK clang at $CC (run setup.sh)"
(
  cd "$SOURCE"
  env CGO_ENABLED=1 GOOS=android GOARCH=arm64 CC="$CC" \
    CGO_CFLAGS="-O2 -ffile-prefix-map=$SCRATCH=/heeler" CGO_LDFLAGS="-Wl,-soname,libtailscale.so" \
    GOWORK="$SCRATCH/go.work" \
    go build -p "${HEELER_GO_JOBS:-2}" -trimpath -buildvcs=false -tags "$TAGS" \
      -ldflags "-s -w -buildid=" -buildmode=c-shared \
      -o "$SCRATCH/out/libtailscale.so" .
)
(cd "$SOURCE" && go mod verify >/dev/null)

cp "$SCRATCH/out/libtailscale.so" "$OUT/libtailscale.so"
cp "$SOURCE/tailscale.h" "$OUT/tailscale.h"
cp "$SOURCE/LICENSE" "$OUT/libtailscale-LICENSE"
{
  echo "libtailscale $LIBTAILSCALE_COMMIT, tailscale.com $TAILSCALE_MODULE_VERSION, $GO_VERSION"
  echo "heeler-overlay-natives $NATIVES_COMMIT: go.mod, go.sum, heeler_tailscale.go, patches $(lock TAILSCALE_PATCHES | tr ' ' '\n' | cut -d: -f1 | paste -sd, -)"
  echo "heeler_tailscale_android.go sha256 $(sha256_of "$SOURCE/heeler_tailscale_android.go")"
  echo "GOOS=android GOARCH=arm64 -buildmode=c-shared, NDK clang API $API"
  echo "sha256 $(sha256_of "$OUT/libtailscale.so")  libtailscale.so"
} >"$OUT/PROVENANCE.txt"
cat "$OUT/PROVENANCE.txt"
