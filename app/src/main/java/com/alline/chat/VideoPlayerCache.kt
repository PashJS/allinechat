package com.alline.chat

import android.content.Context
import android.view.Surface
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory

/**
 * One process-lifetime ExoPlayer wrapped behind a small "surface in / surface out"
 * API. The underlying player is created once per URL, prepared asynchronously, and
 * thereafter stays alive across viewer dismiss/reopen cycles — the host swaps its
 * `Surface` in and out as the `TextureView` mounts and unmounts, but the player's
 * buffered data, seek position, and prepared state are preserved.
 *
 * Migrated from `android.media.MediaPlayer` to `ExoPlayer` (media3) so the HTTP
 * leg goes through [NetworkModule.sharedOkHttp]. MediaPlayer used its native C++
 * HTTP stack which bypasses every Java-side hook — including our pinned-DNS
 * resolver — so media URLs hung on stale router/ISP DNS for the entire
 * propagation window after a domain migration. ExoPlayer's HTTP comes from a
 * supplied DataSource factory, which we point at OkHttp.
 *
 * Public API (isPrepared, duration, videoWidth/Height, play/pause/seekTo,
 * setSurface) is unchanged so the viewer composables don't need any edits.
 */
@OptIn(UnstableApi::class)
class CachedVideoPlayer internal constructor(
    appContext: Context,
    val url: String
) {
    private val player: ExoPlayer

    @Volatile var isPrepared: Boolean = false
        private set
    @Volatile var duration: Int = 0
        private set
    @Volatile var videoWidth: Int = 0
        private set
    @Volatile var videoHeight: Int = 0
        private set
    @Volatile var hasError: Boolean = false
        private set
    @Volatile var isCompleted: Boolean = false
        private set

    private val initStartMs = System.currentTimeMillis()

    private val playerListener = object : Player.Listener {
        override fun onPlaybackStateChanged(playbackState: Int) {
            when (playbackState) {
                Player.STATE_READY -> {
                    if (!isPrepared) {
                        isPrepared = true
                        duration = player.duration
                            .takeIf { it > 0 }
                            ?.toInt()
                            ?: 0
                        val sz = player.videoSize
                        if (sz.width > 0) videoWidth = sz.width
                        if (sz.height > 0) videoHeight = sz.height
                        DebugState.log(
                            "VideoCache",
                            "onPrepared after ${System.currentTimeMillis() - initStartMs}ms (dur=$duration)"
                        )
                        // Duration is only known now, and the loop rule depends
                        // on it — so the policy is applied here, not in init.
                        applyLoopPolicy()
                    }
                    // STATE_READY also fires when buffering completes mid-playback;
                    // keep `isCompleted` honest in that case.
                    if (player.currentPosition < player.duration - 250) {
                        isCompleted = false
                    }
                }
                Player.STATE_ENDED -> {
                    isCompleted = true
                }
                Player.STATE_BUFFERING -> {
                    DebugState.log("VideoCache", "buffering @${System.currentTimeMillis() - initStartMs}ms")
                }
                Player.STATE_IDLE -> {
                    // Pre-prepare or after release / reset.
                }
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            DebugState.log(
                "VideoCache",
                "ExoPlayer error ${error.errorCodeName}: ${error.message}"
            )
            hasError = true
        }

        override fun onVideoSizeChanged(videoSize: VideoSize) {
            if (videoSize.width > 0 && videoSize.height > 0) {
                videoWidth = videoSize.width
                videoHeight = videoSize.height
            }
        }
    }

    init {
        DebugState.log("VideoCache", "init player url=$url")

        // OkHttp-backed HTTP data source — uses the same client (with
        // pinned-DNS resolver) that ktor + socket.io use. Bearer token
        // is carried as a default request property so the server's
        // auth gate accepts the fetch.
        val authHeaders = NetworkModule.getAuthToken()
            ?.let { mapOf("Authorization" to "Bearer $it") }
            .orEmpty()
        val httpFactory = OkHttpDataSource.Factory(NetworkModule.sharedOkHttp)
            .setDefaultRequestProperties(authHeaders)
        val sourceFactory = DefaultMediaSourceFactory(appContext)
            .setDataSourceFactory(httpFactory)

        player = ExoPlayer.Builder(appContext)
            .setMediaSourceFactory(sourceFactory)
            .build()

        player.addListener(playerListener)
        player.repeatMode = Player.REPEAT_MODE_OFF
        player.playWhenReady = false
        // Media Controlling → "Start videos muted". Read once here rather than
        // on every play() so an unmute the user performs inside the viewer
        // isn't undone the next time playback resumes.
        player.volume = if (MediaSettings.startMuted) 0f else 1f
        player.setMediaItem(MediaItem.fromUri(url))
        player.prepare()
    }

    /** Media Controlling → "Start videos muted" — the viewer's mute button. */
    var isMuted: Boolean
        get() = runCatching { player.volume == 0f }.getOrDefault(false)
        set(value) { runCatching { player.volume = if (value) 0f else 1f } }

    /**
     * Media Controlling → "Loop short videos". Applied once the duration is
     * known (it isn't at construction time), so the rule can actually consult
     * the length rather than looping everything.
     */
    private fun applyLoopPolicy() {
        runCatching {
            val shouldLoop = MediaSettings.loopShortVideos &&
                duration > 0 && duration <= MediaSettings.SHORT_VIDEO_MS
            player.repeatMode = if (shouldLoop) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
        }
    }

    /**
     * Attach (or detach with null) the rendering surface. ExoPlayer
     * handles the threading correctly — calls are forwarded to its
     * internal playback thread — so we don't need the elaborate
     * synchronous-attach / async-detach dance the old MediaPlayer
     * wrapper had.
     */
    fun setSurface(surface: Surface?) {
        runCatching { player.setVideoSurface(surface) }
    }

    /** Resume from current position, or restart from 0 if playback had finished. */
    fun play() {
        runCatching {
            if (isCompleted) {
                player.seekTo(0)
                isCompleted = false
            }
            player.playWhenReady = true
        }
    }

    /** Force-restart from frame 0 regardless of current state. Used by the replay button. */
    fun restart() {
        runCatching {
            player.seekTo(0)
            isCompleted = false
            player.playWhenReady = true
        }
    }

    fun pause() {
        runCatching { player.playWhenReady = false }
    }

    val isPlaying: Boolean
        get() = runCatching { player.isPlaying }.getOrDefault(false)

    val currentPosition: Int
        get() = runCatching { player.currentPosition.toInt() }.getOrDefault(0)

    fun seekTo(ms: Int) {
        runCatching {
            player.seekTo(ms.toLong())
            // A scrub back from the end implicitly leaves the "ended" state —
            // the user expects the play button back, not the replay icon.
            if (isCompleted && ms < duration - 250) isCompleted = false
        }
    }

    internal fun release() {
        runCatching { player.removeListener(playerListener) }
        runCatching { player.release() }
    }
}

/**
 * Session-scoped LRU registry of [CachedVideoPlayer]s, keyed by absolute video URL.
 * On `get(url)` an existing prepared player is returned if one is available; otherwise
 * a new player is constructed and added to the cache. The cache evicts the least-
 * recently used entry once it grows past `MAX_SIZE` so a long chat session doesn't
 * leak a player per video the user ever opened.
 *
 * The cache holds `applicationContext` only, so it doesn't pin any Activity.
 */
object VideoPlayerCache {
    /**
     * Cap on prepared `MediaPlayer` instances in memory. Sized for the pager-swipe
     * scenario: `HorizontalPager` keeps the current page + a neighbour on each side
     * composed, so 3 slots can disappear immediately to the active viewer. Combined
     * with users swiping back and forth across 5–8 recent attachments, 4 evicts the
     * very things they're navigating between. 12 covers a realistic working set
     * (~25–35 MB resident) without trapping the cache. Bump again if a debug dump
     * still shows MISSes for URLs that were just opened.
     */
    private const val MAX_SIZE = 12
    private val cache = LinkedHashMap<String, CachedVideoPlayer>()

    @Synchronized
    fun get(context: Context, url: String): CachedVideoPlayer {
        val existing = cache.remove(url)
        if (existing != null && !existing.hasError) {
            cache[url] = existing  // move to MRU end
            DebugState.log(
                "VideoCache",
                "HIT url=$url prepared=${existing.isPrepared} pos=${existing.currentPosition}"
            )
            return existing
        }
        if (existing != null) {
            DebugState.log("VideoCache", "EVICT errored player for $url")
            existing.release()
        } else {
            DebugState.log("VideoCache", "MISS url=$url (cacheSize=${cache.size})")
        }

        val fresh = CachedVideoPlayer(context.applicationContext, url)
        cache[url] = fresh

        // Evict LRU entries past the cap.
        while (cache.size > MAX_SIZE) {
            val it = cache.entries.iterator()
            val oldest = it.next()
            it.remove()
            DebugState.log("VideoCache", "LRU evict ${oldest.key}")
            oldest.value.release()
        }
        return fresh
    }

    /** Whether a prepared (non-errored) player for this URL is in the cache. */
    @Synchronized
    fun contains(url: String): Boolean {
        val p = cache[url] ?: return false
        return !p.hasError
    }

    /**
     * Fire-and-forget warm-up. Called from `VideoMessageBubble`'s `LaunchedEffect`
     * the moment the bubble enters composition — by the time the user actually
     * taps the play badge the player is already prepared (or close to it) and
     * `FullscreenVideoViewer` opens with `isPrepared = true` immediately.
     */
    fun preload(context: Context, url: String) {
        if (url.isBlank()) return
        get(context, url)
    }

    @Synchronized
    fun clear() {
        cache.values.forEach { it.release() }
        cache.clear()
    }
}
