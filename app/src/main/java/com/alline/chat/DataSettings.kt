package com.alline.chat

import android.content.Context
import android.content.SharedPreferences
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File
import java.util.concurrent.atomic.AtomicLong

/**
 * Persistent, reactive store behind **Settings → Data & Storage**.
 *
 * Every control on that page reads and writes through here, and each one is
 * wired to real behaviour:
 *
 *  - auto-download toggles gate media fetches in [NetworkModule]'s OkHttp
 *    interceptor, so they apply everywhere at once instead of at each call site
 *  - "Use less data for calls" caps the camera capture format in
 *    [WebRtcCallManager]
 *  - network counters are incremented by that same interceptor
 *  - cache size / clearing operate on the real on-disk cache
 *
 * Mirrors the [ChatSettings] pattern: SharedPreferences-backed, Compose
 * snapshot state, initialised once from MainActivity.
 */
object DataSettings {
    private var prefs: SharedPreferences? = null
    private var appContext: Context? = null

    // ── Auto-download on Wi-Fi ──
    // ON  = fetch this media type automatically on ANY connection
    // OFF = only on unmetered (Wi-Fi); on mobile data it isn't downloaded
    var autoPhotos by mutableStateOf(true); private set
    var autoVideos by mutableStateOf(true); private set
    var autoVoice by mutableStateOf(true); private set
    var autoDocuments by mutableStateOf(false); private set

    // ── Network ──
    var lessDataForCalls by mutableStateOf(false); private set

    /** Lifetime bytes over our own API/media host. Persisted periodically
     *  rather than on every packet — this is a counter, not an audit log. */
    private val sent = AtomicLong(0)
    private val received = AtomicLong(0)
    var bytesSent by mutableStateOf(0L); private set
    var bytesReceived by mutableStateOf(0L); private set
    var countingSince by mutableStateOf(0L); private set

    fun init(context: Context) {
        if (prefs != null) return
        appContext = context.applicationContext
        val p = context.applicationContext.getSharedPreferences("data_settings", Context.MODE_PRIVATE)
        prefs = p
        autoPhotos = p.getBoolean(K_PHOTOS, autoPhotos)
        autoVideos = p.getBoolean(K_VIDEOS, autoVideos)
        autoVoice = p.getBoolean(K_VOICE, autoVoice)
        autoDocuments = p.getBoolean(K_DOCS, autoDocuments)
        lessDataForCalls = p.getBoolean(K_LESSDATA, lessDataForCalls)
        bytesSent = p.getLong(K_SENT, 0L); sent.set(bytesSent)
        bytesReceived = p.getLong(K_RECV, 0L); received.set(bytesReceived)
        countingSince = p.getLong(K_SINCE, 0L)
        if (countingSince == 0L) {
            countingSince = System.currentTimeMillis()
            p.edit().putLong(K_SINCE, countingSince).apply()
        }
    }

    /** Titles match the controls on the "storage" settings page so
     *  SettingsDetailScreen can seed and persist generically. */
    fun toggleSeed(): Map<String, Boolean> = mapOf(
        TITLE_PHOTOS to autoPhotos,
        TITLE_VIDEOS to autoVideos,
        TITLE_VOICE to autoVoice,
        TITLE_DOCS to autoDocuments,
        TITLE_LESSDATA to lessDataForCalls,
    )

    fun setToggle(title: String, value: Boolean) {
        val p = prefs
        when (title) {
            TITLE_PHOTOS -> { autoPhotos = value; p?.edit()?.putBoolean(K_PHOTOS, value)?.apply() }
            TITLE_VIDEOS -> { autoVideos = value; p?.edit()?.putBoolean(K_VIDEOS, value)?.apply() }
            TITLE_VOICE -> { autoVoice = value; p?.edit()?.putBoolean(K_VOICE, value)?.apply() }
            TITLE_DOCS -> { autoDocuments = value; p?.edit()?.putBoolean(K_DOCS, value)?.apply() }
            TITLE_LESSDATA -> { lessDataForCalls = value; p?.edit()?.putBoolean(K_LESSDATA, value)?.apply() }
        }
    }

