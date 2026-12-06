package com.alline.chat

import android.content.Context
import com.google.firebase.FirebaseApp
import com.google.firebase.messaging.FirebaseMessaging
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Real Firebase Cloud Messaging integration. Active when google-services.json is present
 * in app/. Fetches the device's FCM token and registers it with the Alline server so the
 * server can push high-priority notifications even when our app is fully killed.
 */
object FcmHelper {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun registerToken(context: Context, username: String) {
        // Defensive — Firebase may not be initialised on cold start of certain build flavors.
        try { FirebaseApp.initializeApp(context) } catch (_: Throwable) {}

        FirebaseMessaging.getInstance().token.addOnCompleteListener { task ->
            if (!task.isSuccessful) {
                DebugState.log("FCM", "getToken failed: ${task.exception?.message}")
                return@addOnCompleteListener
            }
            val token = task.result
            DebugState.log("FCM", "token=${token.take(16)}…")
            scope.launch {
                val ok = NetworkModule.registerFcmToken(token)
                DebugState.log("FCM", "register ok=$ok")
            }
        }
    }

    fun unregisterToken(context: Context) {
        scope.launch {
            try {
                val ok = NetworkModule.unregisterFcmToken()
                DebugState.log("FCM", "unregister ok=$ok")
            } catch (e: Exception) {
                DebugState.log("FCM", "unregister failed: ${e.message}")
            }
            // Delete the local token so the next user/install gets a fresh one.
            try { FirebaseMessaging.getInstance().deleteToken() } catch (_: Throwable) {}
        }
    }
}
