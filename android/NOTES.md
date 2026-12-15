# Heeler Android port: spike log

Written while porting, before the tooling moved here. Its `tools/` scripts are
now `scripts/`: `android-build.sh` is `build-core.sh`, `build-android-native.sh`
is `build-native.sh android` (now on the SDK's BoringSSL, see README),
`run-ssh-smoke.sh` / `run-ssh-smoke-android.sh` are `smoke-linux.sh` /
`smoke-device.sh`, `run-apk-smoke.sh` is `smoke-apk.sh`, and `tools/markdown-diff/`
is `markdown-diff/` (outputs in `.work/markdown-diff`).

Goal: decide whether Heeler's Swift core (HeelerSSH + HeelerKit) can be reused
on Android through the Swift SDK for Android, with a Kotlin/Compose UI on top,
instead of rewriting everything in Kotlin.

## Setup (all per-user, no sudo)

- Toolchain: swift.org 6.4.3 in `~/Library/Developer/Toolchains/swift-6.4.3-RELEASE.xctoolchain`
  (signed "Swift Open Source", notarized). Xcode's own Swift is untouched.
- Swift SDKs: `swift-6.4.3-RELEASE_android` (sha256 matched swift.org) and
  `swift-6.4.3-RELEASE_static-linux-0.1.0` (PGP signature verified).
- NDK r30 in `ndk/`, linked into the SDK by the bundle's `setup-android-sdk.sh`.
- libssh2 + OpenSSL for Android arm64 built from the pins in
  `src/Packages/HeelerSSH/Sources.lock` with the same flags (`tools/build-android-native.sh`).

## Code changes (branch `android-port`)

Every change keeps the Apple path identical; non-Apple code sits behind `#if`.

| Change | Why |
| --- | --- |
| `tools/guard-imports.py` codemod: Apple-only imports wrapped in `#if canImport` | 93 files; rerun is a no-op |
| swift-crypto on Android/Linux only | stands in for CryptoKit |
| `HeelerPlatformCompat` target, implicitly imported on Android/Linux | `Logger`, `OSAllocatedUnfairLock`, `OSSignposter`, `CACurrentMediaTime`, `String(localized:)` (~3,000 call sites, no edits) |
| `KeychainSecretStore` off Apple forwards to a host-installed backend; throws until installed | Android Keystore seam |
| `NetworkPathChanges.report(_:)` off Apple | ConnectivityManager seam |
| `SharedAppGroupContainer.sharedURL` settable off Apple | Android filesDir |
| HeelerSSH `LibcPortability.swift`, `suppressSIGPIPE`, `GetAddrInfoAddressResolver` | bionic/musl socket differences, no dnssd |

## Evidence

| Check | Result |
| --- | --- |
| macOS `swift build --target HeelerDomain`, before and after | pass, pass |
| macOS HeelerSSH full test suite after changes | 101 tests pass |
| Android arm64: HeelerSSH | compiles |
| Android arm64: HeelerExtensionCore | compiles |
| Android arm64: HeelerCore | 248 errors → 166 → compiles (`tools/android-build.sh HeelerCore` exit 0) |
| RSA via swift-crypto `_CryptoExtras` (BoringSSL, Linux aarch64 container) vs Security on macOS | same PKCS#1 DER both ways, byte-identical PKCS#1 v1.5 SHA-512 signatures |
| Linux musl aarch64 runtime, `tools/run-ssh-smoke.sh` | PASS: getaddrinfo DNS, ed25519 handshake, password auth, exec, direct-streamlocal JSON exchange against OpenSSH 9.7 |
| Real phone, `tools/run-ssh-smoke-android.sh` (OnePlus 8T KB2000, Android 14, arm64-v8a) | PASS: the same five steps, binary built with the Swift SDK for Android, run from `/data/local/tmp` over adb |

| APK on the phone, `tools/build-apk.sh` + `tools/run-apk-smoke.sh` | PASS: `libheelerjni.so` (HeelerSSH + a `@_cdecl` JNI entry, Swift runtime linked statically) loaded by a Java activity; handshake, auth, exec, streamlocal from inside the app process. Screenshot `logs/apk-smoke.png` |

The APK is built without Gradle (javac, d8, aapt2, zipalign, apksigner from
build-tools 35; platform android-35). SwiftPM's `--static-swift-stdlib` does not
apply to dynamic library products: pass `-Xswiftc -static-stdlib -Xswiftc
-resource-dir -Xswiftc <sdk>/swift_static-aarch64` or the link misses
`_FoundationCollections`. Stripped `libheelerjni.so` plus `libc++_shared.so`
make a 25 MB APK; much of it is Foundation's ICU data.

Still unverified: backgrounding and process death in a real app.

## Findings to carry forward

- The Android SDK ships its own `libcrypto.a` (for FoundationNetworking's curl).
  `-lcrypto` picks it and libssh2 fails to link (no `EVP_MAC_*`). The spike links
  OpenSSL by path. An app that also uses URLSession links two libcryptos into one
  binary; settle that (one OpenSSL for both, or no FoundationNetworking) before shipping.
- Homebrew's adb cannot reach LAN devices under macOS Local Network privacy
  ("No route to host"); Apple's own binaries can. `tools/tcp-relay.py` (run with
  `/usr/bin/python3`) relays a loopback port to the phone for `adb pair` / `adb connect`.

## HeelerCore on Android: seams and gaps

Host-installed seams (each throws `PlatformServiceUnavailable` until set):
`ImagePreparer.encoder` (decode, orient, bound, re-encode; Android `BitmapFactory`/`Bitmap.compress`),
`BonjourServiceBrowser.backend` (any `LocalServiceBrowsing`; Android `NsdManager`).
The host also sets `XDG_CACHE_HOME` (corelibs `.cachesDirectory`, compat `URL.cachesDirectory`) before Swift runs.

Unavailable off Apple: Port Preview relay (`listen` throws), `PackedResourceArchive` (no NSData
compression: Host Helper archive and `notices.lzma` fail; link NDK libz next), signposts, main-thread
sampler, run-loop and Keychain perf hooks (no-ops). Relative dates, durations and lists format in English.
RSA uses `_CryptoExtras`; the step-ca root check is a DER shape check plus the existing SHA-256 pin.

HeelerChatCore, HeelerTransport and HeelerDomain have not been compiled for Android yet;
HeelerDomain holds most of the remaining Apple-only code (UIKit, AVFoundation, Speech, WidgetKit, ActivityKit).

## Rerun

    tools/android-build.sh HeelerTransport --files   # builds ChatCore and Core too
    tools/markdown-diff/run.sh && tools/markdown-diff/blocks.sh   # Markdown vs Apple, needs colima
    tools/android-build.sh HeelerCore --files   # Android error inventory
    PKG=HeelerSSH tools/android-build.sh HeelerSSH
    tools/run-ssh-smoke.sh                       # runtime check, needs colima

## HeelerChatCore and HeelerTransport on Android

Both compile for aarch64-unknown-linux-android28 (`tools/android-build.sh HeelerTransport` exit 0).

Markdown. Corelibs Foundation has no `AttributedString(markdown:)` and none of the attributes Chat
reads (`presentationIntent`, `inlinePresentationIntent`, `markdownSourcePosition`).
`HeelerPlatformCompat/Markdown.swift` supplies them on Android/Linux over swift-cmark (cmark-gfm
0.9.x, the parser Apple's Foundation is built on) with Apple's extension set (table,
strikethrough, autolink; no tasklist, no footnotes), and builds runs the way Apple does.
`ChatMarkdown` and `AmpTranscriptReducer` then run unchanged. Only `.full` syntax exists;
`allowsExtendedAttributes: true` throws `PlatformServiceUnavailable`.

| Check | Result |
| --- | --- |
| `tools/markdown-diff/run.sh`: every run and attribute, Linux musl vs macOS Foundation, 118 edge cases | identical but for URL hosts (below) |
| same over the repo's 79 Markdown files under 48 KB (`docs-corpus.py` writes it, then `run.sh out/corpus-docs.md`) | identical |
| same over `out/corpus-deep.md` (40,000 nested quotes, 20,000-deep emphasis; the walk is iterative) | identical, no crash |
| `tools/markdown-diff/blocks.sh`: `ChatMarkdown.blocks` and `plainText`, all three corpora | identical but for URL hosts |
| Parse and dump the docs corpus x5 (4 MB), release builds: macOS Foundation vs compat in alpine | 8.6-8.8 s vs 8.6-9.4 s |
| macOS `swift test --filter 'HeelerChatCoreTests\|HeelerTransportTests'` | 2,168 tests; the 2 that fail (TmuxControlClientTests' 15 s bounds) fail the same way on upstream 3fbcdec with this filter |

Known difference, from corelibs `URL(string:)`, not the parser: Apple maps a non-ASCII host
through IDNA (`例子.测试` to `xn--fsqu00a.xn--0zwm56d`, `。` to `.`); corelibs percent-encodes it.
A link to such a host keeps a percent-encoded host on Android, and a bare `www.` link that ends in
a full-width `。` stops before the `。` on Android where Apple keeps it in the link.

Off SwiftUI, `ChatMarkdownBlock` has no `styledContent`/`styledContentWithFileLinks` and its
`Table` no `styledRows`/`styledRowsWithFileLinks` (they hold SwiftUI fonts and colors). The
Android UI styles `content` from its `inlinePresentationIntent` runs.

Unavailable off ImageIO: `ChatImagePreviewDecoder` (it returns a `CGImage`). The Android UI
decodes the bytes `ChatImagePreviewReader.read` returns (`BitmapFactory` with `inSampleSize`).
HeelerDomain's `ChatImageThumbnails` uses the decoder and needs a host decoder when it is ported.

HeelerTransport needed one change: `import Android` for `inet_pton`, which Foundation
re-exports on Apple platforms and Linux but not on Android. No new seams.

Still unverified: the ChatCore and Transport unit tests on Android. They do not build there
as is (the OpenCode harness imports Apple's SQLite3; HeelerCoreTests uses Network.framework).

Package graph: swift-cmark joins swift-crypto as an Android/Linux-only dependency. Apple builds
do not link it, but Xcode's `Package.resolved` gains its pin on the next resolve (as with
swift-crypto, `package-resolved.patch`).

## HeelerDomain on Android

HeelerDomain compiles for aarch64-unknown-linux-android28 (`tools/android-build.sh HeelerDomain` exit 0),
so all of HeelerKit does. Store and model logic (hosts, console, composer, chat, usage, accounts, the
voice input session and its speech services) compiles unchanged; only platform services moved behind seams.

Networking. The six URLSession files import FoundationNetworking off Apple. Checked in alpine against
corelibs 6.4.3: a delegate's redirect refusal holds for `data(for:)` and `upload(for:from:)` (the 302 comes
back, the delegate is asked), and JSON booleans come back as their own NSNumber subclass, which the OIDC
numeric-claim check now tells apart off Apple. Corelibs requires `URLSessionWebSocketDelegate`'s close
callback; the Voice Input handshake has an empty one off Apple. curl on Android trusts the system CA store
(`/apex/com.android.conscrypt/cacerts`), not user-added CAs.

Host-installed seams (Android implementation; what happens until it is installed):

| Seam | Android | Until installed |
| --- | --- | --- |
| `SystemVoiceRecorder.backend`, any `VoiceRecorder` | `AudioRecord`; `onAudio` takes 16 kHz mono 16-bit PCM as `Data` (`VoiceAudioBuffer`) | permission reads as refused, `start` throws |
| `DeviceVoiceTranscriber.backend`, `DeviceVoiceTranscriber.Backend` | on-device `SpeechRecognizer` | `.unavailable`, no languages, `.unsupported` |
| `SystemPushRegistrationClient.backend`, any `PushRegistrationClient` | POST_NOTIFICATIONS and a push token | `.notDetermined`; enabling throws `PlatformServiceUnavailable` |
| `AgentNotificationBannerStore.alertSound` | default notification tone | banners are silent |
| `HeelerPlatformImageFactory.decoder` | `BitmapFactory`; `HeelerPlatformImage` holds the host's image, pixel size and bytes | chat thumbnails fail ("Couldn't load this image"), composer pills have no thumbnail |
| `ComposerImageAttachment.videoReader` | `MediaMetadataRetriever` | video pills have no thumbnail, length or size |

`TerminalLastFrame.Picture` is `HeelerPlatformImage` off Apple: the host hands in its own snapshot.

Existing injection points, no new code: an ongoing-notification `LiveActivityControlling` passed to
`HostLiveActivityCoordinator` (the default controller reports Live Activities disabled and `request`
throws); `AgentUsageWidgetPublisher(store:reloadTimelines:installedKinds:)` for Glance (the convenience
init reports no widgets, and its async writer reloads only WidgetKit, so pass the closures with
`asyncIO: false`); a pinning `StepCAHTTPTransport` through the renewer's `httpFactory` and
`bootstrapTransportFactory`.

Unavailable or different off Apple:
- step-ca TLS. Corelibs gives no server-trust challenge. A pinned root that must be the only anchor throws
  `PlatformServiceUnavailable`; a pinned root that also allows system trust, and bootstrap, accept only a
  system-trusted server, so bootstrap against a step-ca serving its own root fails TLS. Fails closed.
- A refused redirect returns an empty body with the 3xx (Apple returns the server's body), so that error
  loses its detail text.
- `TerminalSizeNotice.edge(forViewport:)` and `AgentCloseConfirmation` exist only with SwiftUI (they
  return or hold SwiftUI types).
- `UTType(_:)` knows only the 15 types HeelerPlatformCompat names (Apple knows `public.3gpp` and more), so
  `ClipboardAttachment.preferredVideoType` matches fewer identifiers. Android's clipboard gives MIME types anyway.
- Push registration is APNs-shaped (`APNSDeviceToken`, environment). Android's token format is still open.

HeelerPlatformCompat adds SwiftUI's `move(fromOffsets:toOffset:)` and `remove(atOffsets:)` (same result as
SwiftUI's in all 2,048 cases up to 7 elements, checked on macOS) and UTType's image and video types with `init?(_:)`.

Still unverified: no seam has an Android implementation yet; corelibs WebSocket over the SDK's curl is not
exercised; HeelerDomain's tests do not run on Android.

## HeelerKit tests on Linux

`scripts/test-linux.sh` runs HeelerSSH's and HeelerKit's own suites on Linux glibc aarch64 (Debian 13,
swift.org 6.4.3, the corelibs Foundation family Android uses) in the `heeler-swift-linux:6.4.3` image.
libssh2 comes from the pin, built in that image against Debian's OpenSSL 3 (`build-native.sh linux`).
The copy in `.work/linux-repo` keeps the repository's layout, because tests find `plugin/`,
`integrations/` and the chat fixtures from `#filePath`. Build products stay in the `heeler-linux-tests`
volume. With `-j 2`, a full rebuild took 268 s and 298 s, a rerun after a test edit 11 s to 2 minutes, and
the parallel test phase about 15 s (124 s with `--no-parallel`).

    scripts/test-linux.sh                                   # both packages
    PACKAGES=HeelerKit scripts/test-linux.sh --filter HeelerCoreTests
    PACKAGES=HeelerKit scripts/test-linux.sh --no-parallel  # what the parallel flakes below are checked against

| Suite | macOS (upstream baseline) | Linux |
| --- | --- | --- |
| HeelerKit | 7,067 tests, 201 skipped, 12 fail | 7,055 run, 201 skipped, 6,843 pass, 11 fail |
| HeelerSSH | 101 tests, 56 skipped | 43 run, 43 pass |

The 11 HeelerKit failures are `RememberedHostFactsE2ETests`, which fail on macOS too without their SSH
environment. The macOS baseline's 12th, `formatsDurationsAndExpirySummaries`, depends on the Mac's locale
and passes on Linux, which formats in English. The 201 skipped are the same environment-gated E2E tests
on both. 17 HeelerKit tests are left out off Apple (below); 5 are new. In parallel runs on the 4-CPU VM one
more test fails now and then (below); `--no-parallel` runs show only the 11.

Real bugs found and fixed:

| Bug | Caught by | Fix |
| --- | --- | --- |
| HeelerSSH did not compile on glibc: `SOCK_STREAM`, `MSG_PEEK`, `MSG_DONTWAIT` are enums there (bionic and musl use `Int32`) | building the tests | `LibcPortability` shadows them on glibc |
| `components(separatedBy: "\n")` left `"\r\n"` text in one piece: Apple searches literally for exactly `"\n"`, swift-foundation compares characters and `"\r\n"` is one | `CodexDialogParserTests` crashed indexing a capture's rows | `HeelerPlatformCompat` overloads answer as Apple does; 10 source call sites (Droid and Devin edit diffs, Droid background events, Pi session reads, title rename rows). `LineFeedSplitTests` |
| No zlib: the Host Helper archive could not be packed or read, so installing the Helper failed | `HostHelperLaunchAgentTests` (48 issues, two tests hung awaiting a health check), `ClaudeCodeHooksFlowTests` | `NSData` `.zlib` in `HeelerPlatformCompat` over the system zlib (cherry-picked from `android-gaps`). `PackedResourceArchiveTests` reads an archive Apple packed |

Left out off Apple, each with its reason in the test: Network.framework discovery (`NWEndpoint`,
`resolveIPv4First`, 9), `UNNotificationContent` rewriting (3), `NSUserActivity` (1), SwiftUI-typed
`AgentCloseConfirmation` (2) and `TerminalSizeNotice.edge` (1), and the AVAudioEngine recorder's decibel
scale (1). In HeelerSSH, the dnssd resolver fixture (2) and the sshd E2E suite (skipped on macOS without
its fixture too). Ported rather than left out: the RSA checks verify with `_CryptoExtras`, the OpenCode
harness reads the system SQLite (`Tests/CSQLite`), and the PCM, frame and socket helpers have off-Apple
branches.

Corelibs differences left as they are:
- `contains("\n")` and `range(of: "\n")` find the `"\n"` inside `"\r\n"` off Apple; Apple compares
  characters and does not. The checks that refuse multi-line input (pairing line, certificate line, shell
  command) also refuse CRLF input on Android, where Apple lets it through.
- `JSONSerialization` drops a raw U+FEFF that follows an escape (`"a\n<U+FEFF>b"`), and keeps an escaped
  U+FEFF at a string's start, which Apple drops. `JSONDecoder` keeps both on both. Agent transcripts parsed
  with `JSONSerialization` lose such a zero-width no-break space on Android. One sidebar vector skips its
  `JSONSerialization` oracle off Apple for this.
- A `URLProtocol` cannot redirect (`wasRedirectedTo` traps). The Voice Input redirect test's stub returns
  the 3xx, which is what corelibs hands back once the delegate refuses a redirect.
- Not a port difference: HeelerDomainTests' parallel run stalls now and then with the same dozen or so
  `@MainActor` store tests pending (`aBlockedAgentAsksNothingOfTheCore`, `aSendOpensAnAttachThatEnded`,
  `timedOutAndSessionlessPrefetchesStop...`), every thread idle. It stalled in the first Linux run and in
  two macOS runs at this head; upstream's own build (3fbcdec) stalls the same way on this Mac now, though
  it passed at 16:07. `--no-parallel` passes on both (macOS: 3,565 tests). Cause not found.
- Under the parallel run, `TmuxPaneAttachTests.resizesRideTheInputQueue...` sometimes times out waiting
  for a resize read (passes alone and serially), and a `TmuxLaunchTests` round trip sometimes exits 126,
  "Text file busy" (ETXTBSY): a test writes a script and execs it while a child another test just forked
  still holds the script open for writing.

Not covered: bionic and the SDK's BoringSSL (this is glibc with OpenSSL 3), the node differential in
`WireDifferentialTests` (the image has no node, so it returns early), and the environment-gated E2E suites.
