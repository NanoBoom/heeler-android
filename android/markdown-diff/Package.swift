// swift-tools-version: 6.2
// Dumps `AttributedString(markdown:)` runs: Apple's Foundation on macOS,
// HeelerPlatformCompat's Markdown.swift (symlinked) on Linux. See run.sh.
import PackageDescription

let linux: TargetDependencyCondition? = .when(platforms: [.linux])

let package = Package(
    name: "markdown-diff",
    platforms: [.macOS(.v15)],
    dependencies: [
        .package(url: "https://github.com/swiftlang/swift-cmark.git", .upToNextMinor(from: "0.9.0")),
    ],
    targets: [
        .target(
            name: "MarkdownCompat",
            dependencies: [
                .product(name: "cmark-gfm", package: "swift-cmark", condition: linux),
                .product(name: "cmark-gfm-extensions", package: "swift-cmark", condition: linux),
            ]),
        .executableTarget(
            name: "Dump",
            dependencies: [.target(name: "MarkdownCompat", condition: linux)],
            swiftSettings: [
                .unsafeFlags(["-Xfrontend", "-import-module", "-Xfrontend", "MarkdownCompat"], .when(platforms: [.linux])),
            ]),
    ]
)
