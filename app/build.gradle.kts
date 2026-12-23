import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
}

// Release signing. dev.bat (option 8) creates the key and this file in C:\Users\<you>\.nook-keys,
// outside the project so neither can be committed. Without it, release builds come out unsigned.
val releaseSigning = Properties().apply {
    val f = file("${System.getProperty("user.home")}/.nook-keys/signing.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}

// KLIPY sticker and GIF search key, from local.properties (gitignored): NOOK_KLIPY_KEY=...
// or, on GitHub Actions, the NOOK_KLIPY_KEY secret (see .github/workflows/release.yml).
// Without it the panel's Search tab says so and makes no calls.
val klipyKey = (Properties().apply {
    val f = rootProject.file("local.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}.getProperty("NOOK_KLIPY_KEY") ?: System.getenv("NOOK_KLIPY_KEY") ?: "").trim()

android {
    namespace = "com.arnav.nook"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.arnav.nook"
        minSdk = 29
        targetSdk = 35
        versionCode = 5
        versionName = "0.0.1"
        // versionName is the base version; it only changes when you edit it. GitHub Actions builds
        // (see .github/workflows/release.yml) add a timestamp: 0.0.1-202612121200 for stable
        // releases from main, 0.0.1-dev.202612121130 for test builds from develop, and a
        // time-based versionCode so each one installs over the last. Local builds keep these values.
        (project.findProperty("nookVersionName") as String?)?.let { versionName = it }
        (project.findProperty("nookVersionCode") as String?)?.toIntOrNull()?.let { versionCode = it }

        // GitHub repository whose Releases Nook checks for updates, as "owner/repo" (must be public).
        // Leave empty to turn update checks off. Releases are built and published by GitHub Actions.
        buildConfigField("String", "UPDATE_REPO", "\"Arnav-Deoghare/Nook\"")
        buildConfigField("String", "KLIPY_KEY", "\"$klipyKey\"")
    }

    signingConfigs {
        // On GitHub Actions the key comes from the repo's secrets instead (see .github/workflows/release.yml).
        val ciKeystore = System.getenv("NOOK_KEYSTORE_FILE")
        if (!ciKeystore.isNullOrBlank()) {
            create("release") {
                storeFile = file(ciKeystore)
                storePassword = System.getenv("NOOK_STORE_PASSWORD")
                keyAlias = System.getenv("NOOK_KEY_ALIAS")
                keyPassword = System.getenv("NOOK_KEY_PASSWORD")
            }
        } else if (releaseSigning.getProperty("storeFile") != null) {
            create("release") {
                storeFile = file(releaseSigning.getProperty("storeFile"))
                storePassword = releaseSigning.getProperty("storePassword")
                keyAlias = releaseSigning.getProperty("keyAlias")
                keyPassword = releaseSigning.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            // R8 drops unused code and resources for a smaller APK. The libraries Nook uses
            // (SQLCipher, Room, Tink, OkHttp, Compose, Media3) ship their own keep rules.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release")
            // Phones only: leaves out the emulator (x86) copies of the native libraries, which
            // WebRTC made large. Debug builds keep them so the emulator still works.
            ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
        }
        debug {
            // Local testing only: -PnookMinify=true shrinks a debug build the same way, so the
            // shrunk app can be tried on a phone that has the debug build without reinstalling.
            if (project.hasProperty("nookMinify")) {
                isMinifyEnabled = true
                proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
        // Compresses the native libraries (WebRTC, SQLCipher) for a much smaller download. Android
        // unpacks them when it installs Nook, so the installed app takes slightly more space.
        jniLibs {
            useLegacyPackaging = true
        }
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.process)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.fragment.ktx)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.core)

    // QR scanning (pairing)
    implementation(libs.androidx.camera.core)
    implementation(libs.androidx.camera.camera2)
    implementation(libs.androidx.camera.lifecycle)
    implementation(libs.androidx.camera.view)
    implementation(libs.androidx.camera.video)
    implementation(libs.androidx.concurrent.futures)
    implementation(libs.zxing.core)

    // Encrypted local database
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)
    implementation(libs.androidx.sqlite.ktx)
    implementation(libs.sqlcipher.android)

    // Crypto, relay, app lock
    implementation(libs.tink.android)
    implementation(libs.okhttp)
    implementation(libs.webrtc.android)
    implementation(libs.androidx.biometric)

    // Voice notes and video: playback, and shrinking videos to fit the relay
    implementation(libs.media3.exoplayer)
    implementation(libs.media3.ui)
    implementation(libs.media3.transformer)
    implementation(libs.media3.effect)
    implementation(libs.media3.common)

    testImplementation(libs.junit)
}
