package com.alline.chat

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import io.socket.client.Socket
import io.socket.emitter.Emitter
import org.json.JSONObject

/**
 * Foreground service that keeps the Socket.IO connection alive while the app is
 * backgrounded or even after the activity has been destroyed. As long as this service is
 * running, the OS won't kill the process, so:
 *
 * 1) The user shows as ONLINE on the server (calls reach them — no more "User is not online").
 * 2) Incoming `new_message` and `incoming_call` socket events still arrive and we can post
 *    system notifications, even when the app's UI isn't running.
 *
 * We post a low-importance ongoing notification ("Connected as @<user>") because Android
 * requires foreground services to show one. The channel is set to MIN importance so it
 * sits silently in the status bar without making sound.
 */
class MessagingService : Service() {

    companion object {
        private const val SERVICE_CHANNEL = "service"
        private const val NOTIF_ID_SERVICE = 1000
        const val EXTRA_USER_ID = "userId"
        const val EXTRA_USERNAME = "username"

        fun start(context: Context, userId: String, username: String) {
            // Battery → Background sync / Background calls. With both off there
            // is nothing for the service to do, so we don't hold the process
            // (or the ongoing notification) open at all.
            BatterySettings.ensureInit(context)
            if (!BatterySettings.serviceWanted) {
                stop(context)
                return
            }
            val intent = Intent(context, MessagingService::class.java).apply {
                putExtra(EXTRA_USER_ID, userId)
                putExtra(EXTRA_USERNAME, username)
            }
            androidx.core.content.ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, MessagingService::class.java))
        }
    }

    private var socket: Socket? = null
    private var listenersAttached = false

    private var newMessageListener: Emitter.Listener? = null
    private var incomingCallListener: Emitter.Listener? = null
    private var groupRingListener: Emitter.Listener? = null
    private var callAcceptedListener: Emitter.Listener? = null
    private var callRejectedListener: Emitter.Listener? = null
    private var callEndedListener: Emitter.Listener? = null
    private var deviceActivityListener: Emitter.Listener? = null
    private var deviceBlockedListener: Emitter.Listener? = null
    private var deviceUnblockedListener: Emitter.Listener? = null

    private var currentUsername: String = ""
    // When this run of the service began, so Battery → Background usage can
    // report time actually spent holding the connection open.
    private var runningSince = 0L
    // Sender of an incoming call we haven't answered yet — used to post a
    // "Missed call" notification if the caller hangs up first.
    private var pendingCallFrom: String? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        // Hydrate notification prefs (channel version, sound, alert style) so
        // channels build correctly even when the service starts without the UI.
        NotificationSettings.init(this)
        // Battery prefs too — the service may well be the first thing running
        // after a system restart, before MainActivity has initialised anything.
        BatterySettings.ensureInit(this)
        Notifications.ensureChannels(this)
        ensureServiceChannel()
        // Must call startForeground from onCreate or onStartCommand within ~5s of starting.
        startInForeground("Connecting…")
        runningSince = System.currentTimeMillis()
        DebugState.log("Service", "onCreate")
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val userId = intent?.getStringExtra(EXTRA_USER_ID) ?: ""
        val username = intent?.getStringExtra(EXTRA_USERNAME) ?: ""
        DebugState.log("Service", "onStartCommand user=$username")

        if (username.isBlank() || userId.isBlank()) {
            // Nothing to do — typical on a system-restart where extras are missing.
            // Just stop; MainActivity will start us again with extras when the user logs in.
            stopSelf(startId)
            return START_NOT_STICKY
        }

        currentUsername = username
        // Use NetworkModule's cached socket, or build one if it doesn't exist yet (e.g. the
        // service was started before the activity ever called getSocket).
        val s = NetworkModule.getSocket(userId, username)
        if (s == null) {
            DebugState.log("Service", "no token — stopping")
            stopSelf(startId)
            return START_NOT_STICKY
        }
        socket = s
        if (!s.connected()) s.connect()

        attachListeners(s)
        scheduleHealthTicks()
        // Replace the placeholder notification with the real "Connected as @user" one.
        startInForeground("Connected as @$username")
        // START_STICKY so Android restarts us if the system kills our process.
        return START_STICKY
    }

    override fun onDestroy() {
        DebugState.log("Service", "onDestroy")
        stopHealthTicks()
        if (runningSince > 0L) {
            BatterySettings.addBackground(System.currentTimeMillis() - runningSince)
            runningSince = 0L
        }
        detachListeners()
        super.onDestroy()
    }

    // ─── Connection-health tick (Battery → Sync frequency) ──────────────────
    // A dropped-but-not-closed socket is invisible: the client believes it is
    // connected while the server has long since forgotten us, and messages
    // simply stop arriving. This periodic check is what makes that recoverable
    // — and the interval is exactly what the Sync frequency slider sets, with
    // Battery saver doubling it.
    private val healthHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private var healthTick: Runnable? = null

    private fun scheduleHealthTicks() {
        stopHealthTicks()
        val r = object : Runnable {
            override fun run() {
                val s = socket
                if (s != null && !s.connected()) {
                    DebugState.log("Service", "health tick — socket dead, reconnecting")
                    runCatching { s.connect() }
                }
                BatterySettings.noteSyncTick()
                // Re-read the interval each time so moving the slider takes
                // effect on the next tick instead of after a restart.
                healthHandler.postDelayed(this, BatterySettings.syncIntervalMs)
            }
        }
        healthTick = r
        healthHandler.postDelayed(r, BatterySettings.syncIntervalMs)
    }

    private fun stopHealthTicks() {
        healthTick?.let { healthHandler.removeCallbacks(it) }
        healthTick = null
    }

    private fun attachListeners(s: Socket) {
        if (listenersAttached) return
        listenersAttached = true

        newMessageListener = Emitter.Listener { args ->
            // Battery → Background sync off: stay connected for calls, but
            // don't wake the screen for messages while backgrounded.
            if (!BatterySettings.backgroundSync) return@Listener
            val data = args.firstOrNull() as? JSONObject ?: return@Listener
            val sender = data.optString("sender", "")
            val recipient = data.optString("recipient", "")
            val text = data.optString("text", "")
            // Only when *we* are the recipient. Server echoes our own outgoing messages
            // to us too (multi-device sync) — skip those.
            if (recipient.lowercase() != currentUsername.lowercase()) return@Listener
            if (sender.lowercase() == currentUsername.lowercase()) return@Listener
            if (text.isBlank()) return@Listener
            // Skip system call records (the call notification already covers
            // calls). The server tags these with a `callEvent` field.
            if (data.optJSONObject("callEvent") != null) return@Listener
            DebugState.log("Service", "notify msg from=$sender")
            Notifications.postMessage(this, sender, MessageDisplay.preview(text))
        }

        incomingCallListener = Emitter.Listener { args ->
            // Battery → Background calls off: no ring when the app is closed.
            if (!BatterySettings.backgroundCalls) return@Listener
            val data = args.firstOrNull() as? JSONObject ?: return@Listener
            val sender = data.optString("sender", "Unknown")
            val recipient = data.optString("recipient", "")
            val kind = data.optString("kind", "video")
            if (recipient.lowercase() != currentUsername.lowercase()) return@Listener
            DebugState.log("Service", "notify call from=$sender")
            pendingCallFrom = sender
            Notifications.postIncomingCall(this, sender, kind)
        }

        // A group call ringing while the app is in the background: the same
        // full-screen call notification (posting checks the foreground itself).
        groupRingListener = Emitter.Listener { args ->
            if (!BatterySettings.backgroundCalls) return@Listener
            val d = args.firstOrNull() as? JSONObject ?: return@Listener
            val chatId = d.optString("chatId")
            if (chatId.isBlank() || GroupCalls.busy) return@Listener
            Notifications.postIncomingGroupCall(this, chatId, d.optString("groupName", "Group"), d.optString("from"), d.optString("kind", "video"))
        }

        callAcceptedListener = Emitter.Listener {
            DebugState.log("Service", "call_accepted — cancel notif")
            pendingCallFrom = null   // answered → not missed
            Notifications.cancelCall(this)
        }
        callRejectedListener = Emitter.Listener {
            DebugState.log("Service", "call_rejected — cancel notif")
            pendingCallFrom = null   // we declined → not missed
            Notifications.cancelCall(this)
        }
        callEndedListener = Emitter.Listener {
            DebugState.log("Service", "call_ended — cancel notif")
            Notifications.cancelCall(this)
            // Caller hung up before we answered → missed call.
            val missed = pendingCallFrom
            pendingCallFrom = null
            if (missed != null) Notifications.postMissedCall(this, missed)
        }

        deviceActivityListener = Emitter.Listener { args ->
            val data = args.firstOrNull() as? JSONObject ?: return@Listener
            // Privacy → "Notify my devices when opened". The server only relays
            // this to the account's OTHER devices, so anything we receive is a
            // genuine "opened elsewhere" event. Gating (enabled / schedule /
            // silence) is decided here so it works even in the background.
            if (!DeviceAlerts.shouldNotify(this)) return@Listener
            DebugState.log("Service", "device opened elsewhere")
            Notifications.postDeviceOpened(
                this,
                data.optString("label", ""),
                data.optString("platform", ""),
                deviceId = data.optString("deviceId", ""),
                location = data.optString("location", ""),
                isMain = data.optBoolean("isMain", false)
            )
        }

        // Remote screen-block: persist immediately (even in the background) so
        // the block overlay is already in effect when the app next foregrounds.
        deviceBlockedListener = Emitter.Listener { args ->
            val data = args.firstOrNull() as? JSONObject ?: return@Listener
            val until = data.optLong("until", 0L)
            if (until > System.currentTimeMillis()) {
                DeviceBlockState.init(applicationContext)
                DeviceBlockState.block(until, data.optString("byLabel", "another device"))
            }
        }
        deviceUnblockedListener = Emitter.Listener {
            DeviceBlockState.init(applicationContext)
            DeviceBlockState.unblock()
        }

        s.on("new_message", newMessageListener)
        s.on("incoming_call", incomingCallListener)
        s.on("sfu_call_incoming", groupRingListener)
        s.on("call_accepted", callAcceptedListener)
        s.on("call_rejected", callRejectedListener)
        s.on("call_ended", callEndedListener)
        s.on("device:activity", deviceActivityListener)
        s.on("device:blocked", deviceBlockedListener)
        s.on("device:unblocked", deviceUnblockedListener)
    }

    private fun detachListeners() {
        if (!listenersAttached) return
        val s = socket ?: return
        newMessageListener?.let { s.off("new_message", it) }
        incomingCallListener?.let { s.off("incoming_call", it) }
        groupRingListener?.let { s.off("sfu_call_incoming", it) }
        callAcceptedListener?.let { s.off("call_accepted", it) }
        callRejectedListener?.let { s.off("call_rejected", it) }
        callEndedListener?.let { s.off("call_ended", it) }
        deviceActivityListener?.let { s.off("device:activity", it) }
        deviceBlockedListener?.let { s.off("device:blocked", it) }
        deviceUnblockedListener?.let { s.off("device:unblocked", it) }
        listenersAttached = false
    }

    // ─── Persistent service notification (low importance, no sound) ─────────────────
    private fun ensureServiceChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (nm.getNotificationChannel(SERVICE_CHANNEL) != null) return
        nm.createNotificationChannel(
            NotificationChannel(
                SERVICE_CHANNEL,
                "Background connection",
                NotificationManager.IMPORTANCE_MIN
            ).apply {
                description = "Keeps Alline Chat connected so messages and calls reach you."
                setShowBadge(false)
                enableVibration(false)
                setSound(null, null)
            }
        )
    }

    private fun startInForeground(text: String) {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val pi = android.app.PendingIntent.getActivity(
            this, 0, openIntent,
            android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE
        )
        val notif: Notification = NotificationCompat.Builder(this, SERVICE_CHANNEL)
            .setSmallIcon(R.drawable.newapplogo)
            .setContentTitle("Alline Chat")
            .setContentText(text)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setContentIntent(pi)
            .setShowWhen(false)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            // Android 14+ requires a typed call.
            startForeground(
                NOTIF_ID_SERVICE,
                notif,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            startForeground(NOTIF_ID_SERVICE, notif)
        }
    }
}
