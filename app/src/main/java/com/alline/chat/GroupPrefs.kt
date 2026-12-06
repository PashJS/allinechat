package com.alline.chat

import android.content.Context

/**
 * Per-group, per-device preferences.
 *
 * The group settings pages mix two kinds of switch: a few are group state the
 * server owns (mute, owner-only editing, join approval), and the rest are this
 * device's own preferences about this group — show previews, alert style,
 * whether to notify on joins.
 *
 * The second kind used to be page-local: they flipped, looked real, and forgot
 * the moment you pressed back. A switch that does not remember teaches people
 * that none of the switches mean anything, which costs far more trust than the
 * feature was ever worth. They persist here, keyed by group.
 *
 * Deliberately local rather than server-side: "show message previews on THIS
 * phone" is a property of the phone, not of the group, and syncing it would be
 * wrong on a second device.
 */
object GroupPrefs {
    private const val PREFS = "alline_group_prefs"

    /** Titles the SERVER owns. Never stored here — they'd shadow the truth. */
    private val SERVER_OWNED = setOf(
        "Mute this group",
        "Only owner can edit",
        "Require approval to join",
        "Allow joining via link",
        "Notify me of requests",
        "Allow member invites",
        "Allow members to edit info",
        "Only owner can pin"
    )

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun key(groupId: String, title: String) = "$groupId::$title"

    fun isServerOwned(title: String) = title in SERVER_OWNED

    fun get(context: Context, groupId: String, title: String, default: Boolean): Boolean =
        prefs(context).getBoolean(key(groupId, title), default)

    fun set(context: Context, groupId: String, title: String, value: Boolean) {
        if (isServerOwned(title)) return
        prefs(context).edit().putBoolean(key(groupId, title), value).apply()
    }

    /**
     * Seed values for one settings page.
     *
     * Only titles already stored are returned; anything untouched falls through
     * to the control's own default, so adding a new toggle does not need a
     * migration.
     */
    fun seed(context: Context, groupId: String, titles: List<String>): Map<String, Boolean> {
        val p = prefs(context)
        val out = mutableMapOf<String, Boolean>()
        for (t in titles) {
            if (isServerOwned(t)) continue
            val k = key(groupId, t)
            if (p.contains(k)) out[t] = p.getBoolean(k, false)
        }
        return out
    }

    fun getInt(context: Context, groupId: String, name: String, default: Int): Int =
        prefs(context).getInt(key(groupId, name), default)

    fun setInt(context: Context, groupId: String, name: String, value: Int) {
        prefs(context).edit().putInt(key(groupId, name), value).apply()
    }

    /** Forget a group's preferences when the user leaves or it is deleted. */
    fun clearGroup(context: Context, groupId: String) {
        val p = prefs(context)
        val editor = p.edit()
        for (k in p.all.keys) if (k.startsWith("$groupId::")) editor.remove(k)
        editor.apply()
    }
}

/**
 * What the group Notifications page's device-side switches actually do. The
 * push path (AllineMessagingService) asks these before showing anything for a
 * group, using the chatId the server now attaches to group pushes.
 */
object GroupNotify {
    private const val QH_START = "qh_start"
    private const val QH_END = "qh_end"
    const val DEFAULT_QH_START = 22 * 60   // 10 PM
    const val DEFAULT_QH_END = 7 * 60      // 7 AM

    fun previews(context: Context, groupId: String) =
        GroupPrefs.get(context, groupId, "Show previews", true)

    fun mentionAlerts(context: Context, groupId: String) =
        GroupPrefs.get(context, groupId, "Highlight @mentions", true)

    fun reactionAlerts(context: Context, groupId: String) =
        GroupPrefs.get(context, groupId, "Reaction alerts", true)

    fun quietStart(context: Context, groupId: String) =
        GroupPrefs.getInt(context, groupId, QH_START, DEFAULT_QH_START)

    fun quietEnd(context: Context, groupId: String) =
        GroupPrefs.getInt(context, groupId, QH_END, DEFAULT_QH_END)

    fun setQuietHours(context: Context, groupId: String, start: Int, end: Int) {
        GroupPrefs.setInt(context, groupId, QH_START, start)
        GroupPrefs.setInt(context, groupId, QH_END, end)
    }

    /** "10 PM – 7 AM". */
    fun quietLabel(context: Context, groupId: String) =
        "${minuteOfDayLabel(quietStart(context, groupId))} – ${minuteOfDayLabel(quietEnd(context, groupId))}"

    fun inQuietHours(context: Context, groupId: String): Boolean {
        if (!GroupPrefs.get(context, groupId, "Quiet hours", false)) return false
        val start = quietStart(context, groupId)
        val end = quietEnd(context, groupId)
        if (start == end) return false
        val c = java.util.Calendar.getInstance()
        val now = c.get(java.util.Calendar.HOUR_OF_DAY) * 60 + c.get(java.util.Calendar.MINUTE)
        return if (start < end) now in start until end else (now >= start || now < end)
    }

    /**
     * Whether a push from this group should make a sound at all. Muting and
     * this group's quiet hours hold everything back — except an @mention,
     * when "Highlight @mentions" is on.
     */
    fun shouldAlert(context: Context, groupId: String, mentioned: Boolean): Boolean {
        val breakthrough = mentioned && mentionAlerts(context, groupId)
        if (breakthrough) return true
        if (MuteStore.isMuted(context, groupId)) return false
        return !inQuietHours(context, groupId)
    }
}

/** "10 PM", "7:30 AM". */
fun minuteOfDayLabel(minuteOfDay: Int): String {
    val h24 = (minuteOfDay / 60) % 24
    val m = minuteOfDay % 60
    val h12 = if (h24 % 12 == 0) 12 else h24 % 12
    val ampm = if (h24 < 12) "AM" else "PM"
    return if (m == 0) "$h12 $ampm" else "$h12:${m.toString().padStart(2, '0')} $ampm"
}
