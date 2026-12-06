package com.alline.chat.miniapp

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.alline.chat.MiniAppPackage
import com.alline.chat.NetworkModule
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import org.json.JSONObject

/**
 * The developer's own work-in-progress Mini App, pushed from the VS Code extension.
 *
 * Deliberately separate from [MiniAppCatalog]: a catalogue entry is reviewed,
 * versioned and shipped in assets, while this is unreviewed code that changes
 * every time its author hits save. It is fetched per account, held in memory
 * only, and shown in the chat list with a Debug badge so it can never be
 * mistaken for a published app.
 *
 * Nothing is cached to disk. If the account signs out or the push is withdrawn,
 * it is simply gone on next launch — which is what you want from a debug build.
 */
object DebugMiniAppStore {

    /** The current build, or null when this account has not pushed one. */
    var app by mutableStateOf<MiniAppPackage?>(null)
        private set

    /** Store subtitle for the chat row — the developer's own tagline. */
    var tagline by mutableStateOf("")
        private set

    /** Fetch whatever this account has pushed. Safe to call on every resume. */
    suspend fun refresh() {
        val token = NetworkModule.getAuthToken() ?: run { clear(); return }
        runCatching {
            val res: HttpResponse = NetworkModule.ktorClient.get(
                "${NetworkModule.getServerUrl()}/dev/v1/debug-app"
            ) { header("Authorization", "Bearer $token") }
            JSONObject(res.bodyAsText())
        }.onSuccess { apply(it) }.onFailure { /* offline — keep what we have */ }
    }

    /**
     * Apply a `{ app: {...} }` payload, from either the fetch or the live
     * `debug_app` socket event. One parser for both, so a pushed build looks
     * identical however it arrived.
     */
    fun apply(payload: JSONObject) {
        val obj = payload.optJSONObject("app") ?: run { clear(); return }
        val manifestJson = obj.optJSONObject("manifest")?.toString() ?: run { clear(); return }
        val bundle = obj.optString("bundle")
        if (bundle.isBlank()) { clear(); return }
        val manifest = JSONObject(manifestJson)
        val permissions = manifest.optJSONArray("permissions")?.let { arr ->
            (0 until arr.length()).mapNotNull { arr.optString(it).takeIf(String::isNotBlank) }.toSet()
        } ?: emptySet()
        tagline = manifest.optString("tagline")
            .ifBlank { manifest.optString("description").take(60) }
        app = MiniAppPackage(
            manifestJson = manifestJson,
            appId = manifest.optString("id", "debug"),
            name = manifest.optString("name", "Untitled Mini App"),
            permissions = permissions,
            bundle = bundle
        )
    }

    fun clear() {
        app = null
        tagline = ""
    }
}
