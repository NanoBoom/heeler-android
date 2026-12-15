#!/usr/bin/env bash
# An arm64 Android 15 emulator (AOSP image, no Google services, like phones
# sold in mainland China) for running the app without a phone.
# usage: emulator.sh start   install if needed, boot headless, wait for boot
#        emulator.sh stop
# The emulator reaches the Mac's localhost as 10.0.2.2; `adb reverse` works too.
set -euo pipefail
source "$(dirname "$0")/common.sh"
SDK="$WORK/android-sdk"
export ANDROID_SDK_ROOT="$SDK" ANDROID_HOME="$SDK" ANDROID_AVD_HOME="$WORK/avd"
DL="$WORK/downloads/android-sdk"
GOOGLE="https://dl.google.com/android/repository"
SERIAL=emulator-5554

fetch() { # zip sha1 url
  [ -f "$DL/$1" ] || curl -fsSL -o "$DL/$1" "$3"
  echo "$2  $DL/$1" | shasum -a 1 -c - >/dev/null
}

install() {
  mkdir -p "$DL"
  if [ ! -x "$SDK/emulator/emulator" ]; then
    fetch emulator.zip 3ec739595d44092e835f006d806dd380bc8d6dd7 "$GOOGLE/emulator-darwin_aarch64-16970787.zip"
    unzip -q "$DL/emulator.zip" -d "$SDK"
  fi
  # The emulator treats an SDK without platform-tools as invalid.
  if [ ! -d "$SDK/platform-tools" ]; then
    fetch platform-tools.zip d3a7b6bec229a1f6d4a820ca5b22eefbafdeb08f "$GOOGLE/platform-tools_r37.0.4-darwin.zip"
    unzip -q "$DL/platform-tools.zip" -d "$SDK"
  fi
  local image="$SDK/system-images/android-35/default/arm64-v8a"
  if [ ! -f "$image/system.img" ]; then
    fetch sysimg-35.zip 2026a06409db630b56711afdbffb457c1dbaed49 "$GOOGLE/sys-img/android/arm64-v8a-35_r02.zip"
    mkdir -p "$(dirname "$image")" && unzip -q "$DL/sysimg-35.zip" -d "$(dirname "$image")"
  fi
  if [ ! -f "$ANDROID_AVD_HOME/heeler.ini" ]; then
    mkdir -p "$ANDROID_AVD_HOME/heeler.avd"
    printf 'avd.ini.encoding=UTF-8\npath=%s\ntarget=android-35\n' "$ANDROID_AVD_HOME/heeler.avd" \
      >"$ANDROID_AVD_HOME/heeler.ini"
    cat >"$ANDROID_AVD_HOME/heeler.avd/config.ini" <<'EOF'
AvdId=heeler
avd.ini.displayname=heeler
abi.type=arm64-v8a
hw.cpu.arch=arm64
hw.cpu.ncore=4
image.sysdir.1=system-images/android-35/default/arm64-v8a/
tag.id=default
tag.display=Default Android System Image
hw.ramSize=3072
disk.dataPartition.size=6G
hw.lcd.width=1080
hw.lcd.height=2400
hw.lcd.density=420
hw.keyboard=yes
hw.gpu.enabled=yes
hw.gpu.mode=swiftshader_indirect
PlayStore.enabled=false
EOF
  fi
}

case "${1:-start}" in
  start)
    install
    if ! adb devices | grep -q "^$SERIAL"; then
      "$SDK/emulator/emulator" -avd heeler -no-window -no-audio -no-boot-anim -no-snapshot \
        -gpu swiftshader_indirect >"$WORK/logs/emulator.log" 2>&1 &
    fi
    adb -s "$SERIAL" wait-for-device
    for _ in $(seq 1 180); do
      [ "$(adb -s "$SERIAL" shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = 1 ] && break
      sleep 2
    done
    [ "$(adb -s "$SERIAL" shell getprop sys.boot_completed | tr -d '\r')" = 1 ] || { echo "emulator did not boot" >&2; exit 1; }
    adb -s "$SERIAL" shell settings put global window_animation_scale 0 >/dev/null
    adb -s "$SERIAL" shell settings put global transition_animation_scale 0 >/dev/null
    echo "booted: $SERIAL, Android $(adb -s "$SERIAL" shell getprop ro.build.version.release | tr -d '\r')"
    ;;
  stop)
    adb -s "$SERIAL" emu kill >/dev/null 2>&1 || true
    ;;
esac
