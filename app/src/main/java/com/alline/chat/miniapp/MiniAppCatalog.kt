package com.alline.chat.miniapp

import android.content.Context
import com.alline.chat.NetworkModule
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import org.json.JSONObject

/**
 * What Mini Apps exist, and which ones the user has added.
 *
 * Phase 0 reads the catalogue out of assets. Phase 4 replaces [available] with the
 * server's review-approved registry — everything else here (installed set, metadata
 * shape, the store screens) stays exactly as it is, which is why the rest of the app
 * only ever talks to this object and never to the asset folder.
 */
data class MiniAppEntry(
    val id: String,
    val name: String,
    val version: String,
    val description: String,
    /** Short line under the name in the store, e.g. the App Store's subtitle. */
    val tagline: String,
    val permissions: Set<String>,
    /** Asset-relative icon, if the developer shipped one. */
    val icon: String?,
    /** Asset-relative preview screenshots, in the order the developer chose. */
    val screenshots: List<String>,
    /** Average rating out of 5, or null when nothing has been rated yet. */
    val rating: Double?,
    val ratingCount: Int,
    val category: String,
    /** Store slug. Assets use the file name; server apps use the catalog's. */
    val slug: String = id,
    /** True when this came from the server rather than from assets. */
    val remote: Boolean = false
)

object MiniAppCatalog {

    private const val PREFS = "alline_miniapps"
    private const val KEY_INSTALLED = "installed"
    private const val DIR = "miniapps/examples"

    /**
     * Every Mini App this build can run.
     *
     * Enumerated from the assets directory rather than hardcoded, so dropping in a
     * new `<id>.json` + `<id>.js` pair is genuinely all it takes — no Kotlin edit.
     */
    fun available(context: Context): List<MiniAppEntry> = runCatching {
        val assets = context.assets
        (assets.list(DIR) ?: emptyArray())
            .filter { it.endsWith(".json") }
            .mapNotNull { file -> parse(context, file.removeSuffix(".json")) }
    }.getOrDefault(emptyList()).let { bundled ->
        // A reviewed server build replaces the bundled copy of the same app.
        val serverIds = remote.map { it.id }.toSet()
        (bundled.filterNot { it.id in serverIds } + remote).sortedBy { it.name.lowercase() }
    }

    /**
     * Approved Mini Apps from the server, merged into the store.
     *
     * Held in memory for the process: the Discover page reads it on every
     * recomposition, and the catalogue changes when a reviewer accepts an app,
     * not second to second. [refresh] is what goes to the network.
     */
    @Volatile
    private var remote: List<MiniAppEntry> = emptyList()

    suspend fun refresh() {
        val fetched = runCatching {
            val res: io.ktor.client.statement.HttpResponse =
                NetworkModule.ktorClient.get("${NetworkModule.getServerUrl()}/miniapps/index.json")
            val arr = JSONObject(res.bodyAsText()).optJSONArray("apps") ?: return@runCatching emptyList()
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val id = o.optString("id").takeIf { it.isNotBlank() } ?: return@mapNotNull null
                MiniAppEntry(
                    id = id,
                    name = o.optString("name", id),
                    version = o.optString("version", "1.0.0"),
                    description = o.optString("description"),
                    tagline = o.optString("tagline").ifBlank { o.optString("description").take(60) },
                    permissions = emptySet(),   // declared in the manifest, read at launch
                    icon = o.optString("icon").takeIf { it.isNotBlank() }?.let { p ->
                        if (p.startsWith("/")) NetworkModule.getServerUrl() + p else p
                    },
                    screenshots = emptyList(),
                    rating = if (o.isNull("rating")) null else o.optDouble("rating"),
                    ratingCount = o.optInt("ratingCount", 0),
                    category = o.optString("category", "Utilities"),
                    slug = o.optString("slug", id),
                    remote = true
                )
            }
        }.getOrNull() ?: return
        remote = fetched
    }

    /**
     * The id this build knows an app by. Bundled apps go by their file name
     * ("music"), the rest of the platform by the manifest's id
     * ("com.alline.music") — a song card names the app the second way, so a
     * manifest id is translated to the bundled file that carries it.
     */
    fun localId(context: Context, id: String): String = runCatching {
        val assets = context.assets
        val files = (assets.list(DIR) ?: emptyArray()).filter { it.endsWith(".json") }
        if ("$id.json" in files) return@runCatching id
        files.firstOrNull { file ->
            runCatching {
                JSONObject(assets.open("$DIR/$file").bufferedReader().use { it.readText() }).optString("id") == id
            }.getOrDefault(false)
        }?.removeSuffix(".json") ?: id
    }.getOrDefault(id)

    /** A server app the store is offering, by id. */
    fun remoteById(id: String): MiniAppEntry? = remote.find { it.id == id }

    fun byId(context: Context, id: String): MiniAppEntry? = parse(context, id) ?: remoteById(id)

    private fun parse(context: Context, id: String): MiniAppEntry? = runCatching {
        val raw = context.assets.open("$DIR/$id.json").bufferedReader().use { it.readText() }
        val m = JSONObject(raw)
        MiniAppEntry(
            id = id,
            name = m.optString("name", id),
            version = m.optString("version", "1.0.0"),
            description = m.optString("description"),
            tagline = m.optString("tagline").ifBlank { m.optString("description").take(60) },
            permissions = m.optJSONArray("permissions")?.let { arr ->
                (0 until arr.length()).mapNotNull { arr.optString(it).takeIf(String::isNotBlank) }.toSet()
            } ?: emptySet(),
            icon = m.optString("icon").takeIf { it.isNotBlank() },
            screenshots = m.optJSONArray("screenshots")?.let { arr ->
                (0 until arr.length()).mapNotNull { arr.optString(it).takeIf(String::isNotBlank) }
            } ?: emptyList(),
            // Ratings come from the server (Phase 4). Absent, not invented — a store
            // that shows made-up stars is worse than one that admits it has none.
            rating = if (m.has("rating")) m.optDouble("rating") else null,
            ratingCount = m.optInt("ratingCount", 0),
            category = m.optString("category", "Utilities")
        )
    }.getOrNull()

    /** Coil can load these directly. */
    fun assetUri(file: String): String =
        if (file.startsWith("http") || file.startsWith("data:") || file.startsWith("file:")) file
        else "file:///android_asset/miniapps/media/$file"

    // ── Installed set ────────────────────────────────────────────────────────

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun installed(context: Context): Set<String> =
        prefs(context).getStringSet(KEY_INSTALLED, emptySet()) ?: emptySet()

    fun isInstalled(context: Context, id: String): Boolean = id in installed(context)

    fun install(context: Context, id: String) {
        prefs(context).edit().putStringSet(KEY_INSTALLED, installed(context) + id).apply()
        touch(context, id)
    }

    /**
     * When the app was last got or opened. Its row in Chats sorts by this, the
     * way a conversation sorts by its last message — so an app you just added
     * or used is up with your recent chats, not under all of them.
     */
    fun touch(context: Context, id: String) {
        prefs(context).edit().putLong("used_$id", System.currentTimeMillis()).apply()
    }

    /** [touch]'s time as the same ISO-8601 the server stamps messages with, or "" if never. */
    fun lastUsed(context: Context, id: String): String {
        val ms = prefs(context).getLong("used_$id", 0L)
        if (ms <= 0L) return ""
        return java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", java.util.Locale.US)
            .apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }
            .format(java.util.Date(ms))
    }

    fun uninstall(context: Context, id: String) {
        prefs(context).edit().putStringSet(KEY_INSTALLED, installed(context) - id).apply()
    }
}
