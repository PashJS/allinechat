package com.alline.chat

import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder

/**
 * Lightweight foreground service that runs while the user has an active call. Its job
 * isn't audio routing or signalling — those live in CallScreen / WebRtcCallManager — but
 * to keep the call notification pinned in the system tray so:
 *   - Android knows the app is in a call and grants the appropriate audio/CPU priority.
 *   - The user always sees a system-level call indicator and can hang up from anywhere.
 *   - The process is shielded from background-kill heuristics for the call's duration.
 *
 * Lifecycle is driven by MainActivity reacting to CallState.ACTIVE / IDLE transitions.
 */
class CallForegroundService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val peer = intent?.getStringExtra(EXTRA_PEER) ?: lastPeer
        lastPeer = peer
        // Sharing the screen in a 1:1 call: Android 14 wants a foreground service
        // of type mediaProjection running BEFORE the capture starts. The call's
        // own service takes that type on as well; it stays for the call.
        if (intent?.getBooleanExtra(EXTRA_SCREEN, false) == true) screen = true
        val notif = Notifications.buildOngoingCallNotification(this, peer)
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                var type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_PHONE_CALL
                } else 0
                // Camera and microphone: since Android 11 an app in the background may
                // only keep using them through a foreground service of these types.
                // Without them, leaving Alline froze your picture for the other side.
                // Only what was granted: a type without its permission throws.
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    fun granted(p: String) = androidx.core.content.ContextCompat.checkSelfPermission(this, p) ==
                        android.content.pm.PackageManager.PERMISSION_GRANTED
                    if (granted(android.Manifest.permission.CAMERA))
                        type = type or android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
                    if (granted(android.Manifest.permission.RECORD_AUDIO))
                        type = type or android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                }
                if (screen) type = type or android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
                startForeground(Notifications.NOTIF_ID_ONGOING_CALL, notif, type)
            } else {
                startForeground(Notifications.NOTIF_ID_ONGOING_CALL, notif)
            }
        } finally {
            if (screen) screenReady?.complete(Unit)
        }
        return START_STICKY
    }

    override fun onDestroy() {
        screen = false
        super.onDestroy()
        Notifications.cancelOngoingCall(this)
    }

    companion object {
        const val EXTRA_PEER = "peer"
        const val EXTRA_SCREEN = "screen"
        @Volatile private var screen = false
        @Volatile private var lastPeer = "Call"
        @Volatile private var screenReady: kotlinx.coroutines.CompletableDeferred<Unit>? = null

        /** Let this call share the screen: returns once the service may hold a media projection. */
        suspend fun allowScreenShare(context: Context) {
            if (screen) return
            val ready = kotlinx.coroutines.CompletableDeferred<Unit>()
            screenReady = ready
            val intent = Intent(context, CallForegroundService::class.java).putExtra(EXTRA_SCREEN, true)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) context.startForegroundService(intent) else context.startService(intent)
            kotlinx.coroutines.withTimeoutOrNull(3000) { ready.await() }
        }

        fun start(context: Context, peer: String) {
            val intent = Intent(context, CallForegroundService::class.java).apply {
                putExtra(EXTRA_PEER, peer)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            try { context.stopService(Intent(context, CallForegroundService::class.java)) } catch (_: Throwable) {}
        }
    }
}
