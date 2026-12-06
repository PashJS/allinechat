package com.alline.chat

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch

/** Server-side visibility prefs (Settings → Privacy → WHO CAN SEE). */
@kotlinx.serialization.Serializable
data class PrivacyPrefs(
    val lastSeen: String = "Everyone",
    val profilePhoto: String = "Everyone",
    val about: String = "Everyone",
    val readReceipts: String = "Everyone",
    val silenceUnknown: Boolean = false
)

/**
 * Everything behind **Settings → Privacy**.
 *
 * Split by where the setting is actually enforced, because that determines
 * what it can promise:
 *
 *  - **Server-side** ([prefs]) — audience rules for presence, profile photo,
 *    About and read receipts, plus silencing unknown senders. These have to
 *    live on the server: a client that merely *hides* a peer's last-seen has
 *    still been told it, and a peer running a patched client would ignore any
 *    client-side request to withhold. The server never sends what you've
 *    hidden in the first place.
 *  - **Device-local** (the rest) — App Lock, screenshot blocking, recents
 *    hiding, incognito keyboard, call relaying, key-change alerts. These are
 *    properties of *this phone*, so a local pref is the right home.
 *
 * Compose-observable throughout so [MainActivity] can react instantly (e.g.
 * apply FLAG_SECURE the moment "Block screenshots" flips).
 */
object PrivacySettings {
    private const val PREFS = "alline_privacy"

    // ── Device-local ─────────────────────────────────────────────────────────
    /** Block screenshots + screen recording (FLAG_SECURE). */
    var blockScreenshots by mutableStateOf(false); private set
    /** Blank this app's thumbnail in the recents/app-switcher list. */
    var hideRecentsPreview by mutableStateOf(true); private set
    /** Ask the keyboard not to learn what's typed (no personalised learning). */
    var incognitoKeyboard by mutableStateOf(false); private set
    /** Force calls through a TURN relay so peers never learn your IP. */
    var relayCalls by mutableStateOf(false); private set
    /** Warn when a contact's device set changes (possible new/replaced device). */
    var keyChangeAlerts by mutableStateOf(true); private set
    /** Minutes of background before App Lock re-locks. 0 = immediately. */
    var autoLockMinutes by mutableStateOf(1); private set

    // ── Server-side ──────────────────────────────────────────────────────────
    var prefs by mutableStateOf(PrivacyPrefs()); private set

    private var store: SharedPreferences? = null

    fun init(context: Context) {
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        store = p
        blockScreenshots = p.getBoolean(K_BLOCK_SS, false)
        hideRecentsPreview = p.getBoolean(K_HIDE_RECENTS, true)
        incognitoKeyboard = p.getBoolean(K_INCOGNITO_KB, false)
        relayCalls = p.getBoolean(K_RELAY_CALLS, false)
        keyChangeAlerts = p.getBoolean(K_KEY_ALERTS, true)
        autoLockMinutes = p.getInt(K_AUTOLOCK, 1)
    }

    fun setScreenshotBlock(value: Boolean) {
        blockScreenshots = value
        store?.edit()?.putBoolean(K_BLOCK_SS, value)?.apply()
    }

    fun setLocalToggle(title: String, value: Boolean) {
        val e = store?.edit() ?: return
        when (title) {
            TITLE_BLOCK_SS -> { blockScreenshots = value; e.putBoolean(K_BLOCK_SS, value) }
            TITLE_HIDE_RECENTS -> { hideRecentsPreview = value; e.putBoolean(K_HIDE_RECENTS, value) }
            TITLE_INCOGNITO_KB -> { incognitoKeyboard = value; e.putBoolean(K_INCOGNITO_KB, value) }
            TITLE_RELAY_CALLS -> { relayCalls = value; e.putBoolean(K_RELAY_CALLS, value) }
            TITLE_KEY_ALERTS -> { keyChangeAlerts = value; e.putBoolean(K_KEY_ALERTS, value) }
            else -> return
        }
        e.apply()
    }

    fun chooseAutoLock(label: String) {
        autoLockMinutes = AUTO_LOCK_OPTIONS.indexOf(label).let { i ->
            if (i < 0) autoLockMinutes else AUTO_LOCK_MINUTES[i]
        }
        store?.edit()?.putInt(K_AUTOLOCK, autoLockMinutes)?.apply()
    }

    fun autoLockLabel(): String {
        val i = AUTO_LOCK_MINUTES.indexOf(autoLockMinutes)
        return if (i >= 0) AUTO_LOCK_OPTIONS[i] else "After 1 minute"
    }

