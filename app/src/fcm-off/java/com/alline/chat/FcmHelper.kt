package com.alline.chat

import android.content.Context

/**
 * No-op FCM helper used when google-services.json isn't present. The build picks this
 * file via the sourceSet switch in app/build.gradle.kts. Drop a real google-services.json
 * at app/google-services.json and rebuild — Gradle will swap in the fcm-on/ version that
 * actually talks to Firebase.
 */
object FcmHelper {
    fun registerToken(context: Context, username: String) { /* no-op */ }
    fun unregisterToken(context: Context) { /* no-op */ }
}
