package com.alline.chat

import android.app.AlarmManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONArray
import org.json.JSONObject

/**
 * Event alarms that actually ring: the host's alarm for everyone taking part,
 * and each person's own times.
 *
 * The old version handed the time to the phone's Clock app (ACTION_SET_ALARM),
 * which only ever created a daily alarm at that hour, lost the event's name
 * and date, and needed a confirmation tap. This one is Alline's own:
 *
 *   • Stored per ACCOUNT on the server (set it on the web, the phone rings),
 *     mirrored here in prefs so it rings with no network.
 *   • Armed with AlarmManager.setAlarmClock — exact, fires through Doze, and
 *     shows the alarm icon in the status bar like any alarm clock.
 *   • Rings from a foreground service: the phone's alarm tone on the ALARM
 *     stream (so it follows the alarm volume, not the ringer), rising from
 *     quiet, with vibration, plus a full-screen screen over the lock screen.
 *   • Re-armed after a reboot, an app update, or a clock/timezone change.
 *
 * The server never pushes an alarm to a phone — the phone rings on its own.
 * When an event moves or is cancelled, the server sends a silent sync push
 * (kind "alarm_sync") and the alarms here are re-armed from the fresh list.
 */
object EventAlarms {
    /** Ready-made times on the alarm pages, in minutes before the start. */
    val PRESETS: List<Int> = listOf(0, 5, 15, 30, 60, 120, 1440)

    fun label(offset: Int?): String = when {
        offset == null -> "Off"
        offset == 0 -> "At start"
        offset % 1440 == 0 -> (offset / 1440).let { if (it == 1) "1 day before" else "$it days before" }
        offset % 60 == 0 -> (offset / 60).let { if (it == 1) "1 hour before" else "$it hours before" }
        offset > 60 -> "${offset / 60} h ${offset % 60} min before"
        else -> "$offset min before"
    }

    const val ACTION_RING = "com.alline.chat.action.EVENT_ALARM"
    /** Carries an alarm's key ("<eventId>@<offset>"); older alarms carried the bare event id. */
    const val EXTRA_EVENT_ID = "alline_alarm_event"
    private const val PREFS = "event_alarms_v1"
    private const val KEY = "alarms"
    private const val KEY_PLANS = "plans"
    /** Late by more than this (phone off, say) and the alarm is skipped, not rung late. */
    private const val MAX_LATE_MS = 10 * 60_000L

    /** Bumped on every change so Compose screens showing alarms recompose. */
    var version by mutableIntStateOf(0)
        private set

    data class Local(
        val eventId: String,
        val chatId: String,
        val offset: Int,
        val at: Long,
        val endAt: Long?,
        val title: String,
        val groupName: String,
        val appearance: String,
        val locationName: String,
        /** "shared" (the host's alarm) or "custom" (one of my own times). */
        val kind: String = "custom",
        val snoozeUntil: Long = 0L,
        /** "<at>:<offset>" once this exact alarm has rung and been dealt with. */
        val rangKey: String = ""
    ) {
        /** One event can ring several times; each time is its own alarm. */
        val key: String get() = "$eventId@$offset"
        val slot: String get() = "$at:$offset"
        fun fireAt(): Long = if (snoozeUntil > 0L) snoozeUntil else at - offset * 60_000L
    }

    // ── storage ─────────────────────────────────────────────────────────────

