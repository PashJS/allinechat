package com.alline.chat

import android.app.Service
import android.content.Intent
import android.os.IBinder

/**
 * Stub used when Firebase isn't configured. Exists only so the manifest entry validates;
 * since FCM isn't initialised, Android never delivers a message to it and onStartCommand
 * is never called. The real implementation lives in src/fcm-on/.
 */
class AllineMessagingService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        stopSelf()
        return START_NOT_STICKY
    }
}
