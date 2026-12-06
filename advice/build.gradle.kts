plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

// Same trick as :app — Firebase only applies once google-services.json exists
// for THIS package (com.alline.advice), so the module builds and the app is
// fully usable (via polling) before Firebase is set up. Push notifications
// switch on the moment the file is dropped in, no code changes needed.
val googleServicesFile = file("google-services.json")
val fcmEnabled = googleServicesFile.exists()
if (fcmEnabled) {
    apply(plugin = "com.google.gms.google-services")
}

android {
    namespace = "com.alline.advice"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.alline.advice"
        minSdk = 26
        targetSdk = 34
        versionCode = 1
        versionName = "1.0"

        vectorDrawables {
            useSupportLibrary = true
        }
        buildConfigField("boolean", "FCM_ENABLED", fcmEnabled.toString())
    }

    // Real Firebase code in src/fcm-on/, no-op stub in src/fcm-off/ — exactly
    // the same source-set switch :app uses.
    sourceSets {
        getByName("main") {
            java.srcDir(if (fcmEnabled) "src/fcm-on/java" else "src/fcm-off/java")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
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
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

kotlin {
    jvmToolchain(17)
}

dependencies {
    implementation("androidx.core:core-ktx:1.12.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.7.0")
    implementation("androidx.activity:activity-compose:1.8.2")

    implementation(platform("androidx.compose:compose-bom:2025.04.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.ui:ui-tooling-preview")
    debugImplementation("androidx.compose.ui:ui-tooling")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")

    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")

    val ktorVersion = "2.3.12"
    implementation("io.ktor:ktor-client-core:$ktorVersion")
    implementation("io.ktor:ktor-client-okhttp:$ktorVersion")
    implementation("io.ktor:ktor-client-content-negotiation:$ktorVersion")
    implementation("io.ktor:ktor-serialization-kotlinx-json:$ktorVersion")

    // Encrypted at-rest storage for the staff token — this single credential
    // can reply to every user's support thread, so plain SharedPreferences
    // (the pattern the consumer app uses for everything else) isn't enough here.
    implementation("androidx.security:security-crypto:1.1.0-alpha06")

    if (fcmEnabled) {
        implementation(platform("com.google.firebase:firebase-bom:33.5.1"))
        implementation("com.google.firebase:firebase-messaging-ktx")
    }
}
