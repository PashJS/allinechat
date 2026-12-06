package com.alline.chat

import android.content.Context

/**
 * The user's birthday, on-device.
 *
 * The server has no birthday field yet, so this is local only — it survives
 * restarts but doesn't reach anyone else. When a server field lands, [set]
 * is the one place that has to start posting it.
 */
object BirthdayStore {
    private const val PREFS = "alline_birthday"

    fun set(context: Context, year: Int, month: Int, day: Int) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString("dob", "%04d-%02d-%02d".format(year, month, day)).apply()
    }

    /** "YYYY-MM-DD", or null if never set. */
    fun get(context: Context): String? =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("dob", null)
}