    fun localToggleSeed(): Map<String, Boolean> = mapOf(
        TITLE_BLOCK_SS to blockScreenshots,
        TITLE_HIDE_RECENTS to hideRecentsPreview,
        TITLE_INCOGNITO_KB to incognitoKeyboard,
        TITLE_RELAY_CALLS to relayCalls,
        TITLE_KEY_ALERTS to keyChangeAlerts
    )

    // ── Server sync ──────────────────────────────────────────────────────────

    suspend fun refresh() {
        NetworkModule.getPrivacy()?.let { prefs = it }
    }

    /**
     * Applies an audience change optimistically then persists. Reverts on
     * failure so the UI can never claim a privacy setting is in force when the
     * server didn't accept it — the one place where a silent failure would be
     * genuinely dangerous.
     */
    suspend fun chooseAudience(field: String, value: String): Boolean {
        val previous = prefs
        prefs = when (field) {
            TITLE_LAST_SEEN -> prefs.copy(lastSeen = value)
            TITLE_PROFILE_PHOTO -> prefs.copy(profilePhoto = value)
            TITLE_ABOUT -> prefs.copy(about = value)
            TITLE_READ_RECEIPTS -> prefs.copy(readReceipts = value)
            else -> return false
        }
        val saved = NetworkModule.setPrivacy(prefs)
        if (saved == null) { prefs = previous; return false }
        prefs = saved
        return true
    }

    /**
     * Fire-and-forget wrapper for the option-picker, whose `onSelect` is
     * synchronous. Owns its own scope so the write survives the picker page
     * being dismissed mid-flight — [chooseAudience] still reverts on failure,
     * and [saveFailed] lets any open screen surface that.
     */
    private val scope = kotlinx.coroutines.CoroutineScope(
        kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO
    )
    var saveFailed by mutableStateOf(false)

    fun chooseAudienceAsync(field: String, value: String) {
        scope.launch {
            saveFailed = !chooseAudience(field, value)
        }
    }

    suspend fun setSilenceUnknown(value: Boolean): Boolean {
        val previous = prefs
        prefs = prefs.copy(silenceUnknown = value)
        val saved = NetworkModule.setPrivacy(prefs)
        if (saved == null) { prefs = previous; return false }
        prefs = saved
        return true
    }

    fun audienceFor(title: String): String = when (title) {
        TITLE_LAST_SEEN -> prefs.lastSeen
        TITLE_PROFILE_PHOTO -> prefs.profilePhoto
        TITLE_ABOUT -> prefs.about
        TITLE_READ_RECEIPTS -> prefs.readReceipts
        else -> "Everyone"
    }

    fun clear() { prefs = PrivacyPrefs() }

    // ── Titles (shared with the settings page + HomeScreen wiring) ───────────
    const val TITLE_LAST_SEEN = "Last Seen & Online"
    const val TITLE_PROFILE_PHOTO = "Profile Photo"
    const val TITLE_ABOUT = "About"
    const val TITLE_READ_RECEIPTS = "Read Receipts"
    const val TITLE_SILENCE_UNKNOWN = "Silence unknown senders"
    const val TITLE_BLOCKED = "Blocked contacts"
    const val TITLE_VERIFY = "Verify security code"
    const val TITLE_KEY_ALERTS = "Key change alerts"
    const val TITLE_RELAY_CALLS = "Relay all calls"
    const val TITLE_APP_LOCK = "App Lock"
    const val TITLE_AUTOLOCK = "Auto-lock"
    const val TITLE_HIDE_RECENTS = "Hide preview in app switcher"
    const val TITLE_BLOCK_SS = "Block screenshots"
    const val TITLE_INCOGNITO_KB = "Incognito keyboard"

    val AUDIENCES = listOf("Everyone", "Contacts", "Nobody")
    val AUTO_LOCK_OPTIONS = listOf("Immediately", "After 1 minute", "After 5 minutes", "After 15 minutes", "After 1 hour")
    private val AUTO_LOCK_MINUTES = listOf(0, 1, 5, 15, 60)

    private const val K_BLOCK_SS = "block_screenshots"
    private const val K_HIDE_RECENTS = "hide_recents"
    private const val K_INCOGNITO_KB = "incognito_kb"
    private const val K_RELAY_CALLS = "relay_calls"
    private const val K_KEY_ALERTS = "key_change_alerts"
    private const val K_AUTOLOCK = "autolock_minutes"
}
