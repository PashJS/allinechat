package com.alline.chat

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * Persistent, reactive store behind **Settings → Media Controlling**.
 *
 * Every control here changes real playback behaviour:
 *
 *  - autoplay / start-muted / loop are read by [CachedVideoPlayer] and the
 *    fullscreen viewer,
 *  - playback speed, continuous playback, raise-to-listen and background audio
 *    are read by the voice-message bubble in ChatScreen,
 *  - GIF animation is a Coil decoder that is only registered when the toggle
 *    is on (see MainActivity's ImageLoader).
 *
 * Mirrors the [DataSettings] / [CallSettings] pattern: SharedPreferences-backed,
 * Compose snapshot state, initialised once from MainActivity.
 */
object MediaSettings {
    private var prefs: SharedPreferences? = null

    // ── Autoplay ─────────────────────────────────────────────────────────────
    var autoplayVideos by mutableStateOf(true); private set
    var autoplayGifs by mutableStateOf(true); private set
    var startMuted by mutableStateOf(true); private set

    // ── Voice messages ───────────────────────────────────────────────────────
    var playbackSpeed by mutableStateOf(1f); private set
    var continuousPlayback by mutableStateOf(true); private set
    var raiseToListen by mutableStateOf(true); private set

    // ── Video ────────────────────────────────────────────────────────────────
    var loopShortVideos by mutableStateOf(false); private set

    // ── Playback ─────────────────────────────────────────────────────────────
    var backgroundAudio by mutableStateOf(false); private set

    fun init(context: Context) {
        if (prefs != null) return
        val p = context.applicationContext.getSharedPreferences("media_settings", Context.MODE_PRIVATE)
        prefs = p
        autoplayVideos = p.getBoolean(TITLE_AUTOPLAY_VIDEO, true)
        autoplayGifs = p.getBoolean(TITLE_AUTOPLAY_GIF, true)
        startMuted = p.getBoolean(TITLE_START_MUTED, true)
        continuousPlayback = p.getBoolean(TITLE_CONTINUOUS, true)
        raiseToListen = p.getBoolean(TITLE_RAISE, true)
        loopShortVideos = p.getBoolean(TITLE_LOOP, false)
        backgroundAudio = p.getBoolean(TITLE_BG_AUDIO, false)
        playbackSpeed = p.getFloat(TITLE_SPEED, 1f)
    }

    fun toggleSeed(): Map<String, Boolean> = mapOf(
        TITLE_AUTOPLAY_VIDEO to autoplayVideos,
        TITLE_AUTOPLAY_GIF to autoplayGifs,
        TITLE_START_MUTED to startMuted,
        TITLE_CONTINUOUS to continuousPlayback,
        TITLE_RAISE to raiseToListen,
        TITLE_LOOP to loopShortVideos,
        TITLE_BG_AUDIO to backgroundAudio
    )

    fun sliderSeed(): Map<String, Float> = mapOf(TITLE_SPEED to playbackSpeed)

    fun setToggle(title: String, value: Boolean) {
        val e = prefs?.edit() ?: return
        when (title) {
            TITLE_AUTOPLAY_VIDEO -> { autoplayVideos = value; e.putBoolean(title, value) }
            TITLE_AUTOPLAY_GIF -> { autoplayGifs = value; e.putBoolean(title, value) }
            TITLE_START_MUTED -> { startMuted = value; e.putBoolean(title, value) }
            TITLE_CONTINUOUS -> { continuousPlayback = value; e.putBoolean(title, value) }
            TITLE_RAISE -> { raiseToListen = value; e.putBoolean(title, value) }
            TITLE_LOOP -> { loopShortVideos = value; e.putBoolean(title, value) }
            TITLE_BG_AUDIO -> { backgroundAudio = value; e.putBoolean(title, value) }
            else -> return
        }
        e.apply()
    }

    fun setSlider(title: String, value: Float) {
        if (title != TITLE_SPEED) return
        // Snapped to tenths — the same precision the row's "%.1fx" label
        // renders. Snapping coarser (quarters) would let the label read 1.1x
        // while playback actually ran at 1.25x, since the label formats the
        // slider's raw position rather than the stored value.
        playbackSpeed = (Math.round(value * 10f) / 10f).coerceIn(0.5f, 2f)
        prefs?.edit()?.putFloat(TITLE_SPEED, playbackSpeed)?.apply()
    }

    /** "Short" for the loop rule. Anything under this replays automatically. */
    const val SHORT_VIDEO_MS = 30_000L

    const val TITLE_AUTOPLAY_VIDEO = "Autoplay videos"
    const val TITLE_AUTOPLAY_GIF = "Autoplay GIFs"
    const val TITLE_START_MUTED = "Start videos muted"
    const val TITLE_SPEED = "Playback speed"
    const val TITLE_CONTINUOUS = "Continuous playback"
    const val TITLE_RAISE = "Raise to listen"
    const val TITLE_LOOP = "Loop short videos"
    const val TITLE_BG_AUDIO = "Background audio"
}

/**
 * Applies Media Controlling → "Autoplay GIFs" to a Coil request.
 *
 * The ImageLoader registers the animated decoder once at startup, but the user
 * can flip this toggle at any time — so the switch is applied per request.
 * Forcing [coil.decode.BitmapFactoryDecoder] for this one request makes Coil
 * decode a single still frame instead of an animated drawable; the loader's
 * own decoder list is untouched for everything else.
 */
fun coil.request.ImageRequest.Builder.applyGifPolicy(): coil.request.ImageRequest.Builder =
    if (MediaSettings.autoplayGifs) this
    else decoderFactory(coil.decode.BitmapFactoryDecoder.Factory())

/**
 * Coordinates voice-message playback across bubbles.
 *
 * Two jobs a single bubble can't do alone:
 *  - **Only one voice note plays at a time.** Starting one stops whatever else
 *    was playing, which is what every messenger does and what people expect.
 *  - **Continuous playback** — when one finishes, the next voice note in the
 *    thread starts. That needs thread order, which only ChatScreen knows, and
 *    a play handle, which only the bubble owns; this object holds both.
 */
object VoicePlaybackBus {
    /** Voice-message ids in thread order — published by ChatScreen. */
    private var order: List<String> = emptyList()
    private val handles = mutableMapOf<String, VoiceHandle>()

    class VoiceHandle(val play: () -> Unit, val stop: () -> Unit)

    fun publishOrder(ids: List<String>) { order = ids }

    fun register(id: String, handle: VoiceHandle) { handles[id] = handle }
    fun unregister(id: String) { handles.remove(id) }

    /** Called when a bubble starts — silences every other one. */
    fun noteStarted(id: String) {
        handles.forEach { (otherId, h) -> if (otherId != id) h.stop() }
    }

    /**
     * Called when a bubble reaches the end. Advances to the next voice note in
     * the thread if Continuous playback is on and that bubble is still
     * composed — scrolled far off-screen it won't be, and we simply stop
     * rather than force the list to jump.
     */
    fun noteFinished(id: String) {
        if (!MediaSettings.continuousPlayback) return
        val i = order.indexOf(id)
        if (i < 0) return
        for (j in i + 1 until order.size) {
            val next = handles[order[j]] ?: continue
            next.play()
            return
        }
    }
}
