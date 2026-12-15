// Heeler for Android: the Compose app. The Swift core is built into
// libheelerandroid.so by ../scripts/build-jni.sh and picked up from
// ../.work/jniLibs. See ../README.md and ../BRIDGE.md.
pluginManagement {
    repositories {
        // Mirrors first: Google's and Maven Central's hosts are slow or
        // unreachable from some networks. The originals stay as fallbacks.
        maven("https://maven.aliyun.com/repository/google")
        maven("https://maven.aliyun.com/repository/gradle-plugin")
        maven("https://maven.aliyun.com/repository/public")
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        maven("https://maven.aliyun.com/repository/google")
        maven("https://maven.aliyun.com/repository/public")
        google()
        mavenCentral()
        maven("https://jitpack.io")
    }
}
rootProject.name = "HeelerAndroid"
include(":app", ":terminal-emulator", ":terminal-view")
