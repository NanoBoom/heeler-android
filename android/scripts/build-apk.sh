#!/usr/bin/env bash
# Builds the JNI spike APK without Gradle: Heeler's whole Swift core plus a JNI entry to
# libheelerjni.so, the Java activity to classes.dex, aapt2 for the manifest,
# apksigner with a local debug key. Output: $WORK/build-apk/heeler-spike.apk
set -euo pipefail
source "$(dirname "$0")/common.sh"
APP="$ANDROID_DIR/spike-app"
OUT="$WORK/build-apk"
export JAVA_HOME="$JDK" PATH="$JDK/bin:$PATH"
rm -rf "$OUT" && mkdir -p "$OUT/classes" "$OUT/stage/lib/arm64-v8a"

# The JNI targets join the copied HeelerKit package, so they reach its
# `package`-scoped API the way the iOS app does (SWIFT_PACKAGE_NAME heelerkit).
# SwiftPM's --static-swift-stdlib does not reach dynamic library products, and
# it points -resource-dir at the shared runtime; point it at swift_static.
# FoundationNetworking's curl needs -lssl, which its autolink omits; -z defs
# makes any symbol still missing a link error instead of a load-time crash.
"$ANDROID_DIR/scripts/prepare-packages.sh" android "$WORK/pkgs-android"
KIT="$WORK/pkgs-android/HeelerKit"
cp -R "$APP/swift/Sources/CJNI" "$APP/swift/Sources/HeelerJNI" "$KIT/Sources/"
python3 -I - "$KIT/Package.swift" <<'PY2'
import sys
path = sys.argv[1]
src = open(path).read()
src = src.replace("    products: [\n", """    products: [
        .library(name: "heelerjni", type: .dynamic, targets: ["HeelerJNI"]),
""", 1)
src = src.replace("    targets: [\n", """    targets: [
        .target(name: "CJNI", linkerSettings: [.linkedLibrary("android")]),
        .target(
            name: "HeelerJNI",
            dependencies: ["CJNI", "HeelerChatCore", "HeelerDomain", .product(name: "HeelerSSH", package: "HeelerSSH")],
            swiftSettings: [.swiftLanguageMode(.v5)]),
""", 1)
open(path, "w").write(src)
PY2
reset_stale_module_cache "$WORK/build-apk-swift"
"$TC/swift" build --build-system native --package-path "$KIT" --scratch-path "$WORK/build-apk-swift" \
  --swift-sdk "$ANDROID_SDK_NAME" --triple "$ANDROID_TRIPLE" --static-swift-stdlib \
  -Xswiftc -static-stdlib -Xswiftc -resource-dir -Xswiftc "$ANDROID_RESOURCES/swift_static-aarch64" \
  -Xlinker -lssl -Xlinker -z -Xlinker defs \
  --product heelerjni -c release >"$WORK/logs/apk-swift.log" 2>&1
"$NDK_BIN/bin/llvm-strip" -o "$OUT/stage/lib/arm64-v8a/libheelerjni.so" \
  "$WORK/build-apk-swift/$ANDROID_TRIPLE/release/libheelerjni.so"
cp "$NDK_BIN/sysroot/usr/lib/aarch64-linux-android/libc++_shared.so" "$OUT/stage/lib/arm64-v8a/"

javac -source 11 -target 11 -Xlint:-options -cp "$ANDROID_JAR" -d "$OUT/classes" \
  "$APP/java/dev/heeler/spike/MainActivity.java"
"$BUILD_TOOLS/d8" --min-api 28 --lib "$ANDROID_JAR" --output "$OUT/stage" $(find "$OUT/classes" -name '*.class')
"$BUILD_TOOLS/aapt2" link -o "$OUT/base.apk" -I "$ANDROID_JAR" --manifest "$APP/AndroidManifest.xml" \
  --min-sdk-version 28 --target-sdk-version 35 --version-code 1 --version-name 0.1
(cd "$OUT/stage" && zip -qr "$OUT/base.apk" classes.dex lib)

KEY="$WORK/debug.keystore"
[ -f "$KEY" ] || keytool -genkeypair -keystore "$KEY" -storepass android -keypass android \
  -alias debug -keyalg RSA -keysize 2048 -validity 3650 -dname "CN=Heeler Spike Debug" >/dev/null 2>&1
"$BUILD_TOOLS/zipalign" -P 16 -f 4 "$OUT/base.apk" "$OUT/aligned.apk"
"$BUILD_TOOLS/apksigner" sign --ks "$KEY" --ks-pass pass:android --out "$OUT/heeler-spike.apk" "$OUT/aligned.apk"
"$BUILD_TOOLS/apksigner" verify "$OUT/heeler-spike.apk"
ls -l "$OUT/heeler-spike.apk"
