package com.alline.chat

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * Privacy → "Notify my devices when opened" (security alert).
 *
 * When enabled, this device (a) **broadcasts** `device:opened` every time the
 * app is brought to the foreground, and (b) **shows a notification** when
 * ANOTHER of the account's devices reports it was opened (server relays it as
 * `device:activity`). An optional schedule limits those notifications to set
 * hours (default 10 PM – 7 AM), and "Silence for 1 hour" mutes them temporarily.
 *
 * Design notes:
 *  - Persisted in plain SharedPreferences so the background [MessagingService]
 *    (which receives `device:activity`) can read the gating on its own thread.
 *  - The `shouldNotify` / `shouldBroadcast` decision functions read prefs
 *    DIRECTLY (never touch the Compose state) so they're safe to call off the
 *    main thread. The `mutableStateOf` values exist only for the settings page
 *    and are mutated only from the main thread (the settings callbacks).
 */
object DeviceAlerts {
    private const val PREFS = "device_alerts"

    const val TITLE_ENABLED = "Notify my devices when opened"
    const val TITLE_SCHEDULE = "Only during set hours"
    const val TITLE_HOURS = "Active hours"
    // Was "Silence for 1 hour" back when the row toggled a fixed hour in place.
    // It now opens a page where the duration is a real choice, so the label no
    // longer promises a specific one.
    const val TITLE_SILENCE = "Silence alerts"

    private const val KEY_HOURS_INDEX = "hoursIndex"
    private const val KEY_START_MIN = "hoursStartMin"
    private const val KEY_END_MIN = "hoursEndMin"
    private const val KEY_SILENCE_UNTIL = "silenceUntil"

    // The four fixed windows this row used to cycle through. Kept only to
    // migrate an existing install onto the free-form clock below.
    private val LEGACY_HOUR_PRESETS = listOf(22 to 7, 23 to 8, 0 to 6, 21 to 6)

    private var prefs: SharedPreferences? = null

    // Reactive (settings-page-facing) values. Mutated only on the main thread.
    var enabled by mutableStateOf(true); private set
    var scheduleOnly by mutableStateOf(false); private set
    var silenceUntil by mutableStateOf(0L); private set

    // Active-hours window as minutes-since-midnight, matching how Quiet Hours
    // stores its window. Wraps midnight whenever end <= start.
    var startMin by mutableStateOf(22 * 60); private set
    var endMin by mutableStateOf(7 * 60); private set

    fun init(context: Context) {
        val p = prefs(context)
        enabled = p.getBoolean(TITLE_ENABLED, true)
        scheduleOnly = p.getBoolean(TITLE_SCHEDULE, false)
        silenceUntil = p.getLong(KEY_SILENCE_UNTIL, 0L)
        if (p.contains(KEY_START_MIN)) {
            startMin = p.getInt(KEY_START_MIN, startMin).coerceIn(0, 24 * 60 - 1)
            endMin = p.getInt(KEY_END_MIN, endMin).coerceIn(0, 24 * 60 - 1)
        } else {
            // Carry an existing install's cycled preset over to the real clock.
            val legacy = LEGACY_HOUR_PRESETS.getOrNull(p.getInt(KEY_HOURS_INDEX, 0)) ?: (22 to 7)
            startMin = legacy.first * 60
            endMin = legacy.second * 60
        }
    }

