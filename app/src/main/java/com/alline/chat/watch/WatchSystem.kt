package com.alline.chat.watch

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.Ringtone
import android.media.RingtoneManager
import android.os.Build
import android.os.IBinder
import android.os.VibrationEffect
import android.os.Vibrator
import androidx.core.app.NotificationCompat
import com.alline.chat.MainActivity
import com.alline.chat.NetworkModule
import com.alline.chat.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/*
 * The Android-system side of WatchTogether: the ring, the invite notification
 * that wakes a locked phone, the foreground service that keeps voice alive in
 * the background, and the notification's Decline/Leave buttons.
 */

// ─── The ring ───────────────────────────────────────────────────────────────

/**
 * WatchTogether's own ringtone.
 *
 * TODO(ringtone): the dedicated sound is still to come. When it does, drop it
 * in res/raw/ and point [soundUri] at it — and bump [WatchNotifications]'s
 * CHANNEL_ID suffix, because Android freezes a channel's sound at creation.
 * Until then it uses the phone's ringtone with a rhythm of its own, so it is
 * already distinguishable from a call by feel.
 */
object WatchRingtone {
    private var ringtone: Ringtone? = null
    private var vibrator: Vibrator? = null

    fun soundUri(context: Context) =
        RingtoneManager.getActualDefaultRingtoneUri(context, RingtoneManager.TYPE_RINGTONE)
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)

    /** A double-tap rhythm, unlike a call's long buzz. */
    private val PATTERN = longArrayOf(0, 180, 120, 180, 900)

    fun start(context: Context) {
        stop()
        runCatching {
            ringtone = RingtoneManager.getRingtone(context, soundUri(context))?.apply {
                audioAttributes = AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) isLooping = true
                play()
            }
        }
        runCatching {
            val v = context.getSystemService(Vibrator::class.java)
            vibrator = v
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) v?.vibrate(VibrationEffect.createWaveform(PATTERN, 0))
            else @Suppress("DEPRECATION") v?.vibrate(PATTERN, 0)
        }
    }

    fun stop() {
        runCatching { ringtone?.stop() }
        ringtone = null
        runCatching { vibrator?.cancel() }
        vibrator = null
    }
}

// ─── Notifications ──────────────────────────────────────────────────────────

object WatchNotifications {
    /** Versioned: a channel's sound is fixed once created. Bump when the ringtone lands. */
    private const val CHANNEL_ID = "watch_invites_v1"
    private const val SESSION_CHANNEL_ID = "watch_session_v1"
    const val NOTIF_INVITE = 4201
    const val NOTIF_SESSION = 4202

    const val EXTRA_ACTION = "watch_action"
    const val EXTRA_ID = "watch_id"
    const val EXTRA_FROM = "watch_from"
    const val EXTRA_TITLE = "watch_title"
    const val ACTION_SHOW = "show"
    const val ACTION_ACCEPT = "accept"
    const val ACTION_DECLINE = "com.alline.chat.watch.DECLINE"
    const val ACTION_LEAVE = "com.alline.chat.watch.LEAVE"

