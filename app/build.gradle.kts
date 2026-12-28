import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "dev.flatworm.app"
    compileSdk = 36

    defaultConfig {
        applicationId = "dev.flatworm.app"
        minSdk = 26
        targetSdk = 36
        versionCode = 7
        versionName = "0.1.6"
    }

    // The stable channel keeps the historical applicationId and behaviour.
    // Nightly installs side by side with its own data/rootfs/prefs/projects and
    // is the only channel that enables OpenCode V2 + the LAN server.
    flavorDimensions += "channel"
    productFlavors {
        create("stable") {
            dimension = "channel"
            buildConfigField("boolean", "NIGHTLY", "false")
        }
        create("nightly") {
            dimension = "channel"
            applicationIdSuffix = ".nightly"
            versionNameSuffix = "-nightly"
            buildConfigField("boolean", "NIGHTLY", "true")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        resources {
            excludes += setOf(
                "META-INF/AL2.0",
                "META-INF/LGPL2.1",
                "META-INF/DEPENDENCIES",
                "META-INF/LICENSE*",
                "META-INF/NOTICE*",
            )
        }
        jniLibs {
            // proot + its ELF loader are shipped as lib*.so so PackageManager
            // extracts them into nativeLibraryDir, the one place Android lets
            // an app exec a binary. They must be real files, not APK-mapped.
            useLegacyPackaging = true
        }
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

// Compatibility aliases so the historical verification command still works
// after adding product flavors: tests and lint cover both channels, and
// assembleDebug builds both stable and nightly debug APKs.
tasks.register("testDebugUnitTest") {
    group = "verification"
    description = "Runs JVM unit tests for stable and nightly debug variants."
    dependsOn("testStableDebugUnitTest", "testNightlyDebugUnitTest")
}

// AGP already provides assembleDebug as the aggregate for every debug flavor.

tasks.register("lintDebug") {
    group = "verification"
    description = "Runs lint for stable and nightly debug variants."
    dependsOn("lintStableDebug", "lintNightlyDebug")
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.kotlinx.coroutines.android)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.core)

    // Rootfs download/extract (tar.gz + tar.xz).
    implementation(libs.commons.compress)
    implementation(libs.xz)

    // QR for the OpenCode pairing link (functional, pure JVM core).
    implementation(libs.zxing.core)

    // Real PTY + VT emulator + terminal view (Apache-2.0), vendored from
    // Termux v0.118.3 in app/libs. The emulator AAR was repacked with
    // libtermux.so rebuilt with NDK r29 so its 64-bit LOAD segments are
    // 16 KB aligned (Android 15+ 16 KB page-size devices).
    implementation(files("libs/terminal-view-v0.118.3.aar", "libs/terminal-emulator-v0.118.3.aar"))

    testImplementation(libs.junit)
}
