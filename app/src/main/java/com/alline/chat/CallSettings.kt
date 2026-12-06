package com.alline.chat

import android.content.Context
import android.content.SharedPreferences
import android.media.AudioManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * Persistent, reactive store behind **Settings → Calls & Video**.
 *
 * Every control maps to something real:
 *
 *  - the three audio toggles become WebRTC `MediaConstraints` on the audio
 *    source (`googNoiseSuppression`, `googEchoCancellation`, `googAutoGainControl`)
 *  - "Audio output" drives `AudioManager` routing when a call starts
 *  - "HD video" / "Video quality" / "Low-data mode" pick the camera capture
 *    ladder in [WebRtcCallManager]
 *  - "Default camera" and "Start calls with video off" set the initial capture
 *    state
 *  - "Mirror front camera" flips the local preview
 *  - ringtone + haptics are read by the incoming-call UI
 *  - "Who can call me" is enforced SERVER-side; the client only edits it
 *
 * Mirrors the [ChatSettings] / [DataSettings] pattern.
 */
object CallSettings {
    private var prefs: SharedPreferences? = null

    // ── Audio processing ──
    var noiseSuppression by mutableStateOf(true); private set
    var echoCancellation by mutableStateOf(true); private set
    var autoGainControl by mutableStateOf(true); private set
    /** "Automatic" | "Speaker" | "Earpiece" */
    var audioOutput by mutableStateOf("Automatic"); private set

    // ── Video ──
    var hdVideo by mutableStateOf(true); private set
    var mirrorFrontCamera by mutableStateOf(true); private set
    var startWithVideoOff by mutableStateOf(false); private set
    /** "Front" | "Back" */
    var defaultCamera by mutableStateOf("Front"); private set
    /** "Auto" | "Low" | "Medium" | "High" */
    var videoQuality by mutableStateOf("Auto"); private set

    // ── Ringtone & haptics ──
    /** "Alline" | "Classic" | "Chime" | "Pulse" | "Silent" */
    var ringtone by mutableStateOf("Classic"); private set
    var ringtoneVibration by mutableStateOf(true); private set
    var vibrateOnConnect by mutableStateOf(false); private set

    // ── Privacy (server-enforced) ──
    /** "Everyone" | "My contacts" | "Nobody" */
    var whoCanCall by mutableStateOf("Everyone"); private set

    private var appContext: Context? = null

    /**
     * The sound an incoming call rings with: "Alline" is the app's own ringtone
     * (res/raw/alline_ringtone, made in design/ringtone), "Silent" is none, and
     * the rest ring with the phone's ringtone (or the one picked under
     * Notifications). Read by the incoming-call screen and the calls channel.
     */
    fun ringtoneUri(context: Context): android.net.Uri? {
        init(context)
        return when (ringtone) {
            "Silent" -> null
            "Alline" -> android.net.Uri.parse("android.resource://${context.packageName}/${R.raw.alline_ringtone}")
            else -> NotificationSettings.callRingtone(context)
        }
    }

    /** The calls channel carries the ringtone, so a new choice rebuilds it. */
    private fun ringtoneChanged() {
        appContext?.let { Notifications.rebuildChannels(it) }
    }

    fun init(context: Context) {
        if (prefs != null) return
        appContext = context.applicationContext
        val p = context.applicationContext.getSharedPreferences("call_settings", Context.MODE_PRIVATE)
        prefs = p
        noiseSuppression = p.getBoolean(K_NS, noiseSuppression)
        echoCancellation = p.getBoolean(K_EC, echoCancellation)
        autoGainControl = p.getBoolean(K_AGC, autoGainControl)
        audioOutput = p.getString(K_OUT, audioOutput) ?: audioOutput
        hdVideo = p.getBoolean(K_HD, hdVideo)
        mirrorFrontCamera = p.getBoolean(K_MIRROR, mirrorFrontCamera)
        startWithVideoOff = p.getBoolean(K_VIDEOOFF, startWithVideoOff)
        defaultCamera = p.getString(K_CAM, defaultCamera) ?: defaultCamera
        videoQuality = p.getString(K_QUALITY, videoQuality) ?: videoQuality
        ringtone = p.getString(K_RING, ringtone) ?: ringtone
        ringtoneVibration = p.getBoolean(K_RINGVIB, ringtoneVibration)
        vibrateOnConnect = p.getBoolean(K_CONNVIB, vibrateOnConnect)
        whoCanCall = p.getString(K_WHO, whoCanCall) ?: whoCanCall
    }

