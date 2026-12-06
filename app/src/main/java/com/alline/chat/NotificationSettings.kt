package com.alline.chat

import android.app.NotificationManager
import android.content.Context
import android.content.SharedPreferences
import android.media.RingtoneManager
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.app.NotificationCompat

/**
 * Persistent store + channel-config source for the **Notifications** settings
 * page (route "notifications").
 *
 * Toggles live in plain SharedPreferences so the background [MessagingService]
 * / [Notifications] poster can read them. The nav rows that need a live value
 * on the page (Alert Style, Show Previews, sound titles, quiet schedule) are
 * Compose snapshot state so `valueOverrides` updates instantly.
 *
 * The channel-governed settings (importance, sound, vibration, badge) are made
 * real by recreating the Messages channel under a *versioned* id whenever they
 * change — Android locks a channel's config after creation, so a fresh id is
 * the only way an in-app toggle actually takes effect.
 */
object NotificationSettings {
    private const val PREFS = "notification_settings"

    private val DEFAULTS: Map<String, Boolean> = linkedMapOf(
        "Allow Notifications" to true,
        "Lock Screen" to true,
        "Notification Center" to true,
        "Banners" to true,
        "Message notifications" to true,
        "Reaction notifications" to true,
        "Group notifications" to true,
        "Call notifications" to true,
        "Missed call alerts" to true,
        "Play sound" to true,
        "Vibrate" to true,
        "App icon badge" to true,
        "Show unread count" to true,
        "Quiet hours" to false
    )

    val ALERT_STYLES = listOf("Banners", "Silent", "None")
    val PREVIEW_MODES = listOf("Always", "When Unlocked", "Never")

    // The four fixed windows the row used to cycle through. Kept only to
    // migrate an existing install onto the free-form schedule below.
    private val LEGACY_QUIET_PRESETS = listOf(22 to 7, 23 to 8, 0 to 6, 21 to 6)

    private var prefs: SharedPreferences? = null

    // Reactive (page-facing) values.
    var alertStyle by mutableStateOf("Banners"); private set
    var showPreviews by mutableStateOf("When Unlocked"); private set
    var soundTitle by mutableStateOf("Default"); private set
    var ringtoneTitle by mutableStateOf("Default"); private set

    // Quiet window as minutes-since-midnight. The window wraps midnight
    // whenever end <= start, which is the ordinary case (10 PM → 7 AM).
    var quietStart by mutableStateOf(22 * 60); private set
    var quietEnd by mutableStateOf(7 * 60); private set

    /** Windows the user built on the "+ Add" page, newest last. */
    val customQuietPresets = androidx.compose.runtime.mutableStateListOf<Pair<Int, Int>>()

    private var soundUri: String? = null
    private var ringtoneUri: String? = null
    private var channelVersion = 1

    fun init(context: Context) {
        val p = prefs(context)
        alertStyle = p.getString("alertStyle", alertStyle) ?: alertStyle
        showPreviews = p.getString("showPreviews", showPreviews) ?: showPreviews
        soundTitle = p.getString("soundTitle", soundTitle) ?: soundTitle
        ringtoneTitle = p.getString("ringtoneTitle", ringtoneTitle) ?: ringtoneTitle
        if (p.contains("quietStart")) {
            quietStart = p.getInt("quietStart", quietStart).coerceIn(0, 24 * 60 - 1)
            quietEnd = p.getInt("quietEnd", quietEnd).coerceIn(0, 24 * 60 - 1)
        } else {
            // Carry an existing install's cycled preset over to the real clock.
            val legacy = LEGACY_QUIET_PRESETS.getOrNull(p.getInt("quietIndex", 0)) ?: (22 to 7)
            quietStart = legacy.first * 60
            quietEnd = legacy.second * 60
        }
        // "1320-420,60-360" → the user's own windows.
        customQuietPresets.clear()
        (p.getString("quietCustom", "") ?: "").split(',')
            .mapNotNull { entry ->
                val parts = entry.split('-')
                val s = parts.getOrNull(0)?.trim()?.toIntOrNull()
                val e = parts.getOrNull(1)?.trim()?.toIntOrNull()
                if (s != null && e != null && s in 0 until 24 * 60 && e in 0 until 24 * 60) s to e else null
            }
            .forEach { customQuietPresets.add(it) }
        soundUri = p.getString("soundUri", null)
        ringtoneUri = p.getString("ringtoneUri", null)
        channelVersion = p.getInt("channelVersion", 1)
    }

