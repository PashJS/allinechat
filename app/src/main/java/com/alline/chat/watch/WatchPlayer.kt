package com.alline.chat.watch

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.SurfaceView
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONObject

/** One snapshot of a player, refreshed a few times a second. */
data class PlayerState(
    val positionSec: Double = 0.0,
    val durationSec: Double = 0.0,
    val playing: Boolean = false,
    val buffering: Boolean = true,
    val ready: Boolean = false,
    val ended: Boolean = false,
    val error: String? = null,
    /** width / height of the picture, once known. */
    val aspect: Float = 16f / 9f,
    val rate: Float = 1f,
)

/**
 * What WatchTogether needs from a player — nothing more. The sync engine and
 * the UI never know whether a video is native or YouTube.
 *
 * Neither implementation shows ANY interface of its own: every control on
 * screen is ours, drawn over the picture by WatchScreen.
 */
interface WatchPlayer {
    val state: StateFlow<PlayerState>
    /** The freshest position, read directly rather than from the last poll. */
    fun positionNow(): Double
    fun play()
    fun pause()
    fun seekTo(seconds: Double)
    fun setRate(rate: Float)
    /**
     * Echo safety. While voice chat is live on a loudspeaker, the video's sound
     * is played through the voice-communication path, so the phone's echo
     * canceller removes it from the microphone — otherwise every friend hears
     * the movie twice, a second late. With headphones it plays as normal media.
     */
    fun setEchoSafe(on: Boolean) {}
    /** 0..1 — the video steps back while a friend is talking (see WatchManager's duck). */
    fun setVolume(level: Float) {}
    @Composable fun Render(modifier: Modifier)
    fun release()
}

// ─── Native: ExoPlayer ──────────────────────────────────────────────────────

class ExoWatchPlayer(context: Context, url: String) : WatchPlayer {
    private val main = Handler(Looper.getMainLooper())
    private val _state = MutableStateFlow(PlayerState())
    override val state: StateFlow<PlayerState> = _state
    private var released = false
    private var echoSafe = false

    // ExoPlayer's default waits for 2.5 s of video before playing after a seek,
    // and 5 s after a stall: seconds a guest spends frozen while the host plays
    // on. Half a second is enough to start; the rest keeps loading behind it.
    val exo: ExoPlayer = ExoPlayer.Builder(context.applicationContext)
        .setLoadControl(
            androidx.media3.exoplayer.DefaultLoadControl.Builder()
                .setBufferDurationsMs(/* min */ 15_000, /* max */ 50_000, /* to start */ 500, /* after a stall */ 1_000)
                .build()
        )
        .build().apply {
        setMediaItem(MediaItem.fromUri(url))
        playWhenReady = false
        setAudioAttributes(attributes(false), /* handleAudioFocus = */ false)
        addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                android.util.Log.w("WatchTogether", "exo error ${error.errorCodeName}", error)
                _state.value = _state.value.copy(error = friendlyError(error), buffering = false)
            }
            override fun onVideoSizeChanged(videoSize: VideoSize) {
                if (videoSize.width > 0 && videoSize.height > 0) {
                    val a = videoSize.width * videoSize.pixelWidthHeightRatio / videoSize.height
                    _state.value = _state.value.copy(aspect = a)
                }
            }
            override fun onPlaybackStateChanged(state: Int) {
                android.util.Log.i("WatchTogether", "exo state=$state")
            }
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                android.util.Log.i("WatchTogether", "exo playWhenReady=$playWhenReady reason=$reason")
            }
            override fun onPlaybackSuppressionReasonChanged(reason: Int) {
                android.util.Log.i("WatchTogether", "exo suppressed=$reason")
            }
            override fun onEvents(player: Player, events: Player.Events) = poll()
        })
        prepare()
    }

    private val ticker = object : Runnable {
        override fun run() {
            if (released) return
            poll()
            main.postDelayed(this, 200)
        }
    }

    init { main.post(ticker) }

    private fun poll() {
        if (released) return
        val dur = exo.duration.takeIf { it != C.TIME_UNSET && it > 0 }?.div(1000.0) ?: 0.0
        _state.value = _state.value.copy(
            positionSec = exo.currentPosition / 1000.0,
            durationSec = dur,
            playing = exo.isPlaying,
            buffering = exo.playbackState == Player.STATE_BUFFERING,
            ready = exo.playbackState == Player.STATE_READY || exo.playbackState == Player.STATE_ENDED,
            ended = exo.playbackState == Player.STATE_ENDED,
            rate = exo.playbackParameters.speed,
        )
    }

    private fun attributes(voice: Boolean) = AudioAttributes.Builder()
        .setUsage(if (voice) C.USAGE_VOICE_COMMUNICATION else C.USAGE_MEDIA)
        .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
        .build()

    override fun positionNow() = if (released) 0.0 else exo.currentPosition / 1000.0
    override fun play() { if (!released) { if (exo.playbackState == Player.STATE_ENDED) exo.seekTo(0); exo.play() } }
    override fun pause() { if (!released) exo.pause() }
    override fun seekTo(seconds: Double) { if (!released) exo.seekTo((seconds.coerceAtLeast(0.0) * 1000).toLong()) }
    override fun setRate(rate: Float) { if (!released) exo.playbackParameters = PlaybackParameters(rate) }
    override fun setVolume(level: Float) { if (!released) exo.volume = level.coerceIn(0f, 1f) }
    override fun setEchoSafe(on: Boolean) {
        if (released || on == echoSafe) return
        echoSafe = on
        exo.setAudioAttributes(attributes(on), false)
    }

    @Composable
    override fun Render(modifier: Modifier) {
        AndroidView(
            modifier = modifier,
            factory = { ctx -> SurfaceView(ctx).also { exo.setVideoSurfaceView(it) } },
            onRelease = { view -> exo.clearVideoSurfaceView(view) },
        )
    }

    override fun release() {
        if (released) return
        released = true
        main.removeCallbacks(ticker)
        exo.release()
    }

    private fun friendlyError(e: PlaybackException): String = when (e.errorCode) {
        PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS -> "The video’s server refused to play it"
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT -> "Couldn’t reach the video — check your connection"
        PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
        PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED -> "This phone can’t play that video format"
        else -> "The video couldn’t be played"
    }
}

