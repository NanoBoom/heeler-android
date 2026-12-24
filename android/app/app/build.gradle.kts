import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "dev.heeler.android"
    compileSdk = 36

    defaultConfig {
        applicationId = "dev.heeler.android"
        minSdk = 28
        targetSdk = 35
        versionCode = 5
        versionName = "0.5"
        ndk { abiFilters += "arm64-v8a" }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Personal builds: sign release with the debug key.
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    // libheelerandroid.so and libc++_shared.so, from ../scripts/build-jni.sh.
    // build-app.sh passes -PheelerJniLibs=$WORK/jniLibs, so a custom
    // HEELER_ANDROID_WORK is followed; the default is the usual work dir.
    sourceSets["main"].jniLibs.srcDir(
        (project.findProperty("heelerJniLibs") as String?) ?: "../../.work/jniLibs")
    // helper.zlib, the Host Helper's files (../scripts/pack-helper.py), which
    // the app copies out for the core at start; build-app.sh passes -PheelerAssets.
    sourceSets["main"].assets.srcDir(
        (project.findProperty("heelerAssets") as String?) ?: "../../.work/assets")

    packaging {
        // The Swift runtime is linked statically into libheelerandroid.so;
        // keep native libraries uncompressed and page-aligned.
        jniLibs.useLegacyPackaging = false
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    val composeBom = platform(libs.compose.bom)
    implementation(composeBom)
    implementation(libs.compose.material3)
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.collections.immutable)
    implementation(libs.jetbrains.markdown)
    implementation(libs.snipme.highlights)
    implementation(libs.haze)
    implementation(project(":terminal-view"))
    debugImplementation(libs.compose.ui.tooling)
    testImplementation(libs.junit)
    testImplementation(libs.org.json)
}
