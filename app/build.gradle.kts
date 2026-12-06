import java.util.Properties
import java.io.FileInputStream

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

// Apply Firebase only when google-services.json is present — keeps the project buildable
// before the user has set up their Firebase project. Once they drop the file at
// app/google-services.json the next build will include FCM end-to-end.
val googleServicesFile = file("google-services.json")
val fcmEnabled = googleServicesFile.exists()
if (fcmEnabled) {
    apply(plugin = "com.google.gms.google-services")
}

// Load signing credentials from keystore.properties (gitignored). Falls back to nulls so
// debug builds work even if the file isn't present (e.g. on a fresh clone).
val keystoreProps = Properties().apply {
    val f = rootProject.file("keystore.properties")
    if (f.exists()) FileInputStream(f).use { load(it) }
}

android {
    namespace = "com.alline.chat"
    compileSdk = 36

    signingConfigs {
        // One debug key wherever the app is built, so a new build always installs
        // over the last one. Android refuses an update signed by another key, and
        // the only way past that, uninstalling, wipes this device's encryption
        // keys: everything sent before becomes unreadable on it.
        getByName("debug") {
            storeFile = file("debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
        create("release") {
            keystoreProps.getProperty("storeFile")?.let { storeFile = file(it) }
            keystoreProps.getProperty("storePassword")?.let { storePassword = it }
            keystoreProps.getProperty("keyAlias")?.let { keyAlias = it }
            keystoreProps.getProperty("keyPassword")?.let { keyPassword = it }
        }
    }

    defaultConfig {
        applicationId = "com.alline.chat"
        minSdk = 24
        targetSdk = 34
        versionCode = 53
        versionName = "4.2.1"

        // Update builds (`gradlew assembleDebug -PupdateApk`, what publish_release.js
        // dev expects): phones only, so arm64 alone. With the native libraries
        // compressed below that takes the download from ~188 MB to ~112 MB. 4.0's
        // downloader holds the whole APK in memory twice, so this is also what lets
        // 4.0 phones fetch their first update at all. Plain debug builds keep every
        // ABI for emulators.
        if (project.hasProperty("updateApk")) ndk { abiFilters += "arm64-v8a" }

        vectorDrawables {
            useSupportLibrary = true
        }
        // BuildConfig.FCM_ENABLED so the FCM service can short-circuit cleanly when
        // Firebase isn't configured yet (no google-services.json present).
        buildConfigField("boolean", "FCM_ENABLED", fcmEnabled.toString())
    }

    // Source set switch: real Firebase code in src/fcm-on/, stubs in src/fcm-off/. AGP
    // pulls in exactly one — so the same class names compile to either FCM-using or
    // no-op behavior depending on whether google-services.json is in place.
    sourceSets {
        getByName("main") {
            java.srcDir(if (fcmEnabled) "src/fcm-on/java" else "src/fcm-off/java")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            // Use the release signing config when keystore.properties is present.
            // If it's missing (e.g. on CI without secrets), the APK will be unsigned.
            if (keystoreProps.getProperty("storeFile") != null) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
        // Release performance on a debug-signed phone: everything that makes a
        // release build fast (not debuggable, so ART fully optimizes it and Compose
        // runs without its debug overhead), but signed with the shared debug key,
        // so it installs OVER the debug build and keeps the device's E2E keys.
        //   gradlew :app:assembleFast  →  app/build/outputs/apk/fast/app-fast.apk
        create("fast") {
            initWith(getByName("release"))
            signingConfig = signingConfigs.getByName("debug")
            isDebuggable = false
            matchingFallbacks += listOf("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    // kotlinOptions replaced with top-level kotlin block below
    buildFeatures {
        compose = true
        // Generates BuildConfig — UpdateChecker reads BuildConfig.VERSION_CODE to compare
        // against /version on the server.
        buildConfig = true
    }
    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
        // Required so the packager keeps the dependency's 16 KB-aligned .so files
        // aligned in the final APK. Pre-AGP-8.5 this defaulted to true and dropped
        // alignment; we set it explicitly.
        jniLibs {
            // Update builds compress their native libraries (half the size; Android
            // extracts them on install). Everything else keeps them stored + aligned.
            useLegacyPackaging = project.hasProperty("updateApk")
        }
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.12.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.7.0")
    implementation("androidx.lifecycle:lifecycle-process:2.7.0")
    implementation("androidx.activity:activity-compose:1.8.2")
    implementation("androidx.exifinterface:exifinterface:1.4.2")
    // 2025.04.00+ ships ui-graphics with the 16 KB-aligned libandroidx.graphics.path.so.
    implementation(platform("androidx.compose:compose-bom:2025.04.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.ui:ui-tooling-preview")
    debugImplementation("androidx.compose.ui:ui-tooling")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
    implementation("androidx.compose.material3:material3")
    // Phosphor Icons — rounded, iOS-like icon pack (replaces Material Icons).
    implementation("com.adamglin:phosphor-icon:1.0.0")
    // Liquid glass: our own engine and its components (:liquidglass), as in the preview app
    implementation(project(":liquidglass"))
    implementation("io.github.kyant0:shapes:1.2.0")

    // ZXing core — pure-Java QR encoder used to render channel invite QR codes.
    implementation("com.google.zxing:core:3.5.3")

    // Biometric / device-credential prompt for the App Lock feature.
    implementation("androidx.biometric:biometric:1.1.0")

    // Play Age Signals — the store's own age band (0-12 / 13-15 / 16-17 / 18+)
    // without collecting a birthdate, document or selfie. Tier 1 of the age
    // assurance waterfall (see AgeVerification.kt), and the mechanism the state
    // App Store Accountability Acts expect developers to consume.
    implementation("com.google.android.play:age-signals:0.0.4")

    // Navigation and Serialization for Preview Page
    val navVersion = "2.8.7"
    implementation("androidx.navigation:navigation-compose:$navVersion")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")

    // Ktor Client for REST
    val ktorVersion = "2.3.12"
    implementation("io.ktor:ktor-client-core:$ktorVersion")
    implementation("io.ktor:ktor-client-okhttp:$ktorVersion")
    implementation("io.ktor:ktor-client-content-negotiation:$ktorVersion")
    implementation("io.ktor:ktor-serialization-kotlinx-json:$ktorVersion")

    // Socket.io for Real-time
    implementation("io.socket:socket.io-client:2.1.0")

    // Google Nearby Connections — offline device-to-device messaging (one of the
    // selectable transports for the nearby messenger). Auto-uses BT + BLE + Wi-Fi.
    implementation("com.google.android.gms:play-services-nearby:19.3.0")

    // Google Play Billing (Alline Plus subscription) — ktx for coroutine APIs.
    implementation("com.android.billingclient:billing-ktx:7.1.1")

    // WebRTC for real audio/video calls.
    // m125+ ships libjingle_peerconnection_so.so 16 KB-aligned.
    implementation("io.github.webrtc-sdk:android:125.6422.07")

    // CameraX fallback capturer for WebRTC video frames.
    // 1.4.2 ships libimage_processing_util_jni.so 16 KB-aligned.
    val cameraxVersion = "1.4.2"
    implementation("androidx.camera:camera-core:$cameraxVersion")
    implementation("androidx.camera:camera-camera2:$cameraxVersion")
    implementation("androidx.camera:camera-lifecycle:$cameraxVersion")
    implementation("androidx.camera:camera-view:$cameraxVersion")
    // VideoCapture / Recorder for the in-app camera's "record video" footer.
    implementation("androidx.camera:camera-video:$cameraxVersion")

    // Logging
    implementation("org.slf4j:slf4j-android:1.7.36")

    // Google Fonts
    implementation("androidx.compose.ui:ui-text-google-fonts:1.7.5")

    // Media playback. ExoPlayer (media3) replaces the legacy
    // android.media.MediaPlayer for both video and voice. The OkHttp
    // DataSource backs the HTTP layer with our NetworkModule.sharedOkHttp
    // — so media fetches go through the same Cloudflare-pinned DNS
    // resolver the rest of the app uses, instead of MediaPlayer's
    // native C++ HTTP stack that bypasses everything.
    val media3Version = "1.3.1"
    implementation("androidx.media3:media3-exoplayer:$media3Version")
    implementation("androidx.media3:media3-datasource-okhttp:$media3Version")
    // WatchTogether: HLS (.m3u8) streams play in the same native player.
    implementation("androidx.media3:media3-exoplayer-hls:$media3Version")
    // WatchTogether voice: the self-hosted LiveKit SFU. Ships its own WebRTC
    // under a PREFIXED package (livekit.org.webrtc), so it coexists with the
    // io.github.webrtc-sdk build the 1:1 call path uses.
    implementation("io.livekit:livekit-android:2.29.1")

    // Image Loading
    implementation("io.coil-kt:coil-compose:2.6.0")
    // VideoFrameDecoder for showing first-frame thumbnails of mp4s in the gallery
    // and the chat bubbles. Without this, AsyncImage(video URI) decodes to nothing
    // and the tile stays gray.
    implementation("io.coil-kt:coil-video:2.6.0")
    // Animated GIF/WebP decoding. Without this Coil renders only the first
    // frame, which would make Media Controlling → "Autoplay GIFs" a switch
    // over nothing.
    implementation("io.coil-kt:coil-gif:2.6.0")
    // Lottie for the swipe-to-delete reveal animation on inbox rows.
    // 6.4.0+ supports both .json and the zipped `.lottie` format natively.
    implementation("com.airbnb.android:lottie-compose:6.4.0")

    // Plain-JVM tests: the E2E3 protocol core is checked against the frozen
    // vectors from server/src/e2e3-vectors.json.
    testImplementation("junit:junit:4.13.2")

    // Post-quantum: ML-KEM-768 (FIPS 203) for the hybrid E2E3 handshake.
    // Lightweight API only (org.bouncycastle.pqc.crypto.mlkem) — no JCA
    // provider is registered, so nothing clashes with the platform's own copy.
    implementation("org.bouncycastle:bcprov-jdk18on:1.80")
    // SvgDecoder for the one-time decode of the chat-screen wallpaper SVG.
    // (Formerly used to decode the chat wallpaper tile; that artwork is gone.)
    // of the process, so subsequent reads paint synchronously like any other
    // res/drawable.
    implementation("io.coil-kt:coil-svg:2.6.0")
    // SvgDecoder for the chat-screen vector background loaded from
    // `assets/svg/background.svg`. Coil parses once and caches the decoded
    // bitmap so subsequent chat opens are instant.
    implementation("io.coil-kt:coil-svg:2.6.0")
    // Used to derive a "dominant color" from a user's profile picture so the camera-off
    // overlay isn't a stark white rectangle but a tinted backdrop that matches the avatar.
    implementation("androidx.palette:palette-ktx:1.0.0")

    // EncryptedSharedPreferences for the auth token. The prefs file is
    // AES-GCM encrypted with a master key that lives in AndroidKeyStore,
    // so malware that can read /data/data/.../shared_prefs walks away
    // with ciphertext instead of a usable Bearer token.
    implementation("androidx.security:security-crypto:1.1.0-alpha06")

    // Firebase Cloud Messaging — only added when google-services.json is in place.
    // AllineMessagingService is reflection-loaded so it doesn't require the dep at compile time.
    if (fcmEnabled) {
        implementation(platform("com.google.firebase:firebase-bom:33.5.1"))
        implementation("com.google.firebase:firebase-messaging-ktx")
    }
}

kotlin {
    jvmToolchain(17)
}