// ─── YouTube: the official embed, with all of its own interface hidden ──────

/**
 * YouTube's IFrame player in a WebView — the only permitted way to play
 * YouTube — with `controls=0` and the frame made untouchable (CSS
 * pointer-events: none), so every tap lands on OUR controls above it and
 * YouTube's own chrome never appears under a finger.
 */
@SuppressLint("SetJavaScriptEnabled")
class YouTubeWatchPlayer(context: Context, private val videoId: String) : WatchPlayer {
    private val main = Handler(Looper.getMainLooper())
    private val _state = MutableStateFlow(PlayerState(aspect = 16f / 9f))
    override val state: StateFlow<PlayerState> = _state
    private var released = false
    private var ready = false
    /** Commands issued before the player was ready, replayed once it is. */
    private val pending = mutableListOf<String>()
    @Volatile private var lastTime = 0.0

    private val web: WebView = WebView(context).apply {
        layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        setBackgroundColor(android.graphics.Color.BLACK)
        isHorizontalScrollBarEnabled = false
        isVerticalScrollBarEnabled = false
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.mediaPlaybackRequiresUserGesture = false
        webChromeClient = object : WebChromeClient() {
            override fun onConsoleMessage(m: android.webkit.ConsoleMessage): Boolean {
                android.util.Log.i("WatchTogether", "yt console ${m.messageLevel()}: ${m.message()}")
                return true
            }
        }
        webViewClient = WebViewClient()
        addJavascriptInterface(Bridge(), "AllineYT")
        // The base URL is the embed's origin. YouTube now refuses embeds that
        // arrive with no referrer (error 152/153), which is what a bare
        // loadData() sends.
        loadDataWithBaseURL("https://allinechat.com/", page(videoId), "text/html", "utf-8", null)
    }

