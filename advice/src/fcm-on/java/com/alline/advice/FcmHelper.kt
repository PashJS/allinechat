package com.alline.advice

import android.content.Context
import com.google.firebase.FirebaseApp
import com.google.firebase.messaging.FirebaseMessaging
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Real Firebase Cloud Messaging integration, active once google-services.json
 * is present for com.alline.advice. Fetches the device's FCM token and hands
 * it to the server so a new inbound message wakes this phone even when the
 * app is fully closed.
 */
object FcmHelper {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun registerToken(context: Context) {
        try { FirebaseApp.initializeApp(context) } catch (_: Throwable) {}
        FirebaseMessaging.getInstance().token.addOnCompleteListener { task ->
            if (!task.isSuccessful) return@addOnCompleteListener
            val token = task.result
            scope.launch { Network.registerFcmToken(token) }
        }
    }

    fun unregisterToken(context: Context) {
        try { FirebaseMessaging.getInstance().deleteToken() } catch (_: Throwable) {}
    }
}
