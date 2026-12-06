package com.alline.advice

import android.content.Context

/**
 * No-op used when google-services.json isn't present. Drop a real one at
 * advice/google-services.json (register `com.alline.advice` as a new Android
 * app under the SAME Firebase project the main Alline server already uses —
 * firebase-admin server-side needs no changes, it can push to any app in that
 * project) and rebuild; Gradle swaps in the fcm-on/ version automatically.
 *
 * The app is fully usable without this — the inbox polls in the foreground —
 * push just means you're alerted while the app isn't open.
 */
object FcmHelper {
    fun registerToken(context: Context) { /* no-op */ }
    fun unregisterToken(context: Context) { /* no-op */ }
}
