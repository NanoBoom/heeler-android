// Termux's terminal-view v0.118.1 (GPLv3, see LICENSE.md), vendored from
// https://github.com/termux/termux-app. Heeler's changes:
// - Simplified Chinese text-selection strings (values-b+zh+Hans/strings.xml).
// - TerminalRenderer keeps glyphs narrower than their column span (e.g., CJK
//   fallback glyphs under JetBrains Mono) at 1:1 aspect ratio and horizontally
//   centered instead of stretching them, and draws full-cell underline and
//   strikethrough bands so decorations remain continuous across adjacent cells.
plugins { id("com.android.library") }

android {
    namespace = "com.termux.view"
    compileSdk = 35
    buildToolsVersion = "35.0.0"
    defaultConfig { minSdk = 28 }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

dependencies {
    implementation("androidx.annotation:annotation:1.9.1")
    api(project(":terminal-emulator"))
    testImplementation("junit:junit:4.13.2")
}
