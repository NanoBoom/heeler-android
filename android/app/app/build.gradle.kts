plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "dev.heeler.android"
    compileSdk = 35
    buildToolsVersion = "35.0.0"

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
    kotlinOptions { jvmTarget = "17" }
    buildFeatures {
        compose = true
        buildConfig = true
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.navigation:navigation-compose:2.8.5")
    implementation(project(":terminal-view"))
    debugImplementation("androidx.compose.ui:ui-tooling")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
