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
        versionCode = 4
        versionName = "0.1.3"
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

    // Real PTY + VT emulator + terminal view (Apache-2.0), vendored from
    // Termux v0.118.3 in app/libs. The emulator AAR was repacked with
    // libtermux.so rebuilt with NDK r29 so its 64-bit LOAD segments are
    // 16 KB aligned (Android 15+ 16 KB page-size devices).
    implementation(files("libs/terminal-view-v0.118.3.aar", "libs/terminal-emulator-v0.118.3.aar"))

    testImplementation(libs.junit)
}
