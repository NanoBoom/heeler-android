# Heeler on Android

Heeler's Swift core (`Packages/HeelerSSH`, `Packages/HeelerKit`) builds for
Android with the [Swift SDK for Android](https://www.swift.org/documentation/articles/swift-sdk-for-android-getting-started.html).
An Android app reuses it through JNI and supplies its own UI and platform
services. Apple builds take the same code paths as before; every Android
change sits behind `#if canImport(...)` or `#if !canImport(Darwin)`.

This directory holds the tooling and a spike app. It is not an Android app yet.
`NOTES.md` records how each target was ported and what was measured;
`decisions.tsv` is the decision log (its evidence paths point into the
author's local work directory; `commit-map.tsv` maps the commit SHAs it cites
to the rewritten history).

## Status

| Piece | State |
| --- | --- |
| HeelerSSH | builds for `aarch64-unknown-linux-android28`; runs on a phone (command line and inside an APK) |
| HeelerExtensionCore, HeelerCore, HeelerChatCore, HeelerTransport | build for Android |
| HeelerDomain | builds for Android; the whole core links into one JNI library with no undefined symbols (`-z defs`) |
| HeelerKit's own tests | 7,055 run on Linux glibc aarch64 (`test-linux.sh`): the same 11 failures as macOS (SSH E2E tests that need an environment), 17 Apple-only tests left out with reasons |
| `@MainActor` work on Android | main-queue Looper hook in `CHeelerAndroid`; runs on the emulator (`smoke-bridge.sh`) |
| Kotlin bridge (`HeelerAndroid`, `BRIDGE.md`) | hosts, console, terminals and chat over JSON and JNI; end to end on Linux against tmux, Herdr TUI and Herdr Core test hosts (`test-bridge.sh`) and through JNI on the emulator (`smoke-bridge.sh`) |
| iOS app | builds for Simulator with the CI flags; `make check-invariants` and the other CI checks pass |
| Android app (`app/`) | Compose UI for hosts, agents, terminals (Termux's libraries) and chat, drawn as the iOS app is (its colors, large titles, floating tab bar, status rings and program marks) in light and dark. Chat draws as iOS's: Markdown from styled runs, the timeline folded into finished turns and tool groups, Load Earlier Messages, pending sends, the Blocked card's decisions, question forms and plan approval, the jump control, and Copy, Copy Message and Select Text. The agent screen has iOS's status line (status, branch, diff totals, latency), agent switcher and "…" menu (rename, close, New Agent); the Agents list its filter, All Agents, By Host and By Workspace, and New Agent over `StartAgentStore`; the Terminals list By Workspace and By Host, New Terminal, and the shell screen without a title. Usage draws as iOS's Usage tab: Usage Limits with their resets, 30 days of Token Usage and estimated cost, the daily chart and calendar, and the Host scope (`smoke-usage.sh`). Host detail shows the Host Helper as iOS's Server page does, and its install sheet lists what it writes, then installs, updates, repairs, turns linger on or removes it; Usage's "needs the Host Helper" leads there (`smoke-helper.sh`). The Hosts list draws each Host's server chips, its found servers dashed, and its CPU, memory and disk line from the bridge, with Sort Hosts. Terminals use iOS's default theme (libghostty's Afterglow in dark mode, Alabaster in light), JetBrains Mono and a blinking block cursor. Agents, Terminals and Hosts rows have iOS's context menus and swipe actions. The release APK passes `smoke-app.sh` on an Android 15 emulator against tmux, Herdr TUI and Herdr Core test hosts, including Hosts kept across a force-stop. Quick start in Chinese: `QUICKSTART.zh.md` |
| Built-in Tailscale | the app joins a tailnet itself (tsnet from libtailscale, no Tailscale app or VPN) and routes Hosts through it, as iOS: Settings › Overlay Networks, sign-in with the browser or an auth key, Hosts added from the tailnet's machines. `smoke-tailscale.sh` passes offline against Headscale (BRIDGE.md, "Overlay networks") |
| Push, widgets, Live Activity equivalents | not planned (`PLAN.md`, Decided) |

## Setup

macOS with Xcode, Homebrew `cmake`, `ninja` and `openjdk@17`, and `adb`.

    android/scripts/setup.sh

It installs, per user and skipping anything present: the swift.org 6.4.3
toolchain (`~/Library/Developer/Toolchains`, next to Xcode's), the Swift SDKs
for Android and static Linux, NDK r30, and Android build-tools and platform 35.
Downloads and build output go to `android/.work` (git-ignored; override with
`HEELER_ANDROID_WORK`).

## Commands

| Command | What it does |
| --- | --- |
| `scripts/build-native.sh android` / `musl` / `linux` | libssh2 from the pin in `Packages/HeelerSSH/Sources.lock`, on the SDK's BoringSSL (Android), the sysroot's OpenSSL (musl) or Debian's OpenSSL 3 in docker (glibc) |
| `scripts/build-core.sh [TARGET] [--files]` | cross-compiles a HeelerKit target (default `HeelerDomain`) and summarizes errors; `PLATFORM=musl` for Linux |
| `scripts/smoke-linux.sh` | HeelerSSH on Linux musl in docker against OpenSSH: DNS, auth, exec, direct-streamlocal |
| `scripts/linux-image.sh` | builds the local `heeler-swift-linux:6.4.3` docker image (Debian stable, swift.org's PGP-verified toolchain) without Docker Hub; `APT_MIRROR` for a closer Debian mirror |
| `zlib-interop/run.sh` | NSData `.zlib` both ways between Apple's Foundation and HeelerPlatformCompat (Linux) |
| `scripts/test-linux.sh [swift test args]` | HeelerSSH's and HeelerKit's own unit tests on Linux glibc aarch64 (corelibs Foundation) in the image from `linux-image.sh`; `PACKAGES=HeelerKit` for one package, logs in `.work/logs/linux-tests-*.log` |
| `scripts/smoke-device.sh` | the same plus a URLSession request, on the connected phone as a command-line binary |
| `markdown-diff/run.sh [CORPUS]`, `markdown-diff/blocks.sh [CORPUS]` | Chat's Markdown off Apple (Linux musl in docker) against Apple's Foundation, run for run and block for block; `markdown-diff/docs-corpus.py DIR` writes the repository-docs and deep-nesting corpora |
| `scripts/agent-marks.py [--check]` | the iOS app's program marks (`Sources/Heeler/Resources/AgentMarks.xcassets/AgentMark`) as the app's vector drawables and their table (`ui/AgentMarks.kt`) |
| `scripts/glyphs.py [--check]` | the SF Symbols the iOS app shows, as look-alikes from Lucide's line icons (`lucide-static`, pinned by version and SHA-256), written as the app's ImageVectors with `glyph(symbol)` for names the bridge sends (`ui/Glyphs.kt`); Lucide's license in `app/LICENSE-lucide.txt` |
| `scripts/build-jni.sh` | `libheelerandroid.so`, `libc++_shared.so` and `libtailscale.so` for the Gradle app, in `.work/jniLibs/arm64-v8a` |
| `scripts/build-overlay-native.sh` | `libtailscale.so` for Android arm64 from heeler-overlay-natives' pins (Go, libtailscale, tailscale.com and its patches), every download checked by SHA-256 or go.sum |
| `scripts/test-tailnet.sh start\|stop` | a tailnet without an account: Headscale with its DERP relay, and the tmux test host joined with tailscaled |
| `scripts/smoke-tailscale.sh [native\|app]` | the built-in Tailscale end to end on the emulator against that tailnet: the library alone, then the app (`ANDROID_SERIAL` picks the device) |
| `scripts/test-host.sh start\|stop [tmux\|herdr\|core\|systemd]` | a test host the bridge tests and the app use (OpenSSH, tmux, Herdr TUI or Herdr Core, a stand-in Claude Code; `systemd`: tmux on a systemd host where the Host Helper installs; `BRIDGE.md`, "Test host") |
| `scripts/smoke-usage.sh [APK]` | the release APK's Usage tab on the emulator against the Herdr TUI and tmux test hosts: figures, limits and resets, chart, a day of the calendar, scope, dark and light; screenshots in `.work/logs/ui/usage` |
| `scripts/test-bridge.sh` | `HeelerAndroidTests` on Linux glibc against the tmux, Herdr TUI and Herdr Core test hosts; `BACKENDS=systemd` the Host Helper's install, linger, Usage and removal |
| `scripts/pack-helper.py DEST` | `DEST/helper.zlib`, the Host Helper's files packed as the iOS app packs them; `build-app.sh` ships it as an asset |
| `scripts/smoke-helper.sh [APK]` | the release APK's Host Helper on the emulator against a fresh systemd test host: Usage leads to the sheet, the files it writes, install, linger, Usage through it, removal, dark and light; screenshots in `.work/logs/ui/helper` |
| `scripts/smoke-bridge.sh` | `libheelerandroid.so` through JNI on the connected device or emulator |
| `scripts/build-apk.sh`, `scripts/smoke-apk.sh` | builds the spike APK (no Gradle) with the whole core linked in, then runs Chat's Markdown parser, the SSH steps and a URLSession request inside the app |

`prepare-packages.sh` copies the packages into `.work` and swaps HeelerSSH's
Apple xcframeworks for the Android build, so the repository stays untouched.
The checks start a throwaway OpenSSH container (`sshd-container.sh`, docker or
colima); the phone reaches it through `adb reverse`.

## What the Android app must supply

Swift calls these host seams; each throws `PlatformServiceUnavailable` (or the
Keychain error `noBackend`) until the app installs it.

| Seam | Android side |
| --- | --- |
| `KeychainSecretStore.backend` | storage sealed by an Android Keystore key |
| `NetworkPathChanges.report(_:)` | `ConnectivityManager` callbacks |
| `SharedAppGroupContainer.sharedURL` | `Context.filesDir` |
| `ImagePreparer.encoder` | decode, orient, bound and re-encode (`BitmapFactory`, `Bitmap.compress`) |
| `HeelerPlatformImageFactory.decoder` | `BitmapFactory` |
| `ComposerImageAttachment.videoReader` | `MediaMetadataRetriever` |
| `BonjourServiceBrowser.backend` | `NsdManager` search for `_ssh._tcp`: done through the bridge's own browser instead (BRIDGE.md, "Local network") |
| `SystemVoiceRecorder.backend` | `AudioRecord`, 16 kHz PCM |
| `DeviceVoiceTranscriber.backend` | `SpeechRecognizer` |
| `SystemPushRegistrationClient.backend` | notification permission and push token |
| `AgentNotificationBannerStore.alertSound` | banner sound |

These already take an injected implementation: `LiveActivityControlling`
(an ongoing notification), `AgentUsageWidgetPublisher(reloadTimelines:)`
(Glance widgets) and `StepCAHTTPTransport` (certificate pinning).
Before Swift runs, the app sets `XDG_CACHE_HOME` to `Context.getCacheDir()`
and `TMPDIR` to a writable directory.

## Not available on Android yet

- Port Preview: the local relay's `listen` throws.
- `notices.lzma` (no LZMA off Apple). The Host Helper's `.zlib` archive packs
  and unpacks.
- step-ca's "pinned root only" mode fails closed, and bootstrap against a
  step-ca that serves its own root fails TLS.
- Push: Heeler's relay speaks APNs only, and registration is built around APNs
  tokens. Android (FCM) is not designed yet.
- SwiftUI- and CGImage-typed members: `ChatImagePreviewDecoder`, the styled
  Markdown copies, `AgentCloseConfirmation`. The Android UI styles the runs
  the bridge sends with their inline intents (`BRIDGE.md`, "Markdown").
- Signposts, the main-thread sampler and other performance hooks do nothing.

Output that differs: relative dates, spoken durations and lists are English
only, and a link to a non-ASCII host keeps a percent-encoded host (corelibs
`URL` has no IDNA).

On Android, Foundation's `Locale.current` is `en_001` regardless of the device
language; the app passes `locale`, `LANG`, and `TZ` on startup, and
`HeelerLocalization` maintains `currentLocale` (`zh_CN` / `en_US`) for both
`String(localized:)` lookups (`zh-Hans` / `en`) and `UsageDays.deviceLocale`
across live `app.locale` switches.

## Known issues

- SwiftPM's `--static-swift-stdlib` does not reach dynamic library products.
  `build-apk.sh` passes `-static-stdlib` and the static `-resource-dir` itself.
- On Android, libssh2 builds against the BoringSSL the Swift SDK ships
  (`fips-20220613`, checked against the SDK's SBOM), not the OpenSSL the iOS
  app uses. FoundationNetworking's curl links that BoringSSL, and one binary
  must not carry two libcryptos.
- FoundationNetworking's autolink omits `libssl`; anything that links it
  statically passes `-lssl`.
- HeelerKit's API is `package` scoped, and SwiftPM always gives a separate root
  package its own `-package-name`. `build-apk.sh` therefore adds the JNI
  targets to the copied HeelerKit package; a real app's bridge belongs there.
- The spike APK is 41 MB with the whole core, much of it Foundation's ICU data.
- macOS Local Network privacy blocks Homebrew's `adb` from LAN devices ("No route
  to host"). For wireless debugging, relay through Apple's Python:
  `/usr/bin/python3 scripts/tcp-relay.py 15555 PHONE_IP PORT`, then
  `adb pair`/`adb connect 127.0.0.1:15555`.
