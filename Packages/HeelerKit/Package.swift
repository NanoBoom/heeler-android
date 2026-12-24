// swift-tools-version: 6.2

import PackageDescription

// Stand-ins for Apple-only APIs on Android and Linux: swift-crypto for
// CryptoKit, HeelerPlatformCompat for `os`, QuartzCore's clock and
// `String(localized:)`. Every file there sees HeelerPlatformCompat without
// importing it, so no Apple-path source changes to use it.
let nonApple: TargetDependencyCondition? = .when(platforms: [.android, .linux])
let nonAppleShims: [Target.Dependency] = [
    .product(name: "Crypto", package: "swift-crypto", condition: nonApple),
    .target(name: "HeelerPlatformCompat", condition: nonApple),
]
let heelerSwiftSettings: [SwiftSetting] = [
    .swiftLanguageMode(.v6),
    .unsafeFlags(
        ["-Xfrontend", "-import-module", "-Xfrontend", "HeelerPlatformCompat"],
        .when(platforms: [.android, .linux])),
]

let package = Package(
    name: "HeelerKit",
    platforms: [
        .iOS(.v18),
        .macOS(.v15),
    ],
    products: [
        .library(name: "HeelerExtensionCore", targets: ["HeelerExtensionCore"]),
        .library(name: "HeelerCore", targets: ["HeelerCore"]),
        .library(name: "HeelerChatCore", targets: ["HeelerChatCore"]),
        .library(name: "HeelerTransport", targets: ["HeelerTransport"]),
        .library(name: "HeelerDomain", targets: ["HeelerDomain"]),
        // The Android app's composition root and JNI bridge (android/BRIDGE.md).
        .library(name: "heelerandroid", type: .dynamic, targets: ["HeelerAndroid"]),
    ],
    dependencies: [
        .package(path: "../HeelerSSH"),
        .package(url: "https://github.com/apple/swift-crypto.git", exact: "4.5.2"),
        // cmark-gfm, the parser under Apple's AttributedString(markdown:).
        .package(url: "https://github.com/swiftlang/swift-cmark.git", exact: "0.9.0"),
    ],
    targets: [
        .target(
            name: "HeelerPlatformCompat",
            dependencies: [
                .product(name: "cmark-gfm", package: "swift-cmark", condition: nonApple),
                .product(name: "cmark-gfm-extensions", package: "swift-cmark", condition: nonApple),
                .target(name: "CZlib", condition: nonApple),
            ],
            swiftSettings: [
                .swiftLanguageMode(.v6),
            ]
        ),
        // The system zlib, for NSData compression off Apple (HeelerPlatformCompat).
        .systemLibrary(name: "CZlib"),
        .target(
            name: "HeelerExtensionCore",
            dependencies: nonAppleShims,
            swiftSettings: heelerSwiftSettings
        ),
        .target(
            name: "HeelerCore",
            dependencies: nonAppleShims + [
                "HeelerExtensionCore",
                // RSA keys without Security.framework.
                .product(name: "_CryptoExtras", package: "swift-crypto", condition: nonApple),
            ],
            swiftSettings: heelerSwiftSettings
        ),
        .target(
            name: "HeelerChatCore",
            dependencies: nonAppleShims + ["HeelerExtensionCore", "HeelerCore"],
            swiftSettings: heelerSwiftSettings
        ),
        .target(
            name: "HeelerTransport",
            dependencies: nonAppleShims + [
                "HeelerExtensionCore",
                "HeelerCore",
                "HeelerChatCore",
                .product(name: "HeelerSSH", package: "HeelerSSH"),
            ],
            swiftSettings: heelerSwiftSettings
        ),
        .target(
            name: "HeelerDomain",
            dependencies: nonAppleShims + [
                "HeelerExtensionCore",
                "HeelerCore",
                "HeelerChatCore",
                "HeelerTransport",
            ],
            swiftSettings: heelerSwiftSettings
        ),
        // jni.h and the Android main-thread hooks; compiles to nothing off Android.
        .target(
            name: "CHeelerAndroid",
            linkerSettings: [
                .linkedLibrary("android", .when(platforms: [.android])),
                .linkedLibrary("log", .when(platforms: [.android])),
            ]
        ),
        // libtailscale.so (android/scripts/build-overlay-native.sh), the
        // Android app's built-in Tailscale; HeelerAndroid imports it on Android only.
        .systemLibrary(name: "CHeelerTailscale"),
        // The Android app's composition root: a JSON command and snapshot
        // protocol over the stores (platform-neutral, tested on Linux) and a
        // thin JNI layer (Android only).
        .target(
            name: "HeelerAndroid",
            dependencies: [
                .product(name: "Crypto", package: "swift-crypto", condition: nonApple),
                "HeelerPlatformCompat",
                "HeelerExtensionCore",
                "HeelerCore",
                "HeelerChatCore",
                "HeelerTransport",
                "HeelerDomain",
                .target(name: "CHeelerAndroid", condition: .when(platforms: [.android])),
                .target(name: "CHeelerTailscale", condition: .when(platforms: [.android])),
            ],
            swiftSettings: heelerSwiftSettings
        ),
        .target(
            name: "HeelerCoreTestSupport",
            dependencies: nonAppleShims + ["HeelerExtensionCore", "HeelerCore"],
            path: "Tests/HeelerCoreTestSupport",
            swiftSettings: heelerSwiftSettings
        ),
        // The system SQLite for the OpenCode store harness; Apple SDKs ship it as `SQLite3`.
        .systemLibrary(name: "CSQLite", path: "Tests/CSQLite"),
        .target(
            name: "HeelerChatCoreTestSupport",
            dependencies: nonAppleShims + [
                "HeelerExtensionCore", "HeelerCore", "HeelerChatCore", "HeelerCoreTestSupport",
                .target(name: "CSQLite", condition: nonApple),
            ],
            path: "Tests/HeelerChatCoreTestSupport",
            swiftSettings: heelerSwiftSettings
        ),
        .target(
            name: "HeelerTransportTestSupport",
            dependencies: nonAppleShims + [
                "HeelerExtensionCore",
                "HeelerCore",
                "HeelerChatCore",
                "HeelerTransport",
                "HeelerCoreTestSupport",
                "HeelerChatCoreTestSupport",
                .product(name: "HeelerSSH", package: "HeelerSSH"),
            ],
            path: "Tests/HeelerTransportTestSupport",
            swiftSettings: heelerSwiftSettings
        ),
        .target(
            name: "HeelerDomainTestSupport",
            dependencies: nonAppleShims + [
                "HeelerExtensionCore",
                "HeelerCore",
                "HeelerChatCore",
                "HeelerTransport",
                "HeelerDomain",
                "HeelerCoreTestSupport",
                "HeelerChatCoreTestSupport",
                "HeelerTransportTestSupport",
            ],
            path: "Tests/HeelerDomainTestSupport",
            swiftSettings: heelerSwiftSettings
        ),
        .testTarget(
            name: "HeelerPlatformCompatTests",
            dependencies: ["HeelerPlatformCompat"],
            swiftSettings: [
                .swiftLanguageMode(.v6),
            ]
        ),
        .testTarget(
            name: "HeelerCoreTests",
            dependencies: nonAppleShims + [
                "HeelerExtensionCore", "HeelerCore", "HeelerCoreTestSupport",
                .product(name: "_CryptoExtras", package: "swift-crypto", condition: nonApple),
            ],
            swiftSettings: heelerSwiftSettings
        ),
        .testTarget(
            name: "HeelerChatCoreTests",
            dependencies: nonAppleShims + ["HeelerExtensionCore", "HeelerCore", "HeelerChatCore", "HeelerCoreTestSupport", "HeelerChatCoreTestSupport"],
            swiftSettings: heelerSwiftSettings
        ),
        .testTarget(
            name: "HeelerTransportTests",
            dependencies: nonAppleShims + [
                "HeelerExtensionCore",
                "HeelerCore",
                "HeelerChatCore",
                "HeelerTransport",
                "HeelerCoreTestSupport",
                "HeelerChatCoreTestSupport",
                "HeelerTransportTestSupport",
                .product(name: "HeelerSSH", package: "HeelerSSH"),
            ],
            swiftSettings: heelerSwiftSettings
        ),
        .testTarget(
            name: "HeelerTransportE2ETests",
            dependencies: nonAppleShims + [
                "HeelerExtensionCore",
                "HeelerCore",
                "HeelerChatCore",
                "HeelerTransport",
                "HeelerCoreTestSupport",
                "HeelerChatCoreTestSupport",
                "HeelerTransportTestSupport",
                .product(name: "HeelerSSH", package: "HeelerSSH"),
            ],
            swiftSettings: heelerSwiftSettings
        ),
        .testTarget(
            name: "HeelerDomainTests",
            dependencies: nonAppleShims + [
                "HeelerExtensionCore",
                "HeelerCore",
                "HeelerChatCore",
                "HeelerTransport",
                "HeelerDomain",
                "HeelerCoreTestSupport",
                "HeelerChatCoreTestSupport",
                "HeelerTransportTestSupport",
                "HeelerDomainTestSupport",
            ],
            swiftSettings: heelerSwiftSettings
        ),
        .testTarget(
            name: "HeelerAndroidTests",
            dependencies: [
                .product(name: "Crypto", package: "swift-crypto", condition: nonApple),
                "HeelerPlatformCompat",
                "HeelerExtensionCore",
                "HeelerCore",
                "HeelerChatCore",
                "HeelerTransport",
                "HeelerDomain",
                "HeelerAndroid",
                "HeelerCoreTestSupport",
            ],
            swiftSettings: heelerSwiftSettings
        ),
        .testTarget(
            name: "HeelerDomainE2ETests",
            dependencies: nonAppleShims + [
                "HeelerExtensionCore",
                "HeelerCore",
                "HeelerChatCore",
                "HeelerTransport",
                "HeelerDomain",
                "HeelerCoreTestSupport",
                "HeelerChatCoreTestSupport",
                "HeelerTransportTestSupport",
                "HeelerDomainTestSupport",
                .product(name: "HeelerSSH", package: "HeelerSSH"),
            ],
            swiftSettings: heelerSwiftSettings
        ),
    ]
)
