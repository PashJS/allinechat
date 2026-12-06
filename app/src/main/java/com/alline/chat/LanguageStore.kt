package com.alline.chat

import android.app.LocaleManager
import android.content.Context
import android.os.Build
import android.os.LocaleList

/**
 * Applies the user's chosen app language.
 *
 * Android decides which `values-<lang>/strings.xml` to read from the *locale*, not
 * from anything Alline stores — so picking "Русский" has to become a real per-app
 * locale or the setting is decorative.
 *
 * Uses the platform [LocaleManager] (API 33+) rather than AppCompat, because this app
 * has no appcompat dependency and pulling one in for a two-line call is not worth it.
 * Below API 33 the row still persists the choice, but the system has nowhere to put a
 * per-app locale — see [isSupported], which the settings page uses to say so honestly
 * instead of silently doing nothing.
 */
object LanguageStore {

    const val SETTING_TITLE = "App Language"

    /** Application context, so the picker can switch language without one in hand —
     *  same shape as AppTheme and SettingsChoices. */
    private var appContext: Context? = null

    internal fun languageContext(): Context? = appContext

    fun init(context: Context) {
        appContext = context.applicationContext
    }

    /** Display name (shown in its own language) → BCP-47 tag. */
    private val TAGS = mapOf(
        "English" to "en",
        "Русский" to "ru"
    )

    val isSupported: Boolean get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU

    fun tagFor(displayName: String): String = TAGS[displayName] ?: "en"

    fun displayNameFor(tag: String): String =
        TAGS.entries.firstOrNull { it.value == tag.lowercase().substringBefore('-') }?.key ?: "English"

    /** The language Alline is currently displaying. */
    fun current(context: Context): String {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val applied = context.getSystemService(LocaleManager::class.java)
                ?.applicationLocales
                ?.takeIf { !it.isEmpty }
                ?.get(0)
                ?.language
            if (applied != null) return displayNameFor(applied)
        }
        // No per-app override set: Alline is following the system language.
        return displayNameFor(java.util.Locale.getDefault().language)
    }

    /**
     * Switch Alline's language.
     *
     * The system recreates the activity itself, so there is deliberately no manual
     * restart here — doing both produces a visible double-flash.
     */
    fun apply(context: Context, displayName: String) {
        SettingsChoices.set(SETTING_TITLE, displayName)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            DebugState.log("Language", "per-app locale needs Android 13+; stored but not applied")
            return
        }
        val tag = tagFor(displayName)
        runCatching {
            context.getSystemService(LocaleManager::class.java)?.applicationLocales =
                LocaleList.forLanguageTags(tag)
        }.onFailure { DebugState.log("Language", "apply failed: ${it.message}") }
    }
}

/** Context-free wrappers for the settings picker, which has no Context in hand. */
fun LanguageStore.currentLanguage(): String =
    languageContext()?.let { current(it) } ?: SettingsChoices.get(SETTING_TITLE, "English")

fun LanguageStore.selectLanguage(displayName: String) {
    languageContext()?.let { apply(it, displayName) }
        ?: SettingsChoices.set(SETTING_TITLE, displayName)
}