    // ── Connection policy ────────────────────────────────────────────────────

    /** True when the active connection is unmetered (Wi-Fi/Ethernet). Falls
     *  back to "unmetered" if we can't tell, so an unknown network never
     *  silently blocks the user's media. */
    fun onUnmetered(): Boolean {
        val cm = appContext?.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return true
        return try {
            val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return true
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
        } catch (_: Exception) { true }
    }

    /**
     * Should a media URL be fetched right now? Called from the OkHttp
     * interceptor for every request to our media routes.
     *
     * On an unmetered connection everything downloads. On mobile data, a type
     * whose toggle is OFF is withheld — which is exactly what the
     * "auto-download on Wi-Fi" section promises.
     */
    fun allowMediaFetch(path: String): Boolean {
        if (onUnmetered()) return true
        return when {
            path.startsWith("/images/") || path.startsWith("/avatars/") -> autoPhotos
            path.startsWith("/videos/") -> autoVideos
            path.startsWith("/audio/") -> autoVoice
            path.startsWith("/files/") -> autoDocuments
            else -> true          // API calls are never gated
        }
    }

    // ── Counters ─────────────────────────────────────────────────────────────

    fun addTraffic(up: Long, down: Long) {
        if (up <= 0 && down <= 0) return
        val s = sent.addAndGet(up)
        val r = received.addAndGet(down)
        bytesSent = s
        bytesReceived = r
        // Persist at most every ~512 KB of movement.
        if ((s + r) - lastPersisted > 512 * 1024) {
            lastPersisted = s + r
            prefs?.edit()?.putLong(K_SENT, s)?.putLong(K_RECV, r)?.apply()
        }
    }
    private var lastPersisted = 0L

    fun resetTraffic() {
        sent.set(0); received.set(0)
        bytesSent = 0; bytesReceived = 0
        countingSince = System.currentTimeMillis()
        prefs?.edit()?.putLong(K_SENT, 0)?.putLong(K_RECV, 0)
            ?.putLong(K_SINCE, countingSince)?.apply()
    }

    // ── Cache ────────────────────────────────────────────────────────────────

    private fun dirSize(f: File?): Long {
        if (f == null || !f.exists()) return 0L
        return try {
            if (f.isFile) f.length()
            else f.listFiles()?.sumOf { dirSize(it) } ?: 0L
        } catch (_: Exception) { 0L }
    }

    /** Bytes currently held in the app's caches (Coil images, ExoPlayer media,
     *  OkHttp responses) — everything under cacheDir plus the external cache. */
    fun cacheBytes(): Long {
        val c = appContext ?: return 0L
        return dirSize(c.cacheDir) + dirSize(c.externalCacheDir)
    }

    /** Delete the caches. Safe: these are re-downloadable copies, never the
     *  user's own data. Returns the number of bytes freed. */
    fun clearCache(): Long {
        val c = appContext ?: return 0L
        val before = cacheBytes()
        try { c.cacheDir?.listFiles()?.forEach { it.deleteRecursively() } } catch (_: Exception) {}
        try { c.externalCacheDir?.listFiles()?.forEach { it.deleteRecursively() } } catch (_: Exception) {}
        return (before - cacheBytes()).coerceAtLeast(0L)
    }

    const val TITLE_PHOTOS = "Photos"
    const val TITLE_VIDEOS = "Videos"
    const val TITLE_VOICE = "Voice messages"
    const val TITLE_DOCS = "Documents"
    const val TITLE_LESSDATA = "Use less data for calls"

    private const val K_PHOTOS = "autoPhotos"
    private const val K_VIDEOS = "autoVideos"
    private const val K_VOICE = "autoVoice"
    private const val K_DOCS = "autoDocs"
    private const val K_LESSDATA = "lessDataCalls"
    private const val K_SENT = "bytesSent"
    private const val K_RECV = "bytesReceived"
    private const val K_SINCE = "countingSince"
}
