plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.atothei.roadhouse.overlay"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.atothei.roadhouse.overlay.groq"
        minSdk = 26
        targetSdk = 36
        versionCode = 22
        versionName = "1.0.22"
        // Moto G 2025 is arm64; shipping one ABI keeps the sherpa-onnx
        // native libs from bloating the APK with x86/arm32 copies.
        ndk { abiFilters += listOf("arm64-v8a") }
    }

    // Explicit debug signing. The first CI build produced an APK with no
    // signature files in META-INF and Android refused to parse it, so the
    // debug keystore is restored in the workflow from the secret (standard debug
    // credentials) and used here. If the keystore file is absent (local
    // builds), AGP falls back to its default ~/.android/debug.keystore.
    signingConfigs {
        getByName("debug") {
            val ks = file("../debug.keystore")
            if (ks.exists()) {
                storeFile = ks
                storePassword = "android"
                keyAlias = "androiddebugkey"
                keyPassword = "android"
            }
        }
        // Release signing for the Play AAB pipeline. Credentials are read
        // from environment variables that only the build-aab workflow sets
        // (from repo secrets); when OVERLAY_KEYSTORE_PATH is absent the
        // config stays empty and local/debug builds are unaffected.
        create("release") {
            val ksPath = System.getenv("OVERLAY_KEYSTORE_PATH")
            if (!ksPath.isNullOrBlank()) {
                storeFile = file(ksPath)
                storePassword = System.getenv("OVERLAY_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("OVERLAY_KEY_ALIAS")
                keyPassword = System.getenv("OVERLAY_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            // Sign only when the AAB workflow supplied the keystore env
            // vars; otherwise the release build stays unsigned, as before.
            if (!System.getenv("OVERLAY_KEYSTORE_PATH").isNullOrBlank()) {
                signingConfig = signingConfigs.getByName("release")
            }
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
        debug {
            // No applicationIdSuffix on purpose: the debug APK installs as
            // com.atothei.roadhouse.overlay.groq, alongside the Gemini build.
            versionNameSuffix = "-debug"
        }
    }

    buildFeatures {
        buildConfig = true
    }

    // Two distribution channels, same app. "full" is the GitHub/debug
    // APK Jeramy sideloads — it keeps every permission and feature.
    // "play" is the Play Store build: Play policy restricts READ_SMS to
    // default SMS handlers and CALL_PHONE is never used (calls are
    // ACTION_DIAL only), so src/play/AndroidManifest.xml strips both
    // from the play variant's merged manifest. Code checks
    // BuildConfig.PLAY_BUILD so the play build never asks for or relies
    // on a permission it does not declare.
    flavorDimensions += "channel"
    productFlavors {
        create("full") {
            dimension = "channel"
            buildConfigField("boolean", "PLAY_BUILD", "false")
        }
        create("play") {
            dimension = "channel"
            applicationId = "com.atothei.roadhouse.overlay"
            buildConfigField("boolean", "PLAY_BUILD", "true")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    // EncryptedSharedPreferences for the BYOK Groq key. No key is ever
    // compiled into the app; this only protects the key the user pastes in.
    implementation("androidx.security:security-crypto:1.1.0-alpha06")
    // CameraX for hands-free video + photos (no taps to start recording).
    // The system-camera intent path cannot auto-start recording, so it
    // was not used; CameraX starts the moment the activity opens.
    implementation("androidx.camera:camera-core:1.3.4")
    implementation("androidx.camera:camera-camera2:1.3.4")
    implementation("androidx.camera:camera-lifecycle:1.3.4")
    implementation("androidx.camera:camera-video:1.3.4")
    implementation("androidx.camera:camera-view:1.3.4")
    // On-device streaming ASR (offline voice). Model downloads on first
    // run (~44 MB to app storage), not bundled in the APK.
    implementation("com.github.k2-fsa.sherpa-onnx:sherpa-onnx:v1.13.5")
    testImplementation("junit:junit:4.13.2")
}
