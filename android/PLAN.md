# Android app: proposal

A proposal for the app on top of the ported core, with the decisions it needs.
Nothing here is built yet beyond the spike in `spike-app/`.

## Decided (2026-12-15)

The app is for the owner's personal use and is not distributed. Where the
sections below list options, these choices replace them.

- **Bridge:** option (a), a hand-written JNI surface. Kotlin sends commands;
  Swift pushes JSON snapshots and events.
- **Terminal:** Termux's `terminal-view` and `terminal-emulator`. GPLv3 binds
  only distribution; revisit this if the app is ever distributed.
- **Notifications:** none. No push transport and no relay change; agent
  status shows while the app is open.
- **Commits:** no AI attribution trailers (upstream CI rejects them), authored
  by the owner.

## Shape

- Kotlin and Jetpack Compose for the UI; Heeler's Swift core in the same
  process as `libheelerjni.so`, called through JNI.
- A Swift target inside HeelerKit (call it `HeelerAndroid`) is the Android
  composition root. It plays the part `Sources/Heeler/HeelerAppModel.swift`
  plays on iOS: it owns `HostStore`, `ConsoleStore`, `VoiceInputSession`,
  `NotificationPreferencesStore`, `SnippetStore` and `AppActivityCoordinator`
  (all already in HeelerDomain/HeelerCore), and installs the host seams listed
  in README.md with Kotlin-backed implementations. It lives in HeelerKit
  because the core's API is `package` scoped (see README, Known issues).
- At start the app calls the spike's `attachMainQueue()` on the main thread so
  `@MainActor` work runs on the UI thread (`spike-app/swift/Sources/CJNI/MainLooper.c`).

## Decisions

**1. Bridge style.** (a) A narrow hand-written JNI surface: Kotlin sends
commands, Swift pushes JSON snapshots and events. (b) swift-java's generated
bindings for Swift types. (c) Skip, which turns SwiftUI into Compose.
Recommendation: (a). The stores are `@MainActor` and `@Observable`, which map
poorly onto generated bindings, and a snapshot protocol is small, testable on
Linux, and versionable. Revisit (b) when it handles actors and Observation.

**2. State to Kotlin.** `withObservationTracking` around what each screen
reads, re-armed after each change, pushes one snapshot per change to a Kotlin
`StateFlow`. Long lists (chat transcripts) go as windows, not whole.

**3. Terminal.** iOS renders with libghostty. Options: (a) libghostty-vt
(MIT) built for Android, with a Compose `Canvas` renderer, which keeps parsing
identical to iOS; (b) xterm.js (MIT) in a `WebView`, fastest to ship;
(c) Termux's `terminal-view`/`terminal-emulator`. Their repository is GPLv3 with
Apache-2.0 code from jackpal's emulator inside; treat them as GPLv3, which does
not fit Heeler's Apache-2.0 distribution. Recommendation: (b) for the first
release if speed matters, (a) as the lasting answer.

**4. Notifications.** Heeler's relay (`relay/src/worker.js`) speaks APNs only.
The end-to-end encryption and the wording stay as they are:
`AgentNotificationRenderer.alert(userInfo:keys:detailed:)` in
HeelerExtensionCore already compiles for Android and takes the decrypted
fields from any data message.
The transport is the open question:
- FCM needs Google Play services. Phones sold in mainland China usually lack
  them (check with `adb shell pm list packages com.google.android.gms`), so
  FCM alone does not reach them.
- UnifiedPush (for example an ntfy server) works without Google and can be
  self-hosted, but the user installs a distributor app.
- Vendor push (Xiaomi, OPPO, vivo, HONOR) reaches Chinese phones best, at the
  cost of one SDK and account per vendor.
- A foreground service that keeps the SSH links open while agents are watched
  needs no push at all, at the cost of battery and a permanent notification.
Recommendation: a foreground service first (it also replaces Live Activities,
below), then FCM plus UnifiedPush in the relay. The relay change is one more
`kind` beside `liveactivity`; the plugin's registration file gains a platform
field next to each token.

**5. Background work.** Android stops background sockets and Doze delays
timers; Chinese ROMs kill more aggressively. Watching agents runs in a
foreground service whose ongoing notification shows the counts a Live
Activity shows on iOS (inject a `LiveActivityControlling` that updates it).
Home Screen widgets map to Glance through
`AgentUsageWidgetPublisher(reloadTimelines:)`.

**6. Overlay networks.** iOS embeds Tailscale, ZeroTier, EasyTier and tailcat.
On Android the system VPN apps of all four work today, so the first release
needs none embedded. Embedding later means building heeler-overlay-natives for
android-arm64 (Go, C++ and Rust all target it) and feeding `SSHExternalStream`
as on iOS.
Done for Tailscale (2026-12-16): libtailscale is built for android-arm64 and
the app embeds it (BRIDGE.md, "Overlay networks"); ZeroTier, EasyTier and
tailcat are not.

**7. Build.** Gradle and the Android Gradle Plugin for the app. A Gradle task
runs what `scripts/build-apk.sh` does for the Swift half and puts
`libheelerjni.so` and `libc++_shared.so` in `jniLibs/arm64-v8a`.

**8. Size.** The spike APK is 41 MB, much of it Foundation's ICU data.
Per-ABI splits and stripping help; dropping ICU means dropping
FoundationInternationalization, which the core's formatting uses.

**9. Minimum Android version.** The core builds for API 28 (Android 9).

## Open risks

| Risk | State |
| --- | --- |
| `@MainActor` work on the UI thread | hook built (`MainLooper.c`); not yet run on a phone |
| Long-lived SSH in the background | not tried; foreground service planned |
| WebSocket over the SDK's curl (voice input) | compiles; never run |
| Seams | none has an Android implementation yet |

## Milestones

1. Gradle app, `HeelerAndroid` target, Keystore/ConnectivityManager/filesDir
   seams. Add a Host (address, user, key or password) and list its agents
   read-only.
2. Chat, read and send.
3. Terminal and direct input.
4. Background: with no push, decide whether a foreground service keeps
   watching agents while the app is off screen.
5. Usage, Changes, Files, GitHub, voice input.
6. Port Preview. Its relay listens with `NWListener`, which Android lacks, and
   no test covers the relay. Add relay tests first, then make its carrier
   generic over the connection so a POSIX-socket listener can share it.
