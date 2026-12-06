package com.alline.chat

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray

/**
 * Betas this account joined on btw.allinechat.com ("btw on Alline").
 *
 * The server is the authority: /me returns the list and the 'betas' socket
 * event pushes every change, so joining on the web switches the feature on
 * here without a restart. The last known list is kept on disk so a cold start
 * offline doesn't flip features back and forth.
 *
 * Ids match BETAS in server/src/btw.ts.
 */
object Betas {
    const val SEARCH = "search"
    const val RICH_TEXT = "richtext"
    const val UI = "ui"
    const val FIXES = "fixes"

    private var prefs: SharedPreferences? = null
    var joined by mutableStateOf<Set<String>>(emptySet()); private set

    val newSearch: Boolean get() = SEARCH in joined
    val richText: Boolean get() = RICH_TEXT in joined

    fun init(context: Context) {
        if (prefs != null) return
        val p = context.applicationContext.getSharedPreferences("btw_betas", Context.MODE_PRIVATE)
        prefs = p
        joined = p.getStringSet(K_JOINED, emptySet())?.toSet() ?: emptySet()
    }

    fun apply(ids: Collection<String>) {
        val next = ids.toSet()
        val before = joined
        if (next == before) return
        joined = next
        prefs?.edit()?.putStringSet(K_JOINED, next)?.apply()
        // Joining the Richer text field beta is the request to use it.
        if (RICH_TEXT in next && RICH_TEXT !in before) {
            ChatSettings.setToggle(ChatSettings.TITLE_RICH, true)
        }
    }

    /** The 'betas' socket payload: { betas: [ids] }. */
    fun applyJson(data: org.json.JSONObject) {
        val arr: JSONArray = data.optJSONArray("betas") ?: return
        apply((0 until arr.length()).mapNotNull { arr.optString(it).takeIf { s -> s.isNotBlank() } })
    }

    private const val K_JOINED = "joined"
}
