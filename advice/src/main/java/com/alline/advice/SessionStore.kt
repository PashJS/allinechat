package com.alline.advice

import android.content.Context
import android.os.Build
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

/**
 * Holds the staff token. Encrypted at rest (not plain SharedPreferences like
 * the consumer app uses for most things) because this single credential can
 * read and reply to every user's support thread — worth the extra step for
 * something with that much reach on a phone that could be lost.
 */
object SessionStore {
    private const val PREFS = "advice_session"
    private const val KEY_TOKEN = "token"

    private var prefs: android.content.SharedPreferences? = null

    var token by mutableStateOf<String?>(null); private set

    fun init(context: Context) {
        if (prefs != null) return
        val masterKey = MasterKey.Builder(context)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        val p = EncryptedSharedPreferences.create(
            context, PREFS, masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
        prefs = p
        token = p.getString(KEY_TOKEN, null)
    }

    fun save(t: String) {
        token = t
        prefs?.edit()?.putString(KEY_TOKEN, t)?.apply()
    }

    fun clear() {
        token = null
        prefs?.edit()?.remove(KEY_TOKEN)?.apply()
    }

    /** A stable-ish label so multiple logged-in phones are distinguishable server-side. */
    fun deviceLabel(): String = "${Build.MANUFACTURER} ${Build.MODEL}".trim().ifBlank { "Android device" }
}