    private fun prefs(context: Context): SharedPreferences =
        prefs ?: context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).also { prefs = it }

    // ── Toggles ──
    fun setToggle(title: String, value: Boolean) { prefs?.edit()?.putBoolean(title, value)?.apply() }
    fun toggleSeed(): Map<String, Boolean> {
        val p = prefs
        return DEFAULTS.mapValues { (k, d) -> p?.getBoolean(k, d) ?: d }
    }
    fun on(context: Context, title: String): Boolean {
        val default = DEFAULTS[title] ?: true
        return prefs(context).getBoolean(title, default)
    }

    /** True for toggles whose change requires recreating the Messages channel. */
    fun affectsChannel(title: String): Boolean =
        title == "Play sound" || title == "Vibrate" || title == "App icon badge" || title == "Banners"

    // ── Cycling nav rows ──
    /** Set directly from the option picker page. */
    fun chooseAlertStyle(v: String) {
        alertStyle = v
        prefs?.edit()?.putString("alertStyle", v)?.apply()
    }
    fun chooseShowPreviews(v: String) {
        showPreviews = v
        prefs?.edit()?.putString("showPreviews", v)?.apply()
    }

    fun cycleAlertStyle() {
        alertStyle = ALERT_STYLES[(ALERT_STYLES.indexOf(alertStyle) + 1) % ALERT_STYLES.size]
        prefs?.edit()?.putString("alertStyle", alertStyle)?.apply()
    }
    fun cycleShowPreviews() {
        showPreviews = PREVIEW_MODES[(PREVIEW_MODES.indexOf(showPreviews) + 1) % PREVIEW_MODES.size]
        prefs?.edit()?.putString("showPreviews", showPreviews)?.apply()
    }
    // Named `choose…` rather than `set…`: a `setQuietStart` would collide on the
    // JVM with the setter Kotlin already generates for the `quietStart` property.
    fun chooseQuietStart(minuteOfDay: Int) {
        quietStart = minuteOfDay.coerceIn(0, 24 * 60 - 1)
        prefs?.edit()?.putInt("quietStart", quietStart)?.apply()
    }
    fun chooseQuietEnd(minuteOfDay: Int) {
        quietEnd = minuteOfDay.coerceIn(0, 24 * 60 - 1)
        prefs?.edit()?.putInt("quietEnd", quietEnd)?.apply()
    }

    /**
     * Remember a window the user built. Silently ignores one that already
     * exists (built-in or custom) so the list can't fill with duplicates.
     */
    fun addQuietPreset(start: Int, end: Int) {
        val s = start.coerceIn(0, 24 * 60 - 1)
        val e = end.coerceIn(0, 24 * 60 - 1)
        if (BUILTIN_QUIET_PRESETS.any { it.first == s && it.second == e }) return
        if (customQuietPresets.any { it.first == s && it.second == e }) return
        customQuietPresets.add(s to e)
        prefs?.edit()
            ?.putString("quietCustom", customQuietPresets.joinToString(",") { "${it.first}-${it.second}" })
            ?.apply()
    }

    /** The four shipped windows, shown above the user's own. */
    val BUILTIN_QUIET_PRESETS = listOf(
        22 * 60 to 7 * 60,
        23 * 60 to 8 * 60,
        0 to 6 * 60,
        21 * 60 to 6 * 60
    )
    fun setSound(uri: Uri?, title: String) {
        soundUri = uri?.toString(); soundTitle = title
        prefs?.edit()?.putString("soundUri", soundUri)?.putString("soundTitle", title)?.apply()
    }
    fun setRingtone(uri: Uri?, title: String) {
        ringtoneUri = uri?.toString(); ringtoneTitle = title
        prefs?.edit()?.putString("ringtoneUri", ringtoneUri)?.putString("ringtoneTitle", title)?.apply()
    }

    /** "10:00 PM" for a minutes-since-midnight value. */
    fun clockLabel(minuteOfDay: Int): String {
        val m = ((minuteOfDay % (24 * 60)) + 24 * 60) % (24 * 60)
        val h24 = m / 60
        val h12 = when (h24 % 12) { 0 -> 12; else -> h24 % 12 }
        return "%d:%02d %s".format(h12, m % 60, if (h24 < 12) "AM" else "PM")
    }

    fun quietLabel(): String = clockLabel(quietStart) + " – " + clockLabel(quietEnd)

    /** How long the window lasts, e.g. "9 hr" or "8 hr 30 min". */
    fun quietDurationLabel(): String {
        var span = quietEnd - quietStart
        if (span <= 0) span += 24 * 60          // wraps past midnight
        val h = span / 60
        val m = span % 60
        return when {
            h == 0 -> "$m min"
            m == 0 -> "$h hr"
            else -> "$h hr $m min"
        }
    }

    // ── Channel config (read when (re)building the Messages channel) ──
    // "n" prefix = a fresh channel-id generation (forces rebuild over any
    // earlier channel that may have been created at low importance).
    fun messagesChannelId(): String = "messages_n$channelVersion"
    fun callsChannelId(): String = "calls_n$channelVersion"
    fun bumpChannelVersion() {
        channelVersion += 1
        prefs?.edit()?.putInt("channelVersion", channelVersion)?.apply()
    }

    fun messagesImportance(context: Context): Int = when {
        alertStyle == "None" -> NotificationManager.IMPORTANCE_MIN     // minimized, silent
        alertStyle == "Silent" -> NotificationManager.IMPORTANCE_LOW   // no sound, no heads-up
        // "Banners" off → still alerts with sound, just no heads-up popover.
        !on(context, "Banners") -> NotificationManager.IMPORTANCE_DEFAULT
        else -> NotificationManager.IMPORTANCE_HIGH                    // sound + heads-up
    }

    /** Whether the Messages channel should make a sound at all. */
    fun soundEnabled(context: Context): Boolean = on(context, "Play sound") && alertStyle != "None"
    /** The user-picked notification sound, or null to fall back to the app default. */
    fun chosenSoundUri(): Uri? = soundUri?.let { Uri.parse(it) }

    fun callRingtone(context: Context): Uri =
        ringtoneUri?.let { Uri.parse(it) } ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)

    fun messagesVibrate(context: Context): Boolean = on(context, "Vibrate")
    fun messagesBadge(context: Context): Boolean = on(context, "App icon badge")

    fun lockscreenVisibility(context: Context): Int = when {
        !on(context, "Lock Screen") -> NotificationCompat.VISIBILITY_SECRET
        showPreviews == "Never" -> NotificationCompat.VISIBILITY_SECRET
        showPreviews == "Always" -> NotificationCompat.VISIBILITY_PUBLIC
        else -> NotificationCompat.VISIBILITY_PRIVATE
    }
    /** Whether to strip the message body from the alert (no preview). */
    fun redactBody(): Boolean = showPreviews == "Never"

    /**
     * Whether the local clock is inside the quiet window right now.
     *
     * This is checked at post time rather than armed with an alarm, so the
     * "unmute" half of the schedule needs no scheduling at all: the moment the
     * clock passes [quietEnd] this returns false again and alerts resume.
     *
     * A window with equal ends is treated as empty, not as all day — otherwise
     * scrolling both wheels to the same time would silence the app forever.
     */
    fun inQuietHours(context: Context): Boolean {
        if (!on(context, "Quiet hours")) return false
        if (quietStart == quietEnd) return false
        val c = java.util.Calendar.getInstance()
        val now = c.get(java.util.Calendar.HOUR_OF_DAY) * 60 + c.get(java.util.Calendar.MINUTE)
        return if (quietStart < quietEnd) now in quietStart until quietEnd
        else (now >= quietStart || now < quietEnd)
    }
}
