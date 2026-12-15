// swift-tools-version: 6.2
// The smoke program of ../smoke, built against the Android packages.
import PackageDescription

let packages = Context.environment["HEELER_ANDROID_PKGS"] ?? "../.work/pkgs-android"

let package = Package(
    name: "heeler-ssh-smoke",
    dependencies: [.package(path: "\(packages)/HeelerSSH")],
    targets: [
        .executableTarget(
            name: "heeler-ssh-smoke",
            dependencies: [.product(name: "HeelerSSH", package: "HeelerSSH")]),
    ]
)
