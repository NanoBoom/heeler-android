// Termux's terminal-view v0.118.1 (GPLv3, see LICENSE.md), vendored unchanged
// from https://github.com/termux/termux-app.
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
}

dependencies {
    implementation("androidx.annotation:annotation:1.9.1")
    api(project(":terminal-emulator"))
}
