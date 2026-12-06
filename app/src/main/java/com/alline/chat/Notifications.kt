package com.alline.chat

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.lifecycle.Lifecycle

/**
 * Notification setup for the app: one channel for messages (custom WAV + buzz), one for
 * incoming calls (system ringtone + buzz, full-screen intent so it pops up over the lock
 * screen). Channel creation is idempotent — safe to call multiple times.
 *
 * Custom message sound: drop your file at `app/src/main/res/raw/notification.wav`.
 * If it's missing the channel falls back to the platform default notification sound.
 */
object Notifications {
    const val CHANNEL_ONGOING_CALL = "ongoing_call"
    const val CHANNEL_SECURITY = "security"
    const val NOTIF_ID_CALL = 1001
    const val NOTIF_ID_ONGOING_CALL = 1002
    const val NOTIF_ID_DEVICE_OPEN = 1005
    private const val NOTIF_TAG_MSG = "msg"
    private const val NOTIF_TAG_DEVOPEN = "devopen"

    /** Create channels — call once on app start. Cheap to call repeatedly. */
    /** Bundle key for message notifications. */
    private const val GROUP_MESSAGES = "alline_messages"
    private const val GROUP_SUMMARY_ID = 0x5A11E
    /** MainActivity reads this to route straight into the chat that was tapped. */
    const val EXTRA_OPEN_CHAT = "alline_open_chat"
    /** Tapping an event notification (or an alarm) opens this group → this event. */
    const val EXTRA_EVENT_CHAT = "alline_event_chat"
    const val EXTRA_EVENT_ID = "alline_event_id"
    /** Event alarms: their own channel so the person can tune them apart from messages. */
    const val CHANNEL_EVENT_ALARM = "event_alarms"
    private const val NOTIF_TAG_EVENT = "event"

    fun ensureChannels(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        createMessagesChannel(context, nm)
        createCallsChannel(context, nm)

        // ─── Ongoing call channel ─────────────────────────────────────────
        // Low-importance: silent, ongoing notification that surfaces the active call in
        // the system tray. The actual call audio is handled by WebRTC; this channel is
        // purely a chrome indicator that mirrors the system's "phone call in progress"
        // experience.
        val ongoingChannel = NotificationChannel(
            CHANNEL_ONGOING_CALL,
            "Active call",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Ongoing call indicator"
            setSound(null, null)
            enableVibration(false)
        }
        nm.createNotificationChannel(ongoingChannel)

        // ─── Security channel ─────────────────────────────────────────────
        // High importance so "your account was opened on another device"
        // alerts surface as a heads-up — this is a security signal.
        val securityChannel = NotificationChannel(
            CHANNEL_SECURITY,
            "Security alerts",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Alerts when Alline Chat is opened on your devices"
            enableVibration(true)
            setShowBadge(true)
        }
        nm.createNotificationChannel(securityChannel)
    }

    /** Returns the URI of res/raw/notification.<wav|mp3|ogg> if present, else null. */
    private fun customMessageSoundUri(context: Context): Uri? {
        val id = context.resources.getIdentifier("notification", "raw", context.packageName)
        return if (id != 0) Uri.parse("android.resource://${context.packageName}/$id") else null
    }