    @Synchronized
    fun all(context: Context): List<Local> {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                Local(
                    eventId = o.optString("eventId"),
                    chatId = o.optString("chatId"),
                    offset = o.optInt("offset"),
                    at = o.optLong("at"),
                    endAt = o.optLong("endAt", 0L).takeIf { it > 0L },
                    title = o.optString("title"),
                    groupName = o.optString("groupName"),
                    appearance = o.optString("appearance", "gradient"),
                    locationName = o.optString("locationName"),
                    kind = o.optString("kind", "custom"),
                    snoozeUntil = o.optLong("snoozeUntil", 0L),
                    rangKey = o.optString("rangKey", "")
                ).takeIf { it.eventId.isNotBlank() && it.at > 0L }
            }
        }.getOrDefault(emptyList())
    }

    @Synchronized
    private fun save(context: Context, list: List<Local>) {
        val arr = JSONArray()
        for (a in list) arr.put(JSONObject().apply {
            put("eventId", a.eventId); put("chatId", a.chatId); put("offset", a.offset)
            put("at", a.at); put("endAt", a.endAt ?: 0L); put("title", a.title)
            put("groupName", a.groupName); put("appearance", a.appearance)
            put("locationName", a.locationName); put("kind", a.kind)
            put("snoozeUntil", a.snoozeUntil); put("rangKey", a.rangKey)
        })
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, arr.toString()).apply()
        Handler(Looper.getMainLooper()).post { version++ }
    }

    @Synchronized
    fun plans(context: Context): List<EventAlarmPlan> {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_PLANS, null) ?: return emptyList()
        return runCatching { parsePlans(JSONArray(raw)) }.getOrDefault(emptyList())
    }

    @Synchronized
    private fun savePlans(context: Context, list: List<EventAlarmPlan>) {
        val arr = JSONArray()
        for (p in list) arr.put(JSONObject().apply {
            put("chatId", p.chatId); put("eventId", p.eventId); put("off", p.off)
            put("shared", p.shared ?: JSONObject.NULL); put("custom", JSONArray(p.custom))
        })
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_PLANS, arr.toString()).apply()
        Handler(Looper.getMainLooper()).post { version++ }
    }

    /** My choices for this event; the default (follow the host, no own times) when I never changed anything. */
    fun planOf(context: Context, eventId: String): EventAlarmPlan =
        plans(context).firstOrNull { it.eventId == eventId } ?: EventAlarmPlan(eventId = eventId)

    /** An alarm by key — or, for alarms armed by older versions, the first one of that event. */
    fun of(context: Context, idOrKey: String): Local? {
        val list = all(context)
        return list.firstOrNull { it.key == idOrKey } ?: list.firstOrNull { it.eventId == idOrKey }
    }

    /** Every time this event rings for me, soonest first. */
    fun forEvent(context: Context, eventId: String): List<Local> =
        all(context).filter { it.eventId == eventId }.sortedBy { it.fireAt() }

    private fun update(context: Context, key: String, change: (Local) -> Local?) {
        val list = all(context)
        save(context, list.mapNotNull { if (it.key == key) change(it) else it })
    }

    // ── server sync ─────────────────────────────────────────────────────────

    /** Replace the local mirror with the account's alarms, keeping snooze/rang state for unchanged slots. */
    fun applyServer(context: Context, list: EventAlarmList) {
        val prev = all(context).associateBy { it.key }
        val next = list.alarms.filter { !it.cancelled && it.eventId.isNotBlank() }.mapNotNull { a ->
            val at = a.at.toLongOrNull() ?: return@mapNotNull null
            val old = prev[a.eventId + "@" + a.offset]
            val same = old != null && old.at == at
            Local(
                eventId = a.eventId, chatId = a.chatId, offset = a.offset, at = at,
                endAt = a.endAt?.toLongOrNull(), title = a.title, groupName = a.groupName,
                appearance = a.appearance, locationName = a.locationName, kind = a.kind,
                snoozeUntil = if (same) old!!.snoozeUntil else 0L,
                rangKey = if (same) old!!.rangKey else ""
            )
        }.distinctBy { it.key }
        for (k in prev.keys) if (next.none { it.key == k }) cancelScheduled(context, k)
        save(context, next)
        savePlans(context, list.plans)
        rescheduleAll(context)
    }

    private fun parsePlans(arr: JSONArray?): List<EventAlarmPlan> {
        if (arr == null) return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val custom = o.optJSONArray("custom")
            EventAlarmPlan(
                chatId = o.optString("chatId"), eventId = o.optString("eventId"),
                off = o.optBoolean("off", false),
                shared = if (o.has("shared") && !o.isNull("shared")) o.optBoolean("shared") else null,
                custom = if (custom == null) emptyList() else (0 until custom.length()).map { custom.optInt(it) }
            ).takeIf { it.eventId.isNotBlank() }
        }
    }

    /** The socket's { alarms: [...], plans: [...] } payload. */
    fun fromJson(obj: JSONObject): EventAlarmList {
        val arr = obj.optJSONArray("alarms") ?: JSONArray()
        val alarms = (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            EventAlarmInfo(
                chatId = o.optString("chatId"), eventId = o.optString("eventId"), offset = o.optInt("offset"),
                at = o.optString("at"), endAt = o.optString("endAt", "").ifBlank { null }.takeIf { it != "null" },
                title = o.optString("title"), groupName = o.optString("groupName"),
                appearance = o.optString("appearance", "gradient"), locationName = o.optString("locationName"),
                cancelled = o.optBoolean("cancelled", false), kind = o.optString("kind", "custom")
            )
        }
        return EventAlarmList(alarms, parsePlans(obj.optJSONArray("plans")))
    }

    /** Pull the account's alarms and re-arm. Safe to call often. */
    suspend fun sync(context: Context) {
        val list = NetworkModule.getEventAlarms() ?: return
        applyServer(context.applicationContext, list)
    }

    /** The times that ring for [plan] — the same rule the server applies. */
    fun slotsFor(plan: EventAlarmPlan, hostOffset: Int?, participating: Boolean): List<Pair<Int, String>> {
        if (plan.off) return emptyList()
        val out = ArrayList<Pair<Int, String>>()
        if (hostOffset != null && plan.followsHost(participating)) out.add(hostOffset to "shared")
        for (c in plan.custom) if (out.none { it.first == c }) out.add(c to "custom")
        return out
    }

    /**
     * Save my alarm choices for an event: armed locally at once (they must
     * ring even if the request never lands), then confirmed by the server.
     */
    suspend fun setPlan(context: Context, groupId: String, groupName: String, ev: GroupEvent, plan: EventAlarmPlan, participating: Boolean): Boolean {
        val app = context.applicationContext
        val fixed = plan.copy(chatId = groupId, eventId = ev.id)
        val current = all(app)
        val mine = slotsFor(fixed, ev.alarm, participating).map { (off, kind) ->
            val old = current.firstOrNull { it.eventId == ev.id && it.offset == off && it.at == ev.startMs }
            Local(
                eventId = ev.id, chatId = groupId, offset = off, at = ev.startMs, endAt = ev.endMs,
                title = ev.title, groupName = groupName, appearance = ev.appearance, locationName = ev.locationName,
                kind = kind, snoozeUntil = old?.snoozeUntil ?: 0L, rangKey = old?.rangKey ?: ""
            )
        }
        for (old in current) if (old.eventId == ev.id && mine.none { it.key == old.key }) cancelScheduled(app, old.key)
        save(app, current.filter { it.eventId != ev.id } + mine)
        savePlans(app, plans(app).filter { it.eventId != ev.id } + fixed)
        rescheduleAll(app)
        val server = NetworkModule.setEventAlarmPlan(groupId, ev.id, fixed) ?: return false
        applyServer(app, server)
        return true
    }

    // ── AlarmManager ────────────────────────────────────────────────────────

    fun canExact(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true
        val am = context.getSystemService(AlarmManager::class.java) ?: return false
        return runCatching { am.canScheduleExactAlarms() }.getOrDefault(false)
    }

    /** Settings → Alarms & reminders for this app, where exact alarms can be allowed. */
    fun exactAlarmSettings(context: Context): Intent? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return null
        return Intent(android.provider.Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:" + context.packageName))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    private fun operation(context: Context, key: String, flags: Int): PendingIntent? {
        val i = Intent(context, EventAlarmReceiver::class.java)
            .setAction(ACTION_RING)
            // A distinct data URI per alarm makes each PendingIntent its own
            // alarm instead of every alarm overwriting one slot.
            .setData(Uri.parse("alline-alarm://alarm/" + Uri.encode(key)))
            .putExtra(EXTRA_EVENT_ID, key)
        return PendingIntent.getBroadcast(context, key.hashCode(), i, flags or PendingIntent.FLAG_IMMUTABLE)
    }

    /** Alarms armed before events could ring more than once were one per event. */
    private fun cancelLegacy(context: Context, eventId: String) {
        val i = Intent(context, EventAlarmReceiver::class.java)
            .setAction(ACTION_RING)
            .setData(Uri.parse("alline-alarm://event/" + Uri.encode(eventId)))
            .putExtra(EXTRA_EVENT_ID, eventId)
        val op = PendingIntent.getBroadcast(context, eventId.hashCode(), i, PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE) ?: return
        runCatching { context.getSystemService(AlarmManager::class.java)?.cancel(op) }
        op.cancel()
    }

    fun rescheduleAll(context: Context) {
        val list = all(context)
        for (id in list.map { it.eventId }.distinct()) cancelLegacy(context, id)
        for (a in list) schedule(context, a)
    }

    private fun schedule(context: Context, a: Local) {
        cancelScheduled(context, a.key)
        if (a.rangKey == a.slot && a.snoozeUntil == 0L) return // already rung and dealt with
        val now = System.currentTimeMillis()
        val fireAt = a.fireAt()
        if (fireAt < now - MAX_LATE_MS) return
        val am = context.getSystemService(AlarmManager::class.java) ?: return
        val op = operation(context, a.key, PendingIntent.FLAG_UPDATE_CURRENT) ?: return
        val whenMs = maxOf(fireAt, now + 1_000L)
        runCatching {
            if (canExact(context)) {
                val show = PendingIntent.getActivity(
                    context, ("show:" + a.key).hashCode(),
                    openEventIntent(context, a.chatId, a.eventId),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                am.setAlarmClock(AlarmManager.AlarmClockInfo(whenMs, show), op)
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                // Without the exact-alarm grant this can drift by a few minutes
                // in Doze; the alarm page offers to fix that.
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, whenMs, op)
            } else {
                am.set(AlarmManager.RTC_WAKEUP, whenMs, op)
            }
        }.onFailure { DebugState.log("ALARM", "schedule failed: ${it.message}") }
    }

    fun cancelScheduled(context: Context, key: String) {
        val op = operation(context, key, PendingIntent.FLAG_NO_CREATE) ?: return
        runCatching { context.getSystemService(AlarmManager::class.java)?.cancel(op) }
        op.cancel()
    }

    fun snooze(context: Context, idOrKey: String, minutes: Int = 5) {
        val key = of(context, idOrKey)?.key ?: return
        update(context, key) { it.copy(snoozeUntil = System.currentTimeMillis() + minutes * 60_000L) }
        of(context, key)?.let { schedule(context, it) }
    }

    /** Stopped (or timed out): this slot has rung. A moved event re-arms it. */
    fun dismiss(context: Context, idOrKey: String) {
        val key = of(context, idOrKey)?.key ?: return
        update(context, key) { it.copy(snoozeUntil = 0L, rangKey = it.slot) }
        cancelScheduled(context, key)
    }

    fun openEventIntent(context: Context, chatId: String, eventId: String): Intent =
        Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(Notifications.EXTRA_EVENT_CHAT, chatId)
            putExtra(Notifications.EXTRA_EVENT_ID, eventId)
        }

    /** "Starts in 15 min · Weekend Crew" — the line under the title while ringing. */
    fun whenLine(a: Local, now: Long = System.currentTimeMillis()): String {
        val diff = a.at - now
        val lead = when {
            diff > 90 * 60_000L -> "Starts in " + (diff / 3_600_000L).let { if (it == 1L) "1 hour" else "$it hours" }
            diff > 60_000L -> "Starts in " + (diff / 60_000L) + " min"
            diff > -60 * 60_000L -> "Starting now"
            else -> "Happening now"
        }
        return if (a.groupName.isNotBlank()) "$lead · ${a.groupName}" else lead
    }
}

