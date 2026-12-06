package com.alline.chat.miniapp

import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import com.alline.chat.NetworkModule
import io.ktor.client.request.get
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import org.json.JSONArray
import org.json.JSONObject

/**
 * Alline.Music on Android — the host side of the Mini App Music API.
 *
 * The Apple Music catalogue, searched straight from the device (Apple's public
 * search API, no key, no account), the charts through Alline's server (cached
 * there per country), and 30-second previews played here. The Mini App's
 * sandbox never touches the network: it only ever gets plain song objects,
 * the same shape the web host returns.
 *
 * Previews only. Full songs would need the listener's own Apple Music account,
 * which this deliberately does not touch.
 */
object MiniAppMusic {
    private const val ITUNES = "https://itunes.apple.com"

    // Answers kept for a while: the charts change hourly and a search is often
    // repeated (back over a word, tab away and back). Each hit is a request not
    // made — and fewer requests is what keeps Apple from throttling.
    private const val SEARCH_TTL_MS = 10 * 60_000L
    private const val CHART_TTL_MS = 30 * 60_000L
    private val cache = object : LinkedHashMap<String, Pair<Long, String>>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Pair<Long, String>>?) = size > 60
    }

    private fun cached(key: String, ttl: Long): String? = synchronized(cache) {
        cache[key]?.takeIf { System.currentTimeMillis() - it.first < ttl }?.second
    }

    private fun remember(key: String, json: String): String = json.also {
        synchronized(cache) { cache[key] = System.currentTimeMillis() to json }
    }

    /**
     * GET, retried once after a short pause when Apple throttles (403/429), has
     * a moment (5xx) or the connection drops — the "sometimes it doesn't load".
     */
    private suspend fun fetch(url: String): HttpResponse? {
        repeat(2) { attempt ->
            val r = runCatching { NetworkModule.ktorClient.get(url) }.getOrNull()
            val code = r?.status?.value ?: 0
            if (r != null && code < 400) return r
            if (r != null && code in 400..499 && code != 403 && code != 429) return r
            if (attempt == 0) kotlinx.coroutines.delay(700)
        }
        return null
    }

    /** The user's store: their region, falling back to the US one when it has nothing. */
    private fun country(): String =
        java.util.Locale.getDefault().country.lowercase().takeIf { Regex("^[a-z]{2}$").matches(it) } ?: "us"

    private fun limit(options: JSONObject?, default: Int): Int =
        (options?.optInt("limit", default) ?: default).coerceIn(1, 50)

    /** Apple's track → the SDK's AllineSong. */
    private fun song(r: JSONObject): JSONObject? {
        if (r.optString("kind") != "song" || !r.has("trackId")) return null
        val preview = r.optString("previewUrl").takeIf { it.startsWith("https://") }
        return JSONObject().apply {
            put("id", r.optLong("trackId").toString())
            put("title", r.optString("trackName"))
            put("artist", r.optString("artistName"))
            put("album", r.optString("collectionName"))
            put("artwork", r.optString("artworkUrl100").replace(Regex("/\\d+x\\d+bb\\."), "/600x600bb."))
            put("preview", preview ?: JSONObject.NULL)
            put("url", r.optString("trackViewUrl").replace(Regex("[?&]uo=\\d+$"), ""))
            put("durationMs", r.optLong("trackTimeMillis"))
            put("year", r.optString("releaseDate").take(4))
            put("explicit", r.optString("trackExplicitness") == "explicit")
        }
    }

    private suspend fun itunes(path: String, params: Map<String, String>): JSONArray {
        suspend fun run(cc: String): JSONArray {
            val query = (params + ("country" to cc)).entries.joinToString("&") { (k, v) ->
                "$k=${java.net.URLEncoder.encode(v, "UTF-8")}"
            }
            val r = fetch("$ITUNES/$path?$query")
            if (r == null || r.status.value != 200) throw MiniAppMusicError("Apple Music didn't answer. Try again in a moment.")
            val results = JSONObject(r.bodyAsText()).optJSONArray("results") ?: JSONArray()
            val out = JSONArray()
            for (i in 0 until results.length()) song(results.optJSONObject(i) ?: continue)?.let { out.put(it) }
            return out
        }
        val cc = country()
        val list = run(cc)
        return if (list.length() == 0 && cc != "us") run("us") else list
    }

    suspend fun search(query: String, options: JSONObject?): String {
        val term = query.trim().take(100)
        if (term.isEmpty()) return "[]"
        val n = limit(options, 25)
        val key = "s|${country()}|$n|${term.lowercase()}"
        cached(key, SEARCH_TTL_MS)?.let { return it }
        return remember(key, itunes("search", mapOf("term" to term, "entity" to "song", "media" to "music",
            "limit" to n.toString())).toString())
    }

    suspend fun lookup(id: String): String {
        if (!Regex("^\\d{1,20}$").matches(id)) return "null"
        val list = itunes("lookup", mapOf("id" to id, "entity" to "song"))
        return if (list.length() > 0) list.getJSONObject(0).toString() else "null"
    }

    /**
     * The country's most played songs: Apple's chart feed, then one lookup for
     * every song's preview. Straight from the device — no CORS here, unlike the
     * web, which reads the same thing through Alline's /music/charts.
     */
    suspend fun charts(options: JSONObject?): String {
        val n = limit(options, 25)
        val key = "c|${country()}|$n"
        cached(key, CHART_TTL_MS)?.let { return it }
        suspend fun forCountry(cc: String): JSONArray {
            val feed = fetch("https://rss.marketingtools.apple.com/api/v2/$cc/music/most-played/50/songs.json")
            if (feed == null || feed.status.value != 200) return JSONArray()
            val results = JSONObject(feed.bodyAsText()).optJSONObject("feed")?.optJSONArray("results") ?: return JSONArray()
            val ids = (0 until results.length())
                .mapNotNull { results.optJSONObject(it)?.optString("id")?.takeIf { id -> Regex("^\\d{1,20}$").matches(id) } }
                .take(n)
            if (ids.isEmpty()) return JSONArray()
            val look = fetch("$ITUNES/lookup?id=${ids.joinToString(",")}&entity=song&country=$cc")
            if (look == null || look.status.value != 200) return JSONArray()
            val found = JSONObject(look.bodyAsText()).optJSONArray("results") ?: JSONArray()
            val byId = HashMap<String, JSONObject>()
            for (i in 0 until found.length()) song(found.optJSONObject(i) ?: continue)?.let { byId[it.getString("id")] = it }
            return JSONArray().apply { ids.forEach { id -> byId[id]?.let { put(it) } } }
        }
        val cc = country()
        val list = runCatching { forCountry(cc) }.getOrElse { JSONArray() }
        val out = if (list.length() == 0 && cc != "us") forCountry("us") else list
        if (out.length() == 0) throw MiniAppMusicError("Couldn't load the charts. Try again in a moment.")
        return remember(key, out.toString())
    }

    // ── Previews ─────────────────────────────────────────────────────────────

    // ── The player: a queue of previews, played here ────────────────────────
    //
    // Observable, so Alline's own mini player (MiniAppScreen) redraws with it;
    // every change is also pushed to the Mini App ([onState] → Alline.on('music')).

    /** What the player holds. Main thread. */
    data class State(val queue: List<JSONObject>, val index: Int, val playing: Boolean) {
        val song: JSONObject? get() = queue.getOrNull(index)
    }

    var state by androidx.compose.runtime.mutableStateOf(State(emptyList(), -1, false))
        private set

    /** The running Mini App's ear: gets every change as the SDK's AllineMusicState JSON. */
    var onState: ((String) -> Unit)? = null

    private var player: MediaPlayer? = null
    /**
     * Whether [player] has finished preparing. Asking a MediaPlayer for its
     * position or length before then is an error (-38) that fires its error
     * listener — which used to skip every song the moment it began loading.
     */
    private var prepared = false
    private var settle: ((String) -> Unit)? = null

    private fun notifyState(action: String? = null) {
        val st = state
        val json = JSONObject().apply {
            put("song", st.song ?: JSONObject.NULL)
            put("playing", st.playing)
            put("index", st.index)
            put("count", st.queue.size)
            if (action != null) put("action", action)
        }
        onState?.invoke(json.toString())
    }

    /** The mini player was tapped: the Mini App shows the song. */
    fun openCurrent() { if (state.song != null) notifyState("open") }

    /** Where the current preview is, 0..1, for the mini player's progress line. */
    fun progress(): Float {
        val d = durationMs()
        return if (d <= 0) 0f else (positionMs().toFloat() / d).coerceIn(0f, 1f)
    }

    /** Milliseconds played of the current preview; 0 while it loads. */
    fun positionMs(): Int {
        val p = player ?: return 0
        if (!prepared) return 0
        return runCatching { p.currentPosition }.getOrDefault(0)
    }

    /** Length of the current preview; 0 until it has loaded. */
    fun durationMs(): Int {
        val p = player ?: return 0
        if (!prepared) return 0
        return runCatching { p.duration }.getOrDefault(0).coerceAtLeast(0)
    }

    /** Skip to [fraction] (0..1) of the current preview — the progress bar, dragged. */
    fun seekTo(fraction: Float): Boolean {
        val p = player ?: return false
        val d = durationMs()
        if (d <= 0) return false
        runCatching { p.seekTo((fraction.coerceIn(0f, 1f) * d).toInt()) }
        return true
    }

    /** Apple's own audio only: a Mini App can't point the player anywhere else. */
    internal fun isApplePreview(url: String): Boolean = runCatching {
        val u = Uri.parse(url)
        u.scheme == "https" && (u.host.orEmpty().endsWith(".itunes.apple.com") || u.host.orEmpty().endsWith(".mzstatic.com"))
    }.getOrDefault(false)

    internal fun isApplePage(url: String): Boolean = runCatching {
        val u = Uri.parse(url)
        val host = u.host.orEmpty()
        u.scheme == "https" && (host == "music.apple.com" || host.endsWith(".music.apple.com") ||
            host == "itunes.apple.com" || host.endsWith(".itunes.apple.com"))
    }.getOrDefault(false)

    /**
     * Play [song]'s preview — and, given a queue (the list it was tapped in),
     * carry on through it. [done] gets "ended" when the queue runs out, or
     * "stopped" when it is stopped, replaced by another play, or the Mini App
     * closes. Main thread only.
     */
    fun play(song: JSONObject?, options: JSONObject?, done: (String) -> Unit) {
        if (song == null || !isApplePreview(song.optString("preview"))) throw MiniAppMusicError("This song has no preview.")
        val raw = options?.optJSONArray("queue")
        val list = ArrayList<JSONObject>()
        if (raw != null) for (i in 0 until minOf(raw.length(), 200)) {
            val o = raw.optJSONObject(i) ?: continue
            if (isApplePreview(o.optString("preview"))) list += o
        }
        var at = list.indexOfFirst { it.optString("id") == song.optString("id") }
        if (at < 0) { list.clear(); list += song; at = 0 }
        // A new play replaces the old session: its promise resolves "stopped".
        settle?.let { s -> settle = null; s("stopped") }
        settle = done
        state = State(list, at, true)
        startCurrent()
    }

    private fun startCurrent() {
        releasePlayer()
        val song = state.song ?: run { finish("ended"); return }
        val p = MediaPlayer()
        player = p
        prepared = false
        state = state.copy(playing = true)
        notifyState()
        fun advance(why: String) {
            if (player !== p) return
            if (state.index < state.queue.size - 1) {
                state = state.copy(index = state.index + 1)
                startCurrent()
            } else finish(why)
        }
        p.setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                .build()
        )
        p.setOnPreparedListener {
            if (player !== p) return@setOnPreparedListener
            prepared = true
            if (state.playing) it.start()
        }
        p.setOnCompletionListener { advance("ended") }
        p.setOnErrorListener { _, _, _ -> advance("stopped"); true }
        try {
            p.setDataSource(song.optString("preview"))
            p.prepareAsync()
        } catch (_: Exception) {
            advance("stopped")
        }
    }

    private fun releasePlayer() {
        val p = player ?: return
        player = null
        val wasPrepared = prepared
        prepared = false
        if (wasPrepared) runCatching { p.stop() }
        runCatching { p.release() }
    }

    /** Playback is over: clear the queue, tell the Mini App, settle its play(). */
    private fun finish(why: String): Boolean {
        releasePlayer()
        val had = state.queue.isNotEmpty()
        state = State(emptyList(), -1, false)
        notifyState()
        settle?.let { s -> settle = null; s(why) }
        return had
    }

    fun pause(): Boolean {
        val p = player ?: return false
        if (!state.playing) return false
        if (prepared) runCatching { if (p.isPlaying) p.pause() }
        state = state.copy(playing = false)
        notifyState()
        return true
    }

    fun resume(): Boolean {
        val p = player ?: return false
        if (state.playing) return false
        state = state.copy(playing = true)
        // Still loading: the prepared listener starts it, now that playing is true.
        if (prepared) runCatching { p.start() }
        notifyState()
        return true
    }

    fun next(): Boolean {
        if (state.index < 0 || state.index >= state.queue.size - 1) return false
        state = state.copy(index = state.index + 1)
        startCurrent()
        return true
    }

    /** Like every player: a few seconds in, back to the start of this song. */
    fun previous(): Boolean {
        val p = player
        val pos = positionMs()
        if (p != null && prepared && pos > 3000) { runCatching { p.seekTo(0) }; return true }
        if (state.index > 0) {
            state = state.copy(index = state.index - 1)
            startCurrent()
            return true
        }
        if (p != null && prepared) { runCatching { p.seekTo(0) }; return true }
        return false
    }

    /** Stop everything. True if something was loaded. Main thread only. */
    fun stop(): Boolean = finish("stopped")

    /** Open the song in Apple Music (the app if installed, else the web page). */
    fun open(context: Context, song: JSONObject?): Boolean {
        val url = song?.optString("url").orEmpty()
        if (!isApplePage(url)) throw MiniAppMusicError("This song has no Apple Music link.")
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        return true
    }
}

class MiniAppMusicError(message: String) : RuntimeException(message)
