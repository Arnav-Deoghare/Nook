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

android {
    namespace = "com.arnav.nook"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.arnav.nook"
        minSdk = 29
        targetSdk = 35
        versionCode = 5
        versionName = "1.0.2"
        // GitHub Actions builds (see .github/workflows/release.yml) set their own version: dev builds
        // are named like 1.0.3-dev.202612112325, and every CI build gets a time-based versionCode
        // so each one installs over the last. Local builds keep the values above.
        (project.findProperty("nookVersionName") as String?)?.let { versionName = it }
        (project.findProperty("nookVersionCode") as String?)?.toIntOrNull()?.let { versionCode = it }

        // GitHub repository whose Releases Nook checks for updates, as "owner/repo" (must be public).
        // Leave empty to turn update checks off. dev.bat's release options bump versionCode and
        // versionName (1.0.1-alpha.1, 1.0.1-alpha.2, then 1.0.1) and build the signed APK to attach.
        buildConfigField("String", "UPDATE_REPO", "\"Arnav-Deoghare/Nook\"")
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
            // R8 shrinking stays off for now: nothing can break from missing keep rules.
            isMinifyEnabled = false
            signingConfig = signingConfigs.findByName("release")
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
    implementation(libs.androidx.biometric)

    // Voice notes and video: playback, and shrinking videos to fit the relay
    implementation(libs.media3.exoplayer)
    implementation(libs.media3.ui)
    implementation(libs.media3.transformer)
    implementation(libs.media3.effect)
    implementation(libs.media3.common)

    testImplementation(libs.junit)
}