/** Fires at the alarm time and hands off to the ringing service. */
class EventAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != EventAlarms.ACTION_RING) return
        val id = intent.getStringExtra(EventAlarms.EXTRA_EVENT_ID) ?: return
        val svc = Intent(context, EventAlarmService::class.java)
            .setAction(EventAlarmService.ACTION_RING)
            .putExtra(EventAlarms.EXTRA_EVENT_ID, id)
        runCatching { ContextCompat.startForegroundService(context, svc) }.onFailure {
            // A foreground service start can be refused on some OEM builds;
            // the alarm still has to reach the person somehow.
            EventAlarms.of(context, id)?.let { a -> Notifications.postAlarmFallback(context, a) }
            EventAlarms.dismiss(context, id)
        }
    }
}

/** Alarms don't survive a reboot or an app update on their own — re-arm them. */
class EventAlarmBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED,
            "android.app.action.SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED" ->
                runCatching { EventAlarms.rescheduleAll(context) }
        }
    }
}

/**
 * Rings: the alarm tone on a loop (rising from quiet), vibration, and a
 * notification carrying Snooze / Stop plus a full-screen intent that puts
 * [AlarmRingActivity] over the lock screen.
 */
class EventAlarmService : Service() {
    companion object {
        const val ACTION_RING = "com.alline.chat.alarm.RING"
        const val ACTION_SNOOZE = "com.alline.chat.alarm.SNOOZE"
        const val ACTION_STOP = "com.alline.chat.alarm.STOP"
        private const val NOTIF_ID = 0xA1A2
        private const val RING_FOR_MS = 2 * 60_000L

        /** What is ringing right now — the ring screen watches this. */
        val ringing = MutableStateFlow<EventAlarms.Local?>(null)

        fun intent(context: Context, action: String, eventId: String): Intent =
            Intent(context, EventAlarmService::class.java).setAction(action).putExtra(EventAlarms.EXTRA_EVENT_ID, eventId)
    }

