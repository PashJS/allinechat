package com.alline.advice

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Receives the data-only `advice_message` push (see server/src/advicestaff.ts
 * `notifyStaff`) and turns it into a notification. Tapping it opens
 * [MainActivity] straight into the relevant thread.
 */
class AdviceMessagingService : FirebaseMessagingService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    companion object {
        const val CHANNEL_ID = "advice_messages"
        const val NOTIF_ID = 5001
    }

    override fun onCreate() {
        super.onCreate()
        ensureChannel()
    }

    override fun onNewToken(token: String) {
        scope.launch { Network.registerFcmToken(token) }
    }

    override fun onMessageReceived(remote: RemoteMessage) {
        val data = remote.data
        if (data["type"] != "advice_message") return
        val sender = data["sender"] ?: "Someone"
        val text = data["text"] ?: "New message"
        val threadId = data["threadId"]
        val subject = data["subject"] ?: ""

        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            if (threadId != null) putExtra("threadId", threadId)
        }
        val pi = PendingIntent.getActivity(
            this, threadId?.hashCode() ?: 0, openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val title = if (subject.isNotBlank()) "$sender · $subject" else sender
        val notif = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_advice_launcher)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(pi)
            .build()

        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(threadId?.hashCode() ?: NOTIF_ID, notif)
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (nm.getNotificationChannel(CHANNEL_ID) != null) return
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "New support messages", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "A user or guest sent a new message to Alline Advice."
            }
        )
    }
}