    private fun channels(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL_ID, "WatchTogether invites", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Someone wants to watch a video with you"
                setSound(WatchRingtone.soundUri(context), AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
                enableVibration(true)
                vibrationPattern = longArrayOf(0, 180, 120, 180, 900)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            })
        }
        if (nm.getNotificationChannel(SESSION_CHANNEL_ID) == null) {
            nm.createNotificationChannel(NotificationChannel(SESSION_CHANNEL_ID, "WatchTogether in progress", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Shown while you are watching together"
                setSound(null, null)
            })
        }
    }

    private fun openApp(context: Context, action: String, id: String, from: String, title: String, code: Int) =
        PendingIntent.getActivity(context, code, Intent(context, MainActivity::class.java).apply {
            putExtra(EXTRA_ACTION, action); putExtra(EXTRA_ID, id)
            putExtra(EXTRA_FROM, from); putExtra(EXTRA_TITLE, title)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

    /**
     * Rings a phone that is asleep, locked or killed. Like a call: the
     * full-screen intent only SHOWS the invite — joining (which opens the
     * microphone) is reachable only by pressing Join.
     */
    fun postInvite(context: Context, id: String, from: String, title: String) {
        runCatching { channels(context) }
        val show = openApp(context, ACTION_SHOW, id, from, title, NOTIF_INVITE)
        val join = openApp(context, ACTION_ACCEPT, id, from, title, NOTIF_INVITE + 1)
        val decline = PendingIntent.getBroadcast(context, NOTIF_INVITE + 2,
            Intent(context, WatchActionReceiver::class.java).apply { action = ACTION_DECLINE; putExtra(EXTRA_ID, id) },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val n = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.newapplogo)
            .setContentTitle("@$from wants to watch together")
            .setContentText(title)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setOngoing(true)
            .setAutoCancel(false)
            .setTimeoutAfter(45_000)
            .setContentIntent(show)
            .setFullScreenIntent(show, true)
            .addAction(0, "Decline", decline)
            .addAction(0, "Join", join)
            .build()
        runCatching { context.getSystemService(NotificationManager::class.java)?.notify(NOTIF_INVITE, n) }
    }

    fun cancelInvite(context: Context) {
        runCatching { context.getSystemService(NotificationManager::class.java)?.cancel(NOTIF_INVITE) }
    }

    fun session(context: Context, title: String): Notification {
        runCatching { channels(context) }
        val open = PendingIntent.getActivity(context, NOTIF_SESSION, Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val leave = PendingIntent.getBroadcast(context, NOTIF_SESSION + 1,
            Intent(context, WatchActionReceiver::class.java).apply { action = ACTION_LEAVE },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(context, SESSION_CHANNEL_ID)
            .setSmallIcon(R.drawable.newapplogo)
            .setContentTitle("WatchTogether")
            .setContentText(title)
            .setOngoing(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setContentIntent(open)
            .addAction(0, "Leave", leave)
            .build()
    }
}

// ─── Background ─────────────────────────────────────────────────────────────

/**
 * Keeps the process — and so the voice room and the sync socket — alive when
 * the app is backgrounded mid-session. Typed media playback + microphone,
 * which is what Android 14+ requires to keep capturing audio in the background.
 */
class WatchSessionService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val n = WatchNotifications.session(this, intent?.getStringExtra(EXTRA_TITLE) ?: "Watching together")
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                startForeground(WatchNotifications.NOTIF_SESSION, n,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
            } else {
                startForeground(WatchNotifications.NOTIF_SESSION, n)
            }
        }.onFailure {
            // Microphone type refused (no permission yet): media playback alone
            // still keeps the session and the video sync alive.
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    startForeground(WatchNotifications.NOTIF_SESSION, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
                } else startForeground(WatchNotifications.NOTIF_SESSION, n)
            }
        }
        return START_NOT_STICKY
    }

    companion object {
        private const val EXTRA_TITLE = "title"
        fun start(context: Context, title: String) {
            val i = Intent(context, WatchSessionService::class.java).putExtra(EXTRA_TITLE, title)
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) context.startForegroundService(i) else context.startService(i)
            }
        }
        fun stop(context: Context) {
            runCatching { context.stopService(Intent(context, WatchSessionService::class.java)) }
        }
    }
}

/** Decline (from the invite) and Leave (from the session notification), headless. */
class WatchActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            WatchNotifications.ACTION_DECLINE -> {
                val id = intent.getStringExtra(WatchNotifications.EXTRA_ID) ?: return
                WatchNotifications.cancelInvite(context)
                WatchRingtone.stop()
                if (WatchManager.phase.value is WatchManager.Phase.Incoming) {
                    WatchManager.decline(id)
                } else {
                    // App process cold: no manager state, maybe no socket. Ask over HTTP.
                    val pending = goAsync()
                    CoroutineScope(Dispatchers.IO).launch {
                        try { NetworkModule.watchDecline(id) } finally { pending.finish() }
                    }
                }
            }
            WatchNotifications.ACTION_LEAVE -> {
                if (WatchManager.isHost()) WatchManager.endForEveryone() else WatchManager.leave()
            }
        }
    }
}