    fun toggleSeed(): Map<String, Boolean> = mapOf(
        TITLE_NS to noiseSuppression,
        TITLE_EC to echoCancellation,
        TITLE_AGC to autoGainControl,
        TITLE_HD to hdVideo,
        TITLE_MIRROR to mirrorFrontCamera,
        TITLE_VIDEOOFF to startWithVideoOff,
        TITLE_LOWDATA to DataSettings.lessDataForCalls,
        TITLE_RINGVIB to ringtoneVibration,
        TITLE_CONNVIB to vibrateOnConnect,
    )

    fun setToggle(title: String, v: Boolean) {
        val p = prefs
        when (title) {
            TITLE_NS -> { noiseSuppression = v; p?.edit()?.putBoolean(K_NS, v)?.apply() }
            TITLE_EC -> { echoCancellation = v; p?.edit()?.putBoolean(K_EC, v)?.apply() }
            TITLE_AGC -> { autoGainControl = v; p?.edit()?.putBoolean(K_AGC, v)?.apply() }
            TITLE_HD -> { hdVideo = v; p?.edit()?.putBoolean(K_HD, v)?.apply() }
            TITLE_MIRROR -> { mirrorFrontCamera = v; p?.edit()?.putBoolean(K_MIRROR, v)?.apply() }
            TITLE_VIDEOOFF -> { startWithVideoOff = v; p?.edit()?.putBoolean(K_VIDEOOFF, v)?.apply() }
            // Shares one source of truth with Data & Storage → "Use less data
            // for calls": two switches for the same behaviour must never
            // disagree, so both read and write the same stored value.
            TITLE_LOWDATA -> DataSettings.setToggle(DataSettings.TITLE_LESSDATA, v)
            TITLE_RINGVIB -> { ringtoneVibration = v; p?.edit()?.putBoolean(K_RINGVIB, v)?.apply() }
            TITLE_CONNVIB -> { vibrateOnConnect = v; p?.edit()?.putBoolean(K_CONNVIB, v)?.apply() }
        }
    }

    /** Cycles the multi-choice rows — the settings page uses tap-to-cycle Nav
     *  rows rather than a picker sheet, matching Appearance / Bubble Style. */
    fun cycle(title: String) {
        val p = prefs
        when (title) {
            TITLE_OUT -> {
                audioOutput = next(audioOutput, OUTPUTS); p?.edit()?.putString(K_OUT, audioOutput)?.apply()
            }
            TITLE_CAM -> {
                defaultCamera = next(defaultCamera, CAMERAS); p?.edit()?.putString(K_CAM, defaultCamera)?.apply()
            }
            TITLE_QUALITY -> {
                videoQuality = next(videoQuality, QUALITIES); p?.edit()?.putString(K_QUALITY, videoQuality)?.apply()
            }
            TITLE_RING -> {
                ringtone = next(ringtone, RINGTONES); p?.edit()?.putString(K_RING, ringtone)?.apply()
                ringtoneChanged()
            }
        }
    }

    /** Set a multi-choice row directly, from the picker page. */
    fun choose(title: String, value: String) {
        val p = prefs
        when (title) {
            TITLE_OUT -> { audioOutput = value; p?.edit()?.putString(K_OUT, value)?.apply() }
            TITLE_CAM -> { defaultCamera = value; p?.edit()?.putString(K_CAM, value)?.apply() }
            TITLE_QUALITY -> { videoQuality = value; p?.edit()?.putString(K_QUALITY, value)?.apply() }
            TITLE_RING -> { ringtone = value; p?.edit()?.putString(K_RING, value)?.apply(); ringtoneChanged() }
        }
    }

    private fun next(current: String, options: List<String>): String {
        val i = options.indexOf(current)
        return options[(if (i < 0) 0 else i + 1) % options.size]
    }

    fun chooseWhoCanCall(value: String) {
        whoCanCall = value
        prefs?.edit()?.putString(K_WHO, value)?.apply()
    }

    // ── Consumed by the call stack ───────────────────────────────────────────

    /**
     * Camera capture ladder, best-first. WebRtcCallManager walks it and keeps
     * the first format that actually produces frames.
     *
     * Low-data mode wins over everything (it exists to stop burning data), then
     * an explicit quality choice, then the HD toggle.
     */
    fun captureLadder(): List<Triple<Int, Int, Int>> {
        // Battery → Battery saver (or the phone's own Low Power Mode, when
        // "Match Low Power Mode" is on) outranks every quality preference:
        // encoding and radio time on a video call is the single biggest thing
        // this app can do to a battery.
        // Saving power must not make the call unwatchable: 320x240 on a phone
        // screen is a smear. qHD at 24 fps still saves most of the encoding cost.
        if (BatterySettings.powerSaving) {
            return listOf(Triple(1280, 720, 24), Triple(960, 540, 24), Triple(640, 480, 24))
        }
        if (DataSettings.lessDataForCalls) {
            return listOf(Triple(320, 240, 15), Triple(320, 240, 24), Triple(640, 480, 15))
        }
        return when (videoQuality) {
            "Low" -> listOf(Triple(320, 240, 24), Triple(640, 480, 24))
            "Medium" -> listOf(Triple(640, 480, 30), Triple(320, 240, 24))
            "High" -> hdLadder()
            else ->                       // "Auto" — follow the HD toggle
                if (hdVideo) hdLadder()
                else listOf(Triple(640, 480, 30), Triple(320, 240, 24))
        }
    }

