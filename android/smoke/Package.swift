// swift-tools-version: 6.2
// Drives the ported HeelerSSH against a real sshd. scripts/smoke-linux.sh
// builds it for Linux musl, scripts/smoke-device.sh (via ../smoke-android) for Android.
import PackageDescription

let packages = Context.environment["HEELER_ANDROID_PKGS"] ?? "../.work/pkgs-musl"

let package = Package(
    name: "heeler-ssh-smoke",
    dependencies: [.package(path: "\(packages)/HeelerSSH")],
    targets: [
        .executableTarget(
            name: "heeler-ssh-smoke",
            dependencies: [.product(name: "HeelerSSH", package: "HeelerSSH")]),
    ]
)
