plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "com.axel.launcher"
    compileSdk = 35
    // Pin NDK secara eksplisit agar CI memakai versi yang sama persis.
    // NDK r26d = 26.3.11579264 (bukan ...265; angka itu tidak ada di repo Google).
    ndkVersion = "26.3.11579264"

    defaultConfig {
        applicationId = "com.axel.launcher"
        minSdk = 26          // Compose + Media3 aman; 26 menutup ~98% device aktif
        // SENGAJA 28 (bukan 35): Android 10+ melarang dlopen kode native dari folder
        // data aplikasi (filesDir/runtime/jre17/.../libjvm.so) untuk aplikasi dengan
        // targetSdk >= 29. PojavLauncher memakai angka yang sama untuk alasan ini.
        // compileSdk tetap 35; APK ini di-sideload, bukan untuk Play Store.
        targetSdk = 28
        versionCode = 32
        versionName = "0.9.21"
        // Jembatan JNI (app/src/main/cpp): libaxelbridge.so dibangun dengan NDK.
        // OpenJDK-Android & bridge LWJGL tetap artefak terpisah yang dipasok ke
        // filesDir/runtime/ saat runtime — TIDAK dibundel di APK ini.
        ndk {
            abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64")
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
        debug {
            // Potato Mode bisa diuji dari debug menu tanpa menunggu release.
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }

    buildFeatures { compose = true }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.media3.exoplayer)
    implementation(libs.androidx.media3.session)
    implementation(libs.androidx.media3.ui)
    implementation(libs.coil.compose)
    implementation(libs.okhttp)
    implementation(libs.androidx.palette)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.xz.java)
}