    private inner class Bridge {
        @JavascriptInterface fun ready(duration: Double) = main.post {
            android.util.Log.i("WatchTogether", "yt ready dur=$duration pending=$pending")
            ready = true
            _state.value = _state.value.copy(ready = true, buffering = false, durationSec = duration)
            pending.forEach { js(it) }
            pending.clear()
        }
        @JavascriptInterface fun state(code: Int) = main.post {
            // -1 unstarted, 0 ended, 1 playing, 2 paused, 3 buffering, 5 cued
            android.util.Log.i("WatchTogether", "yt state=$code")
            _state.value = _state.value.copy(
                playing = code == 1,
                buffering = code == 3,
                ended = code == 0,
            )
        }
        @JavascriptInterface fun time(t: Double, d: Double, rate: Double) {
            lastTime = t
            main.post {
                _state.value = _state.value.copy(positionSec = t, durationSec = if (d > 0) d else _state.value.durationSec, rate = rate.toFloat())
            }
        }
        @JavascriptInterface fun error(code: Int) = main.post {
            android.util.Log.w("WatchTogether", "yt error=$code")
            _state.value = _state.value.copy(buffering = false, error = when (code) {
                101, 150 -> "The owner of this video doesn’t allow it to be played outside YouTube"
                100 -> "This YouTube video was removed or made private"
                152, 153 -> "YouTube refused to play this video here"
                else -> "YouTube couldn’t play this video"
            })
        }
    }

    private fun js(call: String) {
        if (released) return
        if (!ready) { pending += call; return }
        web.evaluateJavascript(call, null)
    }

    override fun positionNow() = lastTime
    override fun play() = js("wt_play()")
    override fun pause() = js("wt_pause()")
    override fun seekTo(seconds: Double) {
        lastTime = seconds
        js("wt_seek(${seconds.coerceAtLeast(0.0)})")
    }
    override fun setRate(rate: Float) = js("wt_rate($rate)")
    override fun setVolume(level: Float) {
        // Not queued like the other commands: only the latest level matters.
        if (!released && ready) web.evaluateJavascript("wt_vol(${(level.coerceIn(0f, 1f) * 100).toInt()})", null)
    }

    @Composable
    override fun Render(modifier: Modifier) {
        AndroidView(modifier = modifier, factory = {
            (web.parent as? ViewGroup)?.removeView(web)
            web
        })
    }

    override fun release() {
        if (released) return
        released = true
        main.post {
            (web.parent as? ViewGroup)?.removeView(web)
            web.stopLoading()
            web.loadUrl("about:blank")
            web.destroy()
        }
    }

    private fun page(id: String): String {
        val vid = JSONObject.quote(id)
        return """
<!doctype html><html><head>
<meta name="viewport" content="width=device-width,initial-scale=1,maximum-scale=1,user-scalable=no">
<style>
  html,body{margin:0;padding:0;width:100%;height:100%;background:#000;overflow:hidden}
  /* Untouchable: every tap belongs to Alline's controls drawn above. */
  #p{position:absolute;top:0;left:0;width:100%;height:100%;border:0;pointer-events:none}
</style></head><body>
<div id="p"></div>
<script>
var player=null, rate=1;
function onYouTubeIframeAPIReady(){
  player=new YT.Player('p',{
    videoId:$vid, width:'100%', height:'100%',
    playerVars:{controls:0,disablekb:1,fs:0,rel:0,iv_load_policy:3,playsinline:1,
                modestbranding:1,cc_load_policy:0,enablejsapi:1,
                origin:'https://allinechat.com',widget_referrer:'https://allinechat.com'},
    events:{
      onReady:function(){ AllineYT.ready(player.getDuration()||0); },
      onStateChange:function(e){ AllineYT.state(e.data); },
      onError:function(e){ AllineYT.error(e.data); },
      onPlaybackRateChange:function(e){ rate=e.data; }
    }
  });
}
function wt_play(){ if(player) player.playVideo(); }
function wt_pause(){ if(player) player.pauseVideo(); }
function wt_seek(s){ if(player) player.seekTo(s,true); }
function wt_vol(v){ if(player && player.setVolume) player.setVolume(v); }
function wt_rate(r){
  if(!player) return;
  /* YouTube accepts quarter steps only; nudges are done with seeks instead. */
  var q=Math.max(0.25,Math.min(2,Math.round(r*4)/4)); player.setPlaybackRate(q);
}
setInterval(function(){
  if(player && player.getCurrentTime){
    AllineYT.time(player.getCurrentTime()||0, player.getDuration()||0, rate);
  }
},250);
</script>
<script src="https://www.youtube.com/iframe_api"></script>
</body></html>
""".trimIndent()
    }
}

fun createWatchPlayer(context: Context, media: WatchMedia): WatchPlayer =
    if (media.isYouTube) YouTubeWatchPlayer(context, media.src) else ExoWatchPlayer(context, media.src)
