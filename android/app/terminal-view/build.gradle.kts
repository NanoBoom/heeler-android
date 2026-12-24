// Termux's terminal-view v0.118.1 (GPLv3, see LICENSE.md), vendored from
// https://github.com/termux/termux-app. Heeler's changes:
// - Simplified Chinese text-selection strings (values-b+zh+Hans/strings.xml).
// - TerminalRenderer keeps glyphs narrower than their column span (e.g., CJK
//   fallback glyphs under JetBrains Mono) at 1:1 aspect ratio and horizontally
//   centered instead of stretching them, and draws full-cell underline and
//   strikethrough bands so decorations remain continuous across adjacent cells.
plugins { alias(libs.plugins.android.library) }

android {
    namespace = "com.termux.view"
    compileSdk = 36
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
    implementation(libs.androidx.annotation)
    api(project(":terminal-emulator"))
    testImplementation(libs.junit)
}
