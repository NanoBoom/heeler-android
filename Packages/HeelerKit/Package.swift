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
    ],
    dependencies: [
        .package(path: "../HeelerSSH"),
        .package(url: "https://github.com/apple/swift-crypto.git", "3.0.0"..<"5.0.0"),
        // cmark-gfm, the parser under Apple's AttributedString(markdown:).
        .package(url: "https://github.com/swiftlang/swift-cmark.git", .upToNextMinor(from: "0.9.0")),
    ],
    targets: [
        .target(
            name: "HeelerPlatformCompat",
            dependencies: [
                .product(name: "cmark-gfm", package: "swift-cmark", condition: nonApple),
                .product(name: "cmark-gfm-extensions", package: "swift-cmark", condition: nonApple),
            ],
            swiftSettings: [
                .swiftLanguageMode(.v6),
            ]
        ),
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
        .target(
            name: "HeelerCoreTestSupport",
            dependencies: ["HeelerExtensionCore", "HeelerCore"],
            path: "Tests/HeelerCoreTestSupport",
            swiftSettings: [
                .swiftLanguageMode(.v6),
            ]
        ),
        .target(
            name: "HeelerChatCoreTestSupport",
            dependencies: ["HeelerExtensionCore", "HeelerCore", "HeelerChatCore", "HeelerCoreTestSupport"],
            path: "Tests/HeelerChatCoreTestSupport",
            swiftSettings: [
                .swiftLanguageMode(.v6),
            ]
        ),
        .target(
            name: "HeelerTransportTestSupport",
            dependencies: [
                "HeelerExtensionCore",
                "HeelerCore",
                "HeelerChatCore",
                "HeelerTransport",
                "HeelerCoreTestSupport",
                "HeelerChatCoreTestSupport",
                .product(name: "HeelerSSH", package: "HeelerSSH"),
            ],
            path: "Tests/HeelerTransportTestSupport",
            swiftSettings: [
                .swiftLanguageMode(.v6),
            ]
        ),
        .target(
            name: "HeelerDomainTestSupport",
            dependencies: [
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
            swiftSettings: [
                .swiftLanguageMode(.v6),
            ]
        ),
        .testTarget(
            name: "HeelerCoreTests",
            dependencies: ["HeelerExtensionCore", "HeelerCore", "HeelerCoreTestSupport"],
            swiftSettings: [
                .swiftLanguageMode(.v6),
            ]
        ),
        .testTarget(
            name: "HeelerChatCoreTests",
            dependencies: ["HeelerExtensionCore", "HeelerCore", "HeelerChatCore", "HeelerCoreTestSupport", "HeelerChatCoreTestSupport"],
            swiftSettings: [
                .swiftLanguageMode(.v6),
            ]
        ),
        .testTarget(
            name: "HeelerTransportTests",
            dependencies: [
                "HeelerExtensionCore",
                "HeelerCore",
                "HeelerChatCore",
                "HeelerTransport",
                "HeelerCoreTestSupport",
                "HeelerChatCoreTestSupport",
                "HeelerTransportTestSupport",
                .product(name: "HeelerSSH", package: "HeelerSSH"),
            ],
            swiftSettings: [
                .swiftLanguageMode(.v6),
            ]
        ),
        .testTarget(
            name: "HeelerTransportE2ETests",
            dependencies: [
                "HeelerExtensionCore",
                "HeelerCore",
                "HeelerChatCore",
                "HeelerTransport",
                "HeelerCoreTestSupport",
                "HeelerChatCoreTestSupport",
                "HeelerTransportTestSupport",
                .product(name: "HeelerSSH", package: "HeelerSSH"),
            ],
            swiftSettings: [
                .swiftLanguageMode(.v6),
            ]
        ),
        .testTarget(
            name: "HeelerDomainTests",
            dependencies: [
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
            swiftSettings: [
                .swiftLanguageMode(.v6),
            ]
        ),
        .testTarget(
            name: "HeelerDomainE2ETests",
            dependencies: [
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
            swiftSettings: [
                .swiftLanguageMode(.v6),
            ]
        ),
    ]
)