    /** Build the Messages channel under the current versioned id, honouring the
     *  Notification settings (importance / sound / vibration / badge / visibility).
     *  Android locks a channel after creation, so settings changes bump the
     *  version (new id) via [rebuildChannels]. */
    private fun createMessagesChannel(context: Context, nm: NotificationManager) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val id = NotificationSettings.messagesChannelId()
        if (nm.getNotificationChannel(id) != null) return
        val channel = NotificationChannel(id, "Messages", NotificationSettings.messagesImportance(context)).apply {
            description = "New chat messages"
            val vibrate = NotificationSettings.messagesVibrate(context)
            enableVibration(vibrate)
            if (vibrate) vibrationPattern = longArrayOf(0, 180, 80, 180)
            if (NotificationSettings.soundEnabled(context)) {
                val sound = NotificationSettings.chosenSoundUri()
                    ?: customMessageSoundUri(context)
                    ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
                    ?: android.provider.Settings.System.DEFAULT_NOTIFICATION_URI
                setSound(
                    sound,
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_NOTIFICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                )
            } else {
                setSound(null, null)
            }
            setShowBadge(NotificationSettings.messagesBadge(context))
            lockscreenVisibility = NotificationSettings.lockscreenVisibility(context)
        }
        nm.createNotificationChannel(channel)
        DebugState.log("Notif", "msg channel=${channel.id} imp=${channel.importance} sound=${channel.sound != null} vib=${channel.shouldVibrate()}")
    }

    private fun createCallsChannel(context: Context, nm: NotificationManager) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val id = NotificationSettings.callsChannelId()
        if (nm.getNotificationChannel(id) != null) return
        val channel = NotificationChannel(id, "Incoming calls", NotificationManager.IMPORTANCE_HIGH).apply {
            description = "Incoming video call alerts"
            enableVibration(true)
            vibrationPattern = longArrayOf(0, 1000, 800, 1000, 800, 1000)
            setSound(
                // The choice in Settings → Calls → Ringtone (null = Silent).
                CallSettings.ringtoneUri(context),
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .setLegacyStreamType(android.media.AudioManager.STREAM_RING)
                    .build()
            )
            // No setBypassDnd: Do Not Disturb decides, unless the user lets
            // this channel through themselves in the system settings.
        }
        nm.createNotificationChannel(channel)
    }

    /** Re-apply channel-governed settings (sound/vibration/importance/badge/
     *  ringtone) by recreating the Messages + Calls channels under a fresh
     *  versioned id — the only way Android lets an in-app toggle take effect. */
    fun rebuildChannels(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val oldMsg = NotificationSettings.messagesChannelId()
        val oldCall = NotificationSettings.callsChannelId()
        NotificationSettings.bumpChannelVersion()
        createMessagesChannel(context, nm)
        createCallsChannel(context, nm)
        runCatching { nm.deleteNotificationChannel(oldMsg) }
        runCatching { nm.deleteNotificationChannel(oldCall) }
    }

    // ── Message notifications ────────────────────────────────────────────
    // One notification per conversation, styled as a conversation: sender on
    // the left, the last few messages in order, your own replies inline. That
    // is MessagingStyle, and it is what makes a notification read like a
    // messenger instead of like an alert.
    //
    // The thread is held in memory only. If the process is killed the history
    // starts fresh from the next incoming message, which is the right trade:
    // persisting message text to disk purely to decorate a notification would
    // put plaintext somewhere the chat itself is careful never to put it.

    private data class ThreadLine(
        val text: String,
        val at: Long,
        val fromMe: Boolean,
        /** A reply we have accepted but not yet confirmed on the wire. */
        val pending: Boolean = false,
        val failed: Boolean = false
    )

    private const val THREAD_MAX = 8
    private val threads = java.util.concurrent.ConcurrentHashMap<String, MutableList<ThreadLine>>()

    private fun threadOf(sender: String) =
        threads.getOrPut(sender.lowercase()) { java.util.Collections.synchronizedList(mutableListOf()) }

    private fun addLine(sender: String, line: ThreadLine) {
        val t = threadOf(sender)
        synchronized(t) {
            t.add(line)
            while (t.size > THREAD_MAX) t.removeAt(0)
        }
    }

    /** Drop a conversation's notification and its history (Mark as read, or opened). */
    fun clearConversation(context: Context, sender: String) {
        threads.remove(sender.lowercase())
        runCatching {
            androidx.core.app.NotificationManagerCompat.from(context).cancel(NOTIF_TAG_MSG, sender.hashCode())
        }
    }

    /** Show a reply in the thread the instant it is typed, before the send lands. */
    fun appendOutgoing(context: Context, sender: String, text: String, pending: Boolean) {
        addLine(sender, ThreadLine(text, System.currentTimeMillis(), fromMe = true, pending = pending))
        runCatching { rebuildConversation(context, sender, alerting = false) }
    }

    /** Mark the reply we optimistically showed as delivered — or as failed. */
    fun settleOutgoing(context: Context, sender: String, text: String, ok: Boolean) {
        val t = threadOf(sender)
        synchronized(t) {
            val idx = t.indexOfLast { it.fromMe && it.text == text && it.pending }
            if (idx >= 0) t[idx] = t[idx].copy(pending = false, failed = !ok)
        }
        runCatching { rebuildConversation(context, sender, alerting = false) }
    }

    /**
     * Show (or extend) the conversation notification for [sender].
     *
     * Tapping it opens MainActivity; the shade offers Reply and Mark as read.
     */
    fun postMessage(context: Context, sender: String, body: String) {
        // If the app is foregrounded, the user is already looking — don't duplicate-ring.
        // Every gate says WHY it dropped the notification. A message that
        // silently never appears is the hardest bug in a messenger to report
        // and the easiest to misread as "push is broken".
        if (isAppInForeground(context)) { DebugState.log("Notif", "skip: app in foreground"); return }
        if (!NotificationSettings.on(context, "Allow Notifications")) { DebugState.log("Notif", "skip: Allow Notifications off"); return }
        if (!NotificationSettings.on(context, "Message notifications")) { DebugState.log("Notif", "skip: Message notifications off"); return }
        if (NotificationSettings.inQuietHours(context)) { DebugState.log("Notif", "skip: quiet hours"); return }
        // Per-chat mute. The server also stops pushing once it knows, but this
        // makes the mute bite immediately and covers locally-raised alerts.
        if (MuteStore.isMuted(context, sender)) { DebugState.log("Notif", "skip: $sender is muted"); return }
        runCatching { ensureChannels(context) }

        addLine(sender, ThreadLine(body, System.currentTimeMillis(), fromMe = false))
        rebuildConversation(context, sender, alerting = true)
    }

    private fun rebuildConversation(context: Context, sender: String, alerting: Boolean) {
        val lines = threadOf(sender).let { synchronized(it) { it.toList() } }
        if (lines.isEmpty()) return

        // Show Previews → hide message text but keep the conversation shape.
        val redact = NotificationSettings.redactBody()

        val me = androidx.core.app.Person.Builder()
            .setName(context.getString(R.string.notif_you))
            .setKey("me")
            .build()
        val them = androidx.core.app.Person.Builder()
            .setName(sender)
            .setKey(sender.lowercase())
            .build()

        val style = NotificationCompat.MessagingStyle(me)
            .setConversationTitle(null)     // 1:1 — the title would just repeat the name
            .setGroupConversation(false)
        for (l in lines) {
            val shown = when {
                redact && !l.fromMe -> context.getString(R.string.notif_new_message)
                l.failed -> context.getString(R.string.notif_reply_failed, l.text)
                l.pending -> context.getString(R.string.notif_reply_sending, l.text)
                else -> l.text
            }
            style.addMessage(shown, l.at, if (l.fromMe) me else them)
        }

        val openIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(EXTRA_OPEN_CHAT, sender)
        }
        val contentPi = PendingIntent.getActivity(
            context, sender.hashCode(), openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        // MUTABLE, and it has to be: RemoteInput works by writing the typed text
        // into this very intent. An immutable one silently yields no results.
        val replyPi = PendingIntent.getBroadcast(
            context, sender.hashCode(),
            Intent(context, MessageReplyReceiver::class.java).apply {
                action = MessageReplyReceiver.ACTION_REPLY
                putExtra(MessageReplyReceiver.EXTRA_SENDER, sender)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
        )
        val replyAction = NotificationCompat.Action.Builder(
            R.drawable.newapplogo, context.getString(R.string.notif_reply), replyPi
        )
            .addRemoteInput(
                androidx.core.app.RemoteInput.Builder(MessageReplyReceiver.KEY_REPLY_TEXT)
                    .setLabel(context.getString(R.string.notif_reply))
                    .build()
            )
            .setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_REPLY)
            .setShowsUserInterface(false)
            .setAllowGeneratedReplies(true)
            .build()

        val readPi = PendingIntent.getBroadcast(
            context, sender.hashCode() + 1,
            Intent(context, MessageReplyReceiver::class.java).apply {
                action = MessageReplyReceiver.ACTION_MARK_READ
                putExtra(MessageReplyReceiver.EXTRA_SENDER, sender)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val readAction = NotificationCompat.Action.Builder(
            R.drawable.newapplogo, context.getString(R.string.notif_mark_read), readPi
        )
            .setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_MARK_AS_READ)
            .setShowsUserInterface(false)
            .build()

        val notif = NotificationCompat.Builder(context, NotificationSettings.messagesChannelId())
            .setSmallIcon(R.drawable.newapplogo)
            .setStyle(style)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setAutoCancel(true)
            .setVisibility(NotificationSettings.lockscreenVisibility(context))
            .setContentIntent(contentPi)
            .addAction(replyAction)
            .addAction(readAction)
            // Group per conversation so several chats stack instead of one
            // notification flickering between senders.
            .setGroup(GROUP_MESSAGES)
            // Only the incoming message may buzz. Re-rendering after our own
            // reply must be silent, or replying to yourself rings the phone.
            .setOnlyAlertOnce(true)
            .apply { if (!alerting) setSilent(true) }
            .build()

        notify(context, NOTIF_TAG_MSG, sender.hashCode(), notif)
        postGroupSummary(context)
    }

    /**
     * The summary Android shows above a bundle. Without one, grouped
     * notifications on older versions collapse into a blank row.
     */
    private fun postGroupSummary(context: Context) {
        if (threads.size < 2) return
        val summary = NotificationCompat.Builder(context, NotificationSettings.messagesChannelId())
            .setSmallIcon(R.drawable.newapplogo)
            .setStyle(NotificationCompat.InboxStyle().setSummaryText(
                context.getString(R.string.notif_summary, threads.size)
            ))
            .setGroup(GROUP_MESSAGES)
            .setGroupSummary(true)
            .setAutoCancel(true)
            .setSilent(true)
            .setContentIntent(
                PendingIntent.getActivity(
                    context, 0,
                    Intent(context, MainActivity::class.java).apply { flags = Intent.FLAG_ACTIVITY_SINGLE_TOP },
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
            )
            .build()
        notify(context, NOTIF_TAG_MSG, GROUP_SUMMARY_ID, summary)
    }

    /**
     * Security alert: another of the account's devices opened Alline Chat.
     * Unlike message notifications this is NOT suppressed when the app is in the
     * foreground — the whole point is to know an OTHER device was opened, even
     * while you're using this one. Gating (enabled / schedule / silence) lives
     * in [DeviceAlerts.shouldNotify], which the caller checks first.
     */
    fun postDeviceOpened(
        context: Context,
        label: String,
        platform: String,
        deviceId: String = "",
        location: String = "",
        isMain: Boolean = false
    ) {
        if (!NotificationSettings.on(context, "Allow Notifications")) return
        runCatching { ensureChannels(context) }
        val where = listOf(label, location).filter { it.isNotBlank() }.joinToString(" · ").ifBlank {
            platform.ifBlank { "another device" }
        }
        // Tapping opens the app straight into the render-alert / block sheet.
        val openIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra("render_alert", true)
            putExtra("ra_deviceId", deviceId)
            putExtra("ra_label", label)
            putExtra("ra_location", location)
            putExtra("ra_isMain", isMain)
        }
        val pi = PendingIntent.getActivity(
            context, NOTIF_ID_DEVICE_OPEN, openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val body = "Alline Chat is being rendered on $where right now. Tap to block the screen."
        val notif = NotificationCompat.Builder(context, CHANNEL_SECURITY)
            .setSmallIcon(R.drawable.newapplogo)
            .setContentTitle("Alline opened elsewhere")
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setAutoCancel(true)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setContentIntent(pi)
            .build()
        // Fixed id + tag: a later open replaces the previous alert instead of
        // stacking up in the tray.
        notify(context, NOTIF_TAG_DEVOPEN, NOTIF_ID_DEVICE_OPEN, notif)
    }

    /**
     * Group countdown event reminder. Title is the event name; body matches the
     * in-app alert wording. Suppressed while the app is foregrounded — the
     * in-app popup covers that case.
     */
    fun postEvent(context: Context, eventTitle: String, group: String) {
        if (isAppInForeground(context)) return
        if (!NotificationSettings.on(context, "Allow Notifications")) return
        if (NotificationSettings.inQuietHours(context)) return
        val openIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val pi = PendingIntent.getActivity(
            context, ("evt:$eventTitle:$group").hashCode(), openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        runCatching { ensureChannels(context) }
        val body = "It's time for $eventTitle\nYou are receiving this alert because you are in $group group."
        val notif = NotificationCompat.Builder(context, NotificationSettings.messagesChannelId())
            .setSmallIcon(R.drawable.newapplogo)
            .setContentTitle(eventTitle)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setAutoCancel(true)
            .setContentIntent(pi)
            .build()
        notify(context, NOTIF_TAG_MSG, ("evt:$eventTitle:$group").hashCode(), notif)
    }

    /** The alarm channel. Silent itself: the service plays the tone on the ALARM stream. */
    fun ensureAlarmChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (nm.getNotificationChannel(CHANNEL_EVENT_ALARM) != null) return
        nm.createNotificationChannel(NotificationChannel(CHANNEL_EVENT_ALARM, "Event alarms", NotificationManager.IMPORTANCE_HIGH).apply {
            description = "Alarms you set for group events"
            setSound(null, null)
            enableVibration(false) // the service vibrates on the alarm usage
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            setBypassDnd(true)
        })
    }

    private fun eventPendingIntent(context: Context, chatId: String, eventId: String, salt: String): PendingIntent =
        PendingIntent.getActivity(
            context, ("$salt:$chatId:$eventId").hashCode(),
            EventAlarms.openEventIntent(context, chatId, eventId),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

    /**
     * A group-event notice from the server: created / updated / cancelled, or a
     * reminder ("Rooftop dinner starts in 1 hour"). Title = the group, body =
     * the server's line as-is; tapping opens the event itself. One slot per
     * event, so a newer reminder replaces an older one instead of stacking.
     */
    fun postEventNotice(context: Context, group: String, text: String, chatId: String, eventId: String, kind: String, offset: String?) {
        if (!NotificationSettings.on(context, "Allow Notifications")) return
        if (NotificationSettings.inQuietHours(context)) return
        // Edits are the least urgent; don't interrupt someone already in the app.
        if (kind == "updated" && isAppInForeground(context)) return
        runCatching { ensureChannels(context) }
        val starting = kind == "reminder" && offset == "0"
        val builder = NotificationCompat.Builder(context, NotificationSettings.messagesChannelId())
            .setSmallIcon(R.drawable.newapplogo)
            .setContentTitle(group.ifBlank { "Event" })
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setPriority(if (kind == "reminder" || kind == "cancelled") NotificationCompat.PRIORITY_HIGH else NotificationCompat.PRIORITY_DEFAULT)
            .setCategory(if (kind == "reminder") NotificationCompat.CATEGORY_REMINDER else NotificationCompat.CATEGORY_EVENT)
            .setAutoCancel(true)
            .setOnlyAlertOnce(false)
            .setTimeoutAfter(if (starting) 3 * 60 * 60_000L else 0L)
        if (chatId.isNotBlank() && eventId.isNotBlank()) {
            val pi = eventPendingIntent(context, chatId, eventId, "notice")
            builder.setContentIntent(pi).addAction(0, "Open event", pi)
        } else {
            builder.setContentIntent(PendingIntent.getActivity(context, 0,
                Intent(context, MainActivity::class.java).apply { flags = Intent.FLAG_ACTIVITY_SINGLE_TOP },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
        }
        notify(context, NOTIF_TAG_EVENT, (eventId.ifBlank { text }).hashCode(), builder.build())
    }

    /** An alarm rang for two minutes with nobody answering. */
    fun postMissedAlarm(context: Context, a: EventAlarms.Local) {
        runCatching { ensureChannels(context) }
        val notif = NotificationCompat.Builder(context, NotificationSettings.messagesChannelId())
            .setSmallIcon(R.drawable.newapplogo)
            .setContentTitle("Missed alarm: " + a.title.ifBlank { "Event" })
            .setContentText(EventAlarms.whenLine(a))
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(eventPendingIntent(context, a.chatId, a.eventId, "missed"))
            .build()
        notify(context, NOTIF_TAG_EVENT, ("missed:" + a.eventId).hashCode(), notif)
    }

    /** If the ringing service can't start, the alarm still has to reach the person. */
    fun postAlarmFallback(context: Context, a: EventAlarms.Local) {
        ensureAlarmChannel(context)
        val notif = NotificationCompat.Builder(context, CHANNEL_EVENT_ALARM)
            .setSmallIcon(R.drawable.newapplogo)
            .setContentTitle("⏰ " + a.title.ifBlank { "Event alarm" })
            .setContentText(EventAlarms.whenLine(a))
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setSilent(false)
            .setDefaults(NotificationCompat.DEFAULT_ALL)
            .setAutoCancel(true)
            .setContentIntent(eventPendingIntent(context, a.chatId, a.eventId, "alarm"))
            .build()
        notify(context, NOTIF_TAG_EVENT, ("alarm:" + a.eventId).hashCode(), notif)
    }

    /**
     * A plain one-line notice: "[title]: [body]" — join requests, approvals,
     * secret-chat requests. Same gates as [postEvent].
     */
    fun postNotice(context: Context, title: String, body: String) {
        if (isAppInForeground(context)) return
        if (!NotificationSettings.on(context, "Allow Notifications")) return
        if (NotificationSettings.inQuietHours(context)) return
        val openIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val id = ("notice:$title:$body").hashCode()
        val pi = PendingIntent.getActivity(
            context, id, openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        runCatching { ensureChannels(context) }
        val notif = NotificationCompat.Builder(context, NotificationSettings.messagesChannelId())
            .setSmallIcon(R.drawable.newapplogo)
            .setContentTitle(title)
            .setContentText(body)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_SOCIAL)
            .setAutoCancel(true)
            .setContentIntent(pi)
            .build()
        notify(context, NOTIF_TAG_MSG, id, notif)
    }

    /** Posted when an incoming call ends before it's answered (gated by the
     *  "Missed call alerts" setting). */
    fun postMissedCall(context: Context, sender: String) {
        if (!NotificationSettings.on(context, "Allow Notifications")) return
        if (!NotificationSettings.on(context, "Missed call alerts")) return
        runCatching { ensureChannels(context) }
        val openIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val pi = PendingIntent.getActivity(
            context, ("missed:$sender").hashCode(), openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notif = NotificationCompat.Builder(context, NotificationSettings.messagesChannelId())
            .setSmallIcon(R.drawable.newapplogo)
            .setContentTitle("Missed call")
            .setContentText("from $sender")
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_MISSED_CALL)
            .setAutoCancel(true)
            .setVisibility(NotificationSettings.lockscreenVisibility(context))
            .setContentIntent(pi)
            .build()
        notify(context, NOTIF_TAG_MSG, ("missed:$sender").hashCode(), notif)
    }

    /**
     * Show the incoming-call notification with a full-screen intent so the CallScreen
     * appears over the lock screen if needed. On Android 12+ we use Notification.CallStyle
     * which the system renders as a high-priority call card with named Answer/Decline
     * buttons — same chrome a phone call gets. Older Android falls back to manual
     * inline-action buttons.
     */
    /**
     * May this app take over the screen for an incoming call?
     *
     * Since Android 14 USE_FULL_SCREEN_INTENT is no longer granted just by
     * declaring it: the system reserves automatic approval for the default
     * phone and alarm apps, and everyone else starts at "denied". A denied
     * full-screen intent does not error — the notification is quietly demoted
     * to a heads-up banner, so a locked phone shows a card instead of ringing,
     * which looks exactly like a bug in the app.
     *
     * Below API 34 there is nothing to check; the permission in the manifest
     * was enough.
     */
    fun canUseFullScreenIntent(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < 34) return true
        return runCatching {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE)
                as? android.app.NotificationManager
            nm?.canUseFullScreenIntent() ?: false
        }.getOrDefault(false)
    }

    /** The system screen where the user can allow it. Null if unavailable. */
    fun fullScreenIntentSettings(context: Context): Intent? {
        if (Build.VERSION.SDK_INT < 34) return null
        return runCatching {
            Intent(
                android.provider.Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT,
                android.net.Uri.parse("package:" + context.packageName)
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }.getOrNull()
    }

    /** No call rings longer than this, on any path. */
    const val RING_TIMEOUT_MS = 60_000L

    /**
     * True while a call notification is up and ringing. It rings itself
     * (insistent, the channel's ringtone), so Android applies Do Not Disturb
     * and the ringer exactly as for any call app, app exceptions included; the
     * ringing screen then stays quiet instead of ringing a second time.
     */
    @Volatile var callNotificationUp = false

    /**
     * Which ring is up ("dm:alice" / "g:<chatId>"). The same ring reaches us
     * twice, from the live socket and from the push, a moment apart; posting
     * it again cut its ringtone off after a third of a second (Samsung), so a
     * ring that is already up is left alone.
     */
    @Volatile private var ringKey: String? = null
    private fun alreadyRinging(key: String) = callNotificationUp && ringKey == key

    /** Loop the channel's ringtone until the notification goes (FLAG_INSISTENT). */
    private fun ringing(n: android.app.Notification): android.app.Notification =
        n.apply { flags = flags or android.app.Notification.FLAG_INSISTENT }

    fun postIncomingCall(context: Context, sender: String, kind: String = "video") {
        if (isAppInForeground(context)) return
        if (alreadyRinging("dm:" + sender.lowercase())) return
        if (!NotificationSettings.on(context, "Allow Notifications")) return
        if (!NotificationSettings.on(context, "Call notifications")) return
        runCatching { ensureChannels(context) }

        // TWO different intents, and the difference is a security boundary.
        //
        // A full-screen intent is launched BY THE SYSTEM, with no user
        // interaction, whenever the device is locked — that is how a call
        // notification takes over the lock screen. So whatever it carries
        // happens on its own.
        //
        // It used to carry ACTION_ACCEPT, and the body tap used the same
        // PendingIntent. The result: calling a locked phone answered it
        // automatically and opened the microphone without the owner touching
        // anything, or knowing. Only the Answer BUTTON may accept.
        //
        // EXTRA_KIND lets a cold-start know whether to bring up audio or video
        // (the incoming_call socket event never reaches a killed activity).
        fun callIntent(action: String) = Intent(context, MainActivity::class.java).apply {
            putExtra(CallActionReceiver.EXTRA_CALL_ACTION, action)
            putExtra(CallActionReceiver.EXTRA_PEER, sender)
            putExtra(CallActionReceiver.EXTRA_KIND, kind)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        // Shows the ringing screen. Safe for the system to fire unattended.
        val showPi = PendingIntent.getActivity(
            context, NOTIF_ID_CALL, callIntent(CallActionReceiver.ACTION_SHOW_INCOMING),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        // Answers. Reachable ONLY by pressing Answer.
        val acceptPi = PendingIntent.getActivity(
            context, NOTIF_ID_CALL + 1, callIntent(CallActionReceiver.ACTION_ACCEPT),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val declinePi = PendingIntent.getBroadcast(
            context,
            NOTIF_ID_CALL + 2,
            Intent(context, CallActionReceiver::class.java).apply {
                action = CallActionReceiver.ACTION_DECLINE
                putExtra(CallActionReceiver.EXTRA_PEER, sender)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val builder = NotificationCompat.Builder(context, NotificationSettings.callsChannelId())
            .setSmallIcon(R.drawable.newapplogo)
            .setContentTitle("$sender is calling…")
            .setContentText(if (kind == "audio") "Incoming voice call" else "Incoming video call")
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setOngoing(true)
            .setAutoCancel(false)
            .setContentIntent(showPi)
            .setFullScreenIntent(showPi, true)
            // If nothing else ends it, the ring is over after a minute.
            .setTimeoutAfter(RING_TIMEOUT_MS)

        // Some Android builds (notably MIUI/HyperOS) throw if CallStyle is paired with a
        // setFullScreenIntent — guard both paths in a runCatching so a notification post
        // can't crash the receiver/service.
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val person = androidx.core.app.Person.Builder()
                    .setName(sender)
                    .setImportant(true)
                    .build()
                builder.setStyle(
                    NotificationCompat.CallStyle.forIncomingCall(person, declinePi, acceptPi)
                )
            } else {
                builder
                    .addAction(0, "Decline", declinePi)
                    .addAction(0, "Answer", acceptPi)
            }
        }

        runCatching {
            notify(context, null, NOTIF_ID_CALL, ringing(builder.build()))
            callNotificationUp = true
            ringKey = "dm:" + sender.lowercase()
        }
    }

    /**
     * A group call ringing: the same full-screen call notification as a 1:1,
     * opening the group's ringing screen. Join is the only thing that joins.
     */
    fun postIncomingGroupCall(context: Context, chatId: String, title: String, from: String, kind: String) {
        if (isAppInForeground(context)) return
        if (alreadyRinging("g:$chatId")) return
        if (!NotificationSettings.on(context, "Allow Notifications")) return
        if (!NotificationSettings.on(context, "Call notifications")) return
        runCatching { ensureChannels(context) }
        fun open(action: String) = Intent(context, MainActivity::class.java).apply {
            putExtra(CallActionReceiver.EXTRA_CALL_ACTION, action)
            putExtra(CallActionReceiver.EXTRA_PEER, from)
            putExtra(CallActionReceiver.EXTRA_KIND, kind)
            putExtra(CallActionReceiver.EXTRA_CHAT_ID, chatId)
            putExtra(CallActionReceiver.EXTRA_TITLE, title)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val showPi = PendingIntent.getActivity(context, NOTIF_ID_CALL + 10,
            open(CallActionReceiver.ACTION_SHOW_GROUP_INCOMING), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val joinPi = PendingIntent.getActivity(context, NOTIF_ID_CALL + 11,
            open(CallActionReceiver.ACTION_GROUP_JOIN), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val declinePi = PendingIntent.getBroadcast(context, NOTIF_ID_CALL + 12,
            Intent(context, CallActionReceiver::class.java).apply {
                action = CallActionReceiver.ACTION_GROUP_DECLINE
                putExtra(CallActionReceiver.EXTRA_CHAT_ID, chatId)
            }, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val who = ProfileCache.name(from) ?: from
        val builder = NotificationCompat.Builder(context, NotificationSettings.callsChannelId())
            .setSmallIcon(R.drawable.newapplogo)
            .setContentTitle(title)
            .setContentText("$who is calling · " + if (kind == "audio") "Group voice call" else "Group video call")
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setOngoing(true)
            .setAutoCancel(false)
            .setContentIntent(showPi)
            .setFullScreenIntent(showPi, true)
            .setTimeoutAfter(RING_TIMEOUT_MS)
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val person = androidx.core.app.Person.Builder().setName(title).setImportant(true).build()
                builder.setStyle(NotificationCompat.CallStyle.forIncomingCall(person, declinePi, joinPi))
            } else {
                builder.addAction(0, "Decline", declinePi).addAction(0, "Join", joinPi)
            }
        }
        runCatching {
            notify(context, null, NOTIF_ID_CALL, ringing(builder.build()))
            callNotificationUp = true
            ringKey = "g:$chatId"
        }
    }

    fun cancelCall(context: Context) {
        callNotificationUp = false
        ringKey = null
        runCatching {
            androidx.core.app.NotificationManagerCompat.from(context).cancel(NOTIF_ID_CALL)
        }
    }

    fun cancelOngoingCall(context: Context) {
        runCatching {
            androidx.core.app.NotificationManagerCompat.from(context).cancel(NOTIF_ID_ONGOING_CALL)
        }
    }

    /**
     * Build the ongoing-call notification that the CallForegroundService uses to stay
     * foreground. Includes a Hang Up action so the user can end the call from the system
     * tray / lock screen without re-opening the app.
     */
    fun buildOngoingCallNotification(context: Context, peer: String): Notification {
        val openIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPi = PendingIntent.getActivity(
            context, NOTIF_ID_ONGOING_CALL, openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val hangUpPi = PendingIntent.getBroadcast(
            context,
            NOTIF_ID_ONGOING_CALL + 1,
            Intent(context, CallActionReceiver::class.java).apply {
                action = CallActionReceiver.ACTION_HANGUP
                putExtra(CallActionReceiver.EXTRA_PEER, peer)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val builder = NotificationCompat.Builder(context, CHANNEL_ONGOING_CALL)
            .setSmallIcon(R.drawable.newapplogo)
            .setContentTitle("Ongoing call with $peer")
            .setContentText("Tap to return")
            .setOngoing(true)
            .setAutoCancel(false)
            .setUsesChronometer(true)
            .setShowWhen(true)
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setContentIntent(openPi)

        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val person = androidx.core.app.Person.Builder()
                    .setName(peer)
                    .setImportant(true)
                    .build()
                builder.setStyle(
                    NotificationCompat.CallStyle.forOngoingCall(person, hangUpPi)
                )
            } else {
                builder.addAction(0, "Hang up", hangUpPi)
            }
        }
        return builder.build()
    }

    private fun notify(context: Context, tag: String?, id: Int, notification: Notification) {
        // Android 13+ requires POST_NOTIFICATIONS runtime permission. If denied, silently no-op.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                android.Manifest.permission.POST_NOTIFICATIONS
            ) == android.content.pm.PackageManager.PERMISSION_GRANTED
            if (!granted) return
        }
        runCatching {
            androidx.core.app.NotificationManagerCompat.from(context).notify(tag, id, notification)
            // Counted for Battery → App battery usage. Every alert costs a
            // screen wake, so the count is a genuine signal there.
            BatterySettings.ensureInit(context)
            BatterySettings.noteAlert()
        }
    }

    /**
     * Is the user actually looking at the app?
     *
     * The point of this check is "do not post a notification for something the
     * user can already see". The process lifecycle alone cannot answer that: an
     * app that was open a moment ago is still STARTED after the screen locks,
     * and it reported foreground while the phone sat face-down in a pocket.
     *
     * That is why a locked phone showed nothing for an incoming call. The
     * notification — and with it the full-screen intent that puts the ringing
     * screen over the keyguard — was skipped as redundant, while the in-app UI
     * it deferred to was rendering behind a lock screen nobody could see
     * through.
     *
     * A locked or dark screen therefore counts as NOT foreground, whatever the
     * lifecycle says.
     */
    /** In use and unlocked — when a ring belongs on screen rather than in a notification. */
    fun isAppInForeground(context: Context): Boolean {
        runCatching {
            val km = context.getSystemService(Context.KEYGUARD_SERVICE)
                as? android.app.KeyguardManager
            if (km?.isKeyguardLocked == true) return false
            val pm = context.getSystemService(Context.POWER_SERVICE) as? android.os.PowerManager
            if (pm?.isInteractive == false) return false
        }
        val state = ProcessLifecycleOwner.get().lifecycle.currentState
        return state.isAtLeast(Lifecycle.State.STARTED)
    }
}