    private var player: MediaPlayer? = null
    private var vibrator: Vibrator? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private val handler = Handler(Looper.getMainLooper())
    private var volume = 0.15f

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val id = intent?.getStringExtra(EventAlarms.EXTRA_EVENT_ID)
        when (intent?.action) {
            ACTION_RING -> {
                val a = id?.let { EventAlarms.of(this, it) }
                if (a == null) { stopSelf(); return START_NOT_STICKY }
                startRinging(a)
            }
            ACTION_SNOOZE -> {
                if (id != null) EventAlarms.snooze(this, id, 5)
                stopRinging()
            }
            ACTION_STOP -> {
                if (id != null) EventAlarms.dismiss(this, id)
                stopRinging()
            }
            else -> stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun servicePi(action: String, eventId: String, code: Int): PendingIntent =
        PendingIntent.getService(this, code, intent(this, action, eventId),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

    private fun startRinging(a: EventAlarms.Local) {
        // A second alarm while one rings replaces it (the first counts as heard).
        ringing.value?.let { prev -> if (prev.key != a.key) EventAlarms.dismiss(this, prev.key) }
        stopSound()
        handler.removeCallbacksAndMessages(null)

        Notifications.ensureAlarmChannel(this)
        val screen = Intent(this, AlarmRingActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_USER_ACTION)
            .putExtra(EventAlarms.EXTRA_EVENT_ID, a.key)
        val full = PendingIntent.getActivity(this, a.key.hashCode(), screen,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val notif = NotificationCompat.Builder(this, Notifications.CHANNEL_EVENT_ALARM)
            .setSmallIcon(R.drawable.newapplogo)
            .setContentTitle("⏰ " + a.title.ifBlank { "Event alarm" })
            .setContentText(EventAlarms.whenLine(a))
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setAutoCancel(false)
            .setSilent(true) // the service plays the tone itself, on the alarm stream
            .setFullScreenIntent(full, true)
            .setContentIntent(full)
            .addAction(0, "Snooze 5 min", servicePi(ACTION_SNOOZE, a.key, 1))
            .addAction(0, "Stop", servicePi(ACTION_STOP, a.key, 2))
            .build()
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
            } else {
                startForeground(NOTIF_ID, notif)
            }
        }.onFailure {
            Notifications.postAlarmFallback(this, a)
            EventAlarms.dismiss(this, a.key)
            stopSelf()
            return
        }
        ringing.value = a
        acquireWakeLock()
        playSound()
        vibrate()
        handler.postDelayed({
            // Nobody answered: stop, but leave a trace so it isn't silently lost.
            val cur = ringing.value ?: return@postDelayed
            EventAlarms.dismiss(this, cur.key)
            Notifications.postMissedAlarm(this, cur)
            stopRinging()
        }, RING_FOR_MS)
    }

    private fun playSound() {
        val uri = RingtoneManager.getActualDefaultRingtoneUri(this, RingtoneManager.TYPE_ALARM)
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
            ?: return
        player = runCatching {
            MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ALARM)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                )
                setDataSource(this@EventAlarmService, uri)
                isLooping = true
                setVolume(volume, volume)
                prepare()
                start()
            }
        }.getOrNull()
        // Rise from quiet to full over ~12 s — wakes you without a jolt.
        val ramp = object : Runnable {
            override fun run() {
                val p = player ?: return
                volume = (volume + 0.07f).coerceAtMost(1f)
                runCatching { p.setVolume(volume, volume) }
                if (volume < 1f) handler.postDelayed(this, 1_000L)
            }
        }
        handler.postDelayed(ramp, 1_000L)
    }

    private fun vibrate() {
        val v: Vibrator? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            (getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION") getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        }
        vibrator = v
        val pattern = longArrayOf(0, 700, 500, 700, 1300)
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                if (Build.VERSION.SDK_INT >= 33) {
                    v?.vibrate(VibrationEffect.createWaveform(pattern, 0),
                        android.os.VibrationAttributes.createForUsage(android.os.VibrationAttributes.USAGE_ALARM))
                } else {
                    @Suppress("DEPRECATION")
                    v?.vibrate(VibrationEffect.createWaveform(pattern, 0),
                        AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build())
                }
            } else {
                @Suppress("DEPRECATION") v?.vibrate(pattern, 0)
            }
        }
    }

    private fun acquireWakeLock() {
        val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
        wakeLock = runCatching {
            pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "alline:eventAlarm").apply { acquire(RING_FOR_MS + 10_000L) }
        }.getOrNull()
    }

    private fun stopSound() {
        runCatching { player?.stop() }
        runCatching { player?.release() }
        player = null
        runCatching { vibrator?.cancel() }
        vibrator = null
        volume = 0.15f
    }

    private fun stopRinging() {
        handler.removeCallbacksAndMessages(null)
        stopSound()
        runCatching { if (wakeLock?.isHeld == true) wakeLock?.release() }
        wakeLock = null
        ringing.value = null
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) stopForeground(STOP_FOREGROUND_REMOVE)
            else @Suppress("DEPRECATION") stopForeground(true)
        }
        stopSelf()
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        stopSound()
        runCatching { if (wakeLock?.isHeld == true) wakeLock?.release() }
        ringing.value = null
        super.onDestroy()
    }
}
