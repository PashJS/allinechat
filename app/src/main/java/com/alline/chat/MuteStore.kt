package com.alline.chat

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * How long a mute lasts. Either a fixed stretch of time ([minutes], with 0
 * meaning "forever"), or a daily routine that silences the chat between two
 * clock times ([startMin]/[endMin], minutes since midnight).
 *
 * The built-in durations are generated, not stored; only rules the user builds
 * themselves are persisted, so their custom choices come back the next time
 * they mute anything.
 */
@Serializable
data class MuteRule(
    val id: String,
    val label: String,
    /** Fixed duration in minutes; 0 = forever. Null when this is a routine. */
    val minutes: Long? = null,
    /** Daily window, minutes since midnight. Both null when this is a duration. */
    val startMin: Int? = null,
    val endMin: Int? = null
) {
    val isRoutine: Boolean get() = startMin != null && endMin != null
}

/** A mute actually applied to one chat. */
@Serializable
data class MuteState(
    /** Epoch ms at which the mute lapses. [Long.MAX_VALUE] = forever. */
    val until: Long = Long.MAX_VALUE,
    /** Set instead of [until] when the mute is a daily routine. */
    val startMin: Int? = null,
    val endMin: Int? = null,
    /** What to show on the info page, e.g. "2 days" or "10:00 PM – 7:00 AM". */
    val label: String = ""
) {
    val isRoutine: Boolean get() = startMin != null && endMin != null
}

/**
 * Local record of which chats / groups the user has muted and for how long, so
 * the Mute row on the info page shows the right label instantly on this device.
 *
 * The actual notification suppression happens server-side (the server skips the
 * FCM push to anyone who muted that chat — see `/chats/mute` and the `mutedBy`
 * check in the send-message path). This store is the on-device mirror that
 * drives the Mute ⇄ Unmute toggle and holds the expiry the server doesn't track;
 * re-syncing is idempotent, so a fresh install simply re-asserts mute state the
 * next time the user toggles.
 */
object MuteStore {
    private const val PREFS = "alline_mute"
    private const val KEY_STATES = "muted_states"
    private const val KEY_PRESETS = "mute_presets"
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    /** chatId -> mute. Snapshot state, so muting relabels the UI immediately. */
    var states by mutableStateOf<Map<String, MuteState>>(emptyMap())
        private set

    /** Durations and routines the user built themselves, newest first. */
    var presets by mutableStateOf<List<MuteRule>>(emptyList())
        private set

    private var loaded = false

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /**
     * Loads from disk once per process. Called from every entry point rather
     * than an explicit init, so nothing can read an empty store just because a
     * screen was reached by an unusual route.
     */
    private fun ensure(context: Context) {
        if (loaded) return
        loaded = true
        val p = prefs(context)
        states = runCatching {
            p.getString(KEY_STATES, null)?.let { json.decodeFromString<Map<String, MuteState>>(it) }
        }.getOrNull() ?: emptyMap()
        presets = runCatching {
            p.getString(KEY_PRESETS, null)?.let { json.decodeFromString<List<MuteRule>>(it) }
        }.getOrNull() ?: emptyList()
    }

    private fun persist(context: Context) {
        prefs(context).edit()
            .putString(KEY_STATES, json.encodeToString(states))
            .putString(KEY_PRESETS, json.encodeToString(presets))
            .apply()
    }

    /**
     * Whether this chat is silenced *right now* — an expired timed mute reads
     * as unmuted without anything having to sweep the store, and a routine is
     * on only inside its daily window.
     */
    fun isMuted(context: Context, chatId: String?): Boolean {
        if (chatId.isNullOrBlank()) return false
        ensure(context)
        val s = states[chatId] ?: return false
        if (s.isRoutine) return inWindow(s.startMin!!, s.endMin!!)
        return System.currentTimeMillis() < s.until
    }

    /** The active mute for a chat, or null. Expired timed mutes return null. */
    fun stateOf(context: Context, chatId: String?): MuteState? {
        if (chatId.isNullOrBlank()) return null
        ensure(context)
        val s = states[chatId] ?: return null
        if (!s.isRoutine && System.currentTimeMillis() >= s.until) return null
        return s
    }

    /** True when `now` falls inside a daily window, including one that wraps midnight. */
    private fun inWindow(startMin: Int, endMin: Int): Boolean {
        val c = java.util.Calendar.getInstance()
        val now = c.get(java.util.Calendar.HOUR_OF_DAY) * 60 + c.get(java.util.Calendar.MINUTE)
        return if (startMin <= endMin) now in startMin until endMin
        // 22:00 → 07:00 spans midnight, so the window is the union of both ends.
        else now >= startMin || now < endMin
    }

    /** Applies [rule] to a chat. */
    fun mute(context: Context, chatId: String?, rule: MuteRule) {
        if (chatId.isNullOrBlank()) return
        ensure(context)
        val s = if (rule.isRoutine) {
            MuteState(startMin = rule.startMin, endMin = rule.endMin, label = rule.label)
        } else {
            val mins = rule.minutes ?: 0L
            val until =
                if (mins <= 0L) Long.MAX_VALUE
                else System.currentTimeMillis() + mins * 60_000L
            MuteState(until = until, label = rule.label)
        }
        states = states + (chatId to s)
        persist(context)
    }

    fun unmute(context: Context, chatId: String?) {
        if (chatId.isNullOrBlank()) return
        ensure(context)
        states = states - chatId
        persist(context)
    }

    /** Back-compat toggle: true mutes forever, false clears. */
    fun setMuted(context: Context, chatId: String?, muted: Boolean) {
        if (muted) mute(context, chatId, FOREVER) else unmute(context, chatId)
    }

    // ─── Presets ───

    fun addPreset(context: Context, rule: MuteRule) {
        ensure(context)
        // Same duration/window twice is just the same button — replace rather
        // than growing a list of identical rows.
        presets = listOf(rule) + presets.filterNot {
            it.minutes == rule.minutes && it.startMin == rule.startMin && it.endMin == rule.endMin
        }
        persist(context)
    }

    fun deletePreset(context: Context, id: String) {
        ensure(context)
        presets = presets.filterNot { it.id == id }
        persist(context)
    }

    fun newId(): String = "m_" + java.util.UUID.randomUUID().toString().replace("-", "").take(12)

    val FOREVER = MuteRule(id = "forever", label = "Forever", minutes = 0L)

    /** The fixed list every chat offers, before the user's own rules. */
    val BUILT_INS: List<MuteRule> = listOf(
        MuteRule("m5", "5 minutes", 5L),
        MuteRule("m10", "10 minutes", 10L),
        MuteRule("m30", "30 minutes", 30L),
        MuteRule("h1", "1 hour", 60L),
        MuteRule("h3", "3 hours", 180L),
        MuteRule("d1", "1 day", 1_440L),
        MuteRule("d2", "2 days", 2_880L),
        MuteRule("mo1", "1 month", 43_200L),
        MuteRule("y1", "1 year", 525_600L),
        FOREVER
    )

    /** Clock label for a routine bound, e.g. "10:00 PM". */
    fun clockLabel(minuteOfDay: Int): String {
        val h24 = (minuteOfDay / 60) % 24
        val m = minuteOfDay % 60
        val h12 = if (h24 % 12 == 0) 12 else h24 % 12
        return "%d:%02d %s".format(h12, m, if (h24 >= 12) "PM" else "AM")
    }
}
