package com.alline.chat

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * Store behind **Settings → Security**.
 *
 * [maxEncryption] is the only value here the server owns — it drives the wire
 * format and the single-device rule, so the client mirrors it rather than
 * deciding it. Everything else is a property of this install.
 */
object SecuritySettings {
    private var prefs: SharedPreferences? = null

    /**
     * Server-authoritative. Seeded from `/me` on login and after any change.
     * When on, outgoing messages use the [E2EEncrypt.MARKER_MAX] cascade and
     * the account is pinned to one device.
     */
    var maxEncryption by mutableStateOf(false); private set

    /** Block sending to a contact whose device keys haven't been verified. */
    var requireKeyVerification by mutableStateOf(false); private set

    /** Sign out + clear local caches after repeated App Lock failures. */
    var autoWipeOnFailedUnlock by mutableStateOf(false); private set

    fun init(context: Context) {
        if (prefs != null) return
        val p = context.applicationContext.getSharedPreferences("security_settings", Context.MODE_PRIVATE)
        prefs = p
        requireKeyVerification = p.getBoolean(TITLE_REQUIRE_VERIFY, false)
        autoWipeOnFailedUnlock = p.getBoolean(TITLE_AUTOWIPE, false)
        maxEncryption = p.getBoolean(K_MAX_ENC, false)
    }

    /** Apply the server's verdict (from `/me` or the toggle endpoint). */
    fun applyMaxEncryption(value: Boolean) {
        maxEncryption = value
        prefs?.edit()?.putBoolean(K_MAX_ENC, value)?.apply()
    }

    fun setToggle(title: String, value: Boolean) {
        val e = prefs?.edit() ?: return
        when (title) {
            TITLE_REQUIRE_VERIFY -> { requireKeyVerification = value; e.putBoolean(title, value) }
            TITLE_AUTOWIPE -> { autoWipeOnFailedUnlock = value; e.putBoolean(title, value) }
            else -> return
        }
        e.apply()
    }

    fun toggleSeed(): Map<String, Boolean> = mapOf(
        TITLE_REQUIRE_VERIFY to requireKeyVerification,
        TITLE_AUTOWIPE to autoWipeOnFailedUnlock,
        TITLE_MAX_ENC to maxEncryption
    )

    fun clear() { maxEncryption = false }

    /**
     * Whether the cascade can actually be built on this device. Below Android 9
     * there is no second cipher family in the platform provider, so the row is
     * shown disabled with the reason rather than silently degrading to AES
     * twice — which would look identical to the user and buy nothing.
     */
    val maxEncryptionAvailable: Boolean get() = E2EEncrypt.maxEncryptionSupported

    const val TITLE_MAX_ENC = "Maximum encryption"
    const val TITLE_REQUIRE_VERIFY = "Require key verification"
    const val TITLE_AUTOWIPE = "Auto-wipe on failed unlock"
    const val TITLE_CHANGE_PW = "Change password"
    const val TITLE_RECOVERY_EMAIL = "Recovery email"
    const val TITLE_ENCRYPTION_KEYS = "Encryption keys"
    const val TITLE_ACTIVE_SESSIONS = "Active sessions"
    const val TITLE_LINKED_DEVICES = "Linked devices"
    const val TITLE_LOGIN_ALERTS = "Login alerts"
    const val TITLE_CHECKUP = "Security checkup"

    private const val K_MAX_ENC = "maxEncryption"
}