    private fun prefs(context: Context): SharedPreferences =
        prefs ?: context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).also { prefs = it }

    // ── Settings-page mutations (main thread) ──
    fun setToggle(title: String, value: Boolean) {
        when (title) {
            TITLE_ENABLED -> { enabled = value; prefs?.edit()?.putBoolean(TITLE_ENABLED, value)?.apply() }
            TITLE_SCHEDULE -> { scheduleOnly = value; prefs?.edit()?.putBoolean(TITLE_SCHEDULE, value)?.apply() }
        }
    }
    fun toggleSeed(): Map<String, Boolean> = mapOf(TITLE_ENABLED to enabled, TITLE_SCHEDULE to scheduleOnly)

    // Named `choose…` rather than `set…`: a setStartMin would collide on the
    // JVM with the setter Kotlin generates for the `startMin` property.
    fun chooseStartMin(minuteOfDay: Int) {
        startMin = minuteOfDay.coerceIn(0, 24 * 60 - 1)
        prefs?.edit()?.putInt(KEY_START_MIN, startMin)?.apply()
    }
    fun chooseEndMin(minuteOfDay: Int) {
        endMin = minuteOfDay.coerceIn(0, 24 * 60 - 1)
        prefs?.edit()?.putInt(KEY_END_MIN, endMin)?.apply()
    }

    fun hoursLabel(): String =
        NotificationSettings.clockLabel(startMin) + " – " + NotificationSettings.clockLabel(endMin)

    /** How long the window lasts, e.g. "9 hr" or "8 hr 30 min". */
    fun hoursDurationLabel(): String {
        var span = endMin - startMin
        if (span <= 0) span += 24 * 60          // wraps past midnight
        val h = span / 60
        val m = span % 60
        return when {
            h == 0 -> "$m min"
            m == 0 -> "$h hr"
            else -> "$h hr $m min"
        }
    }

    /** Silence options offered on the picker page, in minutes. */
    val SILENCE_OPTIONS = listOf(
        "15 minutes" to 15,
        "1 hour" to 60,
        "8 hours" to 8 * 60,
        "24 hours" to 24 * 60
    )

    fun silenceFor(minutes: Int) {
        silenceUntil = System.currentTimeMillis() + minutes * 60_000L
        prefs?.edit()?.putLong(KEY_SILENCE_UNTIL, silenceUntil)?.apply()
    }
    fun clearSilence() {
        silenceUntil = 0L
        prefs?.edit()?.putLong(KEY_SILENCE_UNTIL, 0L)?.apply()
    }
    val isSilenced: Boolean get() = silenceUntil > System.currentTimeMillis()

    /** Trailing value for the "Silence alerts" row. */
    fun silenceLabel(): String {
        val rem = silenceUntil - System.currentTimeMillis()
        if (rem <= 0) return "Off"
        val mins = (rem / 60000L) + 1
        return if (mins >= 60) "${mins / 60} hr left" else "$mins min left"
    }

    // ── Decision functions (any thread — read prefs directly) ──
    private fun inWindow(p: SharedPreferences): Boolean {
        // Read the stored clock directly (never the Compose state) — this runs
        // on the socket/service thread. Falls back to migrating the legacy
        // preset index for an install that hasn't opened the settings page yet.
        val start: Int
        val end: Int
        if (p.contains(KEY_START_MIN)) {
            start = p.getInt(KEY_START_MIN, 22 * 60)
            end = p.getInt(KEY_END_MIN, 7 * 60)
        } else {
            val legacy = LEGACY_HOUR_PRESETS.getOrNull(p.getInt(KEY_HOURS_INDEX, 0)) ?: (22 to 7)
            start = legacy.first * 60
            end = legacy.second * 60
        }
        // Equal ends = an empty window, not an all-day one — otherwise setting
        // both wheels to the same time would silently mute alerts forever.
        if (start == end) return false
        val c = java.util.Calendar.getInstance()
        val now = c.get(java.util.Calendar.HOUR_OF_DAY) * 60 + c.get(java.util.Calendar.MINUTE)
        return if (start < end) now in start until end else (now >= start || now < end)
    }

    /** Should this device BROADCAST `device:opened` when it comes to the foreground? */
    fun shouldBroadcast(context: Context): Boolean =
        prefs(context).getBoolean(TITLE_ENABLED, true)

    /** Should an incoming `device:activity` be shown as a notification on this device? */
    fun shouldNotify(context: Context): Boolean {
        val p = prefs(context)
        if (!p.getBoolean(TITLE_ENABLED, true)) return false
        if (System.currentTimeMillis() < p.getLong(KEY_SILENCE_UNTIL, 0L)) return false
        if (p.getBoolean(TITLE_SCHEDULE, false) && !inWindow(p)) return false
        return true
    }
}
