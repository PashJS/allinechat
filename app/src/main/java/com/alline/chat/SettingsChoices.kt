package com.alline.chat

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.mutableStateMapOf

/**
 * Generic persistence for multi-choice settings rows.
 *
 * THE RULE: a settings row that shows a `>` chevron and a current value is an
 * *option row*, and every option row opens a page listing its choices. Rows are
 * declared once in [SETTINGS_OPTIONS]; the picker page, the trailing value and
 * the persistence all follow from that table, so adding a row to the table is
 * the only step needed to give it a working page.
 *
 * Rows that have a dedicated store (Appearance → AppTheme, Video quality →
 * CallSettings, …) are resolved there instead — see `settingsOptionsFor`. This
 * store is the fallback for choices that don't yet have one, so the user's
 * selection is at least remembered and displayed rather than lost on exit.
 */
object SettingsChoices {
    private var prefs: SharedPreferences? = null
    private val values = mutableStateMapOf<String, String>()

    fun init(context: Context) {
        if (prefs != null) return
        val p = context.applicationContext.getSharedPreferences("settings_choices", Context.MODE_PRIVATE)
        prefs = p
        p.all.forEach { (k, v) -> if (v is String) values[k] = v }
    }

    fun get(title: String, fallback: String): String = values[title] ?: fallback

    fun set(title: String, value: String) {
        values[title] = value
        prefs?.edit()?.putString(title, value)?.apply()
    }
}

/**
 * Every multi-choice settings row, and what it offers.
 *
 * First entry is the default. Rows backed by a real store are deliberately NOT
 * listed here — `settingsOptionsFor` handles those first so there is exactly one
 * source of truth per row.
 */
val SETTINGS_OPTIONS: Map<String, List<String>> = mapOf(
    // Language — the display names are deliberately written in their OWN language,
    // because someone who has accidentally set Alline to a script they can't read
    // must still be able to find their way back.
    "App Language" to listOf("English", "Русский"),
    // Personalization
    "App Icon" to listOf("Default", "Dark", "Gradient", "Mono"),
    // Notifications
    "Quiet hours schedule" to listOf("10 PM – 7 AM", "11 PM – 8 AM", "Midnight – 9 AM", "Off"),
    // Media
    "Streaming quality" to listOf("Auto", "Data saver", "High quality"),
    "Mobile media quality" to listOf("Standard", "Data saver", "High"),
    // Privacy
    "Last Seen & Online" to listOf("Everyone", "My contacts", "Nobody"),
    "Profile Photo" to listOf("Everyone", "My contacts", "Nobody"),
    "About" to listOf("Everyone", "My contacts", "Nobody"),
    "Read Receipts" to listOf("Everyone", "My contacts", "Nobody"),
    "Default disappearing messages" to listOf("Off", "24 hours", "7 days", "90 days"),
    "Who can add me" to listOf("Everyone", "Contacts of contacts", "Nobody"),
    "Content rating" to listOf("Everyone", "Teen", "Mature"),
    "Screen time limit" to listOf("Off", "30 minutes", "1 hour", "2 hours"),
    // Security
    "Auto-lock" to listOf("Immediately", "After 1 minute", "After 5 minutes", "After 1 hour"),
    // Groups
    "Who can send messages" to listOf("All Members", "Admins only"),
)