    /** HD for everyone; Alline Plus starts a step higher, at 1080p. */
    private fun hdLadder(): List<Triple<Int, Int, Int>> =
        (if (PlusState.active) listOf(Triple(1920, 1080, 30)) else emptyList()) +
            listOf(Triple(1280, 720, 30), Triple(960, 540, 30), Triple(640, 480, 30))

    /** Room for 1080p: WebRTC's default send ceiling is too low to show it. */
    const val PLUS_VIDEO_MAX_BPS = 4_000_000

    /**
     * Alline Plus voice: Opus may run up to 96 kb/s instead of its ~32 kb/s
     * default. In an SDP, maxaveragebitrate tells the OTHER side how much it may
     * send, so this goes on what we send (their voice to us) and on what we
     * receive (ours to them). Off without Plus, and a no-op on an SDP that
     * already names a rate.
     */
    fun plusVoice(sdp: String): String {
        if (!PlusState.active) return sdp
        val pt = Regex("a=rtpmap:(\\d+) opus/48000", RegexOption.IGNORE_CASE).find(sdp)?.groupValues?.get(1) ?: return sdp
        val nl = if (sdp.contains("\r\n")) "\r\n" else "\n"
        val fmtp = Regex("a=fmtp:$pt ([^\r\n]*)").find(sdp)
        return when {
            fmtp == null -> sdp.replace(
                Regex("(a=rtpmap:$pt opus/48000[^\r\n]*)", RegexOption.IGNORE_CASE),
                "$1${nl}a=fmtp:$pt minptime=10;useinbandfec=1;maxaveragebitrate=96000"
            )
            fmtp.groupValues[1].contains("maxaveragebitrate") -> sdp
            else -> sdp.replaceRange(fmtp.range, "a=fmtp:$pt ${fmtp.groupValues[1]};maxaveragebitrate=96000")
        }
    }

    /** Speakerphone state to apply when a call starts. Automatic keeps the
     *  existing behaviour (speaker on for video-capable calls). */
    fun applyAudioRoute(am: AudioManager, videoCall: Boolean) {
        am.isSpeakerphoneOn = when (audioOutput) {
            "Speaker" -> true
            "Earpiece" -> false
            else -> videoCall
        }
    }

    const val TITLE_NS = "Noise suppression"
    const val TITLE_EC = "Echo cancellation"
    const val TITLE_AGC = "Auto gain control"
    const val TITLE_OUT = "Audio output"
    const val TITLE_HD = "HD video"
    const val TITLE_MIRROR = "Mirror front camera"
    const val TITLE_VIDEOOFF = "Start calls with video off"
    const val TITLE_CAM = "Default camera"
    const val TITLE_LOWDATA = "Low-data mode"
    const val TITLE_QUALITY = "Video quality"
    const val TITLE_RING = "Ringtone"
    const val TITLE_RINGVIB = "Ringtone vibration"
    const val TITLE_CONNVIB = "Vibrate on connect"
    const val TITLE_WHO = "Who Can Call Me"

    val OUTPUTS = listOf("Automatic", "Speaker", "Earpiece")
    val CAMERAS = listOf("Front", "Back")
    val QUALITIES = listOf("Auto", "Low", "Medium", "High")
    val RINGTONES = listOf("Alline", "Classic", "Chime", "Pulse", "Silent")
    val WHO_OPTIONS = listOf("Everyone", "My contacts", "Nobody")

    private const val K_NS = "noiseSuppression"
    private const val K_EC = "echoCancellation"
    private const val K_AGC = "autoGainControl"
    private const val K_OUT = "audioOutput"
    private const val K_HD = "hdVideo"
    private const val K_MIRROR = "mirrorFront"
    private const val K_VIDEOOFF = "startVideoOff"
    private const val K_CAM = "defaultCamera"
    private const val K_QUALITY = "videoQuality"
    private const val K_RING = "ringtone"
    private const val K_RINGVIB = "ringtoneVibration"
    private const val K_CONNVIB = "vibrateOnConnect"
    private const val K_WHO = "whoCanCall"
}
