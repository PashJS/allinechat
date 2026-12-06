plugins {
    id("com.android.application") version "9.1.1" apply false
    id("com.android.library") version "9.1.1" apply false
    id("org.jetbrains.kotlin.android") version "2.3.10" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.3.10" apply false
    id("org.jetbrains.kotlin.plugin.serialization") version "2.3.10" apply false
    // Firebase Cloud Messaging — applied conditionally in app/build.gradle.kts when
    // google-services.json is present, so the project still builds before you've set up
    // the Firebase console (FCM features will just no-op until the file exists).
    id("com.google.gms.google-services") version "4.4.2" apply false
}
