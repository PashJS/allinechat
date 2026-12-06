package com.alline.chat

import android.graphics.PixelFormat
import android.content.Context
import android.content.ContextWrapper
import android.media.RingtoneManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntOffset
import kotlin.math.roundToInt
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.LifecycleOwner
import com.alline.liquidglass.GlassBackdrop
import io.socket.client.Socket
import io.socket.emitter.Emitter
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject
import org.webrtc.EglBase
import org.webrtc.IceCandidate
import org.webrtc.PeerConnection
import org.webrtc.RendererCommon
import org.webrtc.SurfaceViewRenderer
import org.webrtc.VideoTrack
import com.alline.liquidglass.components.GlassIconButton
import com.alline.liquidglass.GlassShape
import com.alline.liquidglass.GlassStyles
import com.alline.liquidglass.GlassSurface
import com.alline.liquidglass.LocalGlassContentColor
import com.alline.liquidglass.glass
import com.alline.liquidglass.rememberGlassState

// Hysteresis thresholds for the speaking detector. Crossing the upper
// bound turns the green outline ON; the lower bound turns it OFF. The
// gap prevents flicker between syllable gaps. Tuned against typical
// device mics with WebRTC AGC + noise suppression — RMS for a quiet
// room sits around 0.005, normal speech around 0.05-0.15.
private const val SPEAKING_RMS_ON = 0.04f
private const val SPEAKING_RMS_OFF = 0.025f

enum class CallState {
    IDLE, RINGING, INCOMING, ACTIVE, ENDED, DECLINED
}

private data class VideoSlot(
    val track: VideoTrack?,
    val name: String,
    val avatarUrl: String?,
    val mirror: Boolean,
    val cameraEnabled: Boolean,
    val hasFrames: Boolean
)

class CallVideoState {
    var localVideoTrack by mutableStateOf<VideoTrack?>(null)
    var remoteVideoTrack by mutableStateOf<VideoTrack?>(null)
    var eglBaseContext by mutableStateOf<EglBase.Context?>(null)
    var localVideoHasFrames by mutableStateOf(false)
    var remoteVideoHasFrames by mutableStateOf(false)
    var localIsPrimary by mutableStateOf(false)
    // Mirrors the peer's user_camera_toggle signal so views outside CallScreen (PiP
    // overlay) know whether to show the live remote video or a "Video Paused" card.
    var remoteCameraEnabled by mutableStateOf(true)
    // Mirror of the local camera-enabled flag so CallBackground (which lives outside
    // CallScreen) can swap to a profile-pic placeholder when the user turns it off.
    var localCameraEnabled by mutableStateOf(true)

    fun reset() {
        localVideoTrack = null
        remoteVideoTrack = null
        eglBaseContext = null
        localVideoHasFrames = false
        remoteVideoHasFrames = false
        localIsPrimary = false
        remoteCameraEnabled = true
        localCameraEnabled = true
    }
}

@Composable
fun rememberCallVideoState(): CallVideoState = remember { CallVideoState() }

@Composable
fun CallBackground(
    currentUser: UserInfo,
    recipient: String,
    recipientAvatarUrl: String?,
    state: CallState,
    videoState: CallVideoState,
    forceRemotePrimary: Boolean = false
) {
    val localSlot = VideoSlot(
        track = videoState.localVideoTrack,
        name = currentUser.username,
        avatarUrl = currentUser.avatar,
        mirror = true,
        cameraEnabled = videoState.localCameraEnabled,
        hasFrames = videoState.localVideoHasFrames
    )
    val remoteSlot = VideoSlot(
        track = videoState.remoteVideoTrack,
        name = recipient,
        avatarUrl = recipientAvatarUrl,
        mirror = false,
        cameraEnabled = videoState.remoteCameraEnabled,
        hasFrames = videoState.remoteVideoHasFrames
    )
    val primarySlot = when {
        // PiP forces remote-only — no swap, no local-first.
        forceRemotePrimary && state == CallState.ACTIVE -> remoteSlot
        // While dialling there is no remote video yet, so this slot falls back
        // to the callee's avatar — which is exactly what belongs behind
        // "Calling…". Filling the screen with the caller's own camera instead
        // answers a question nobody asked.
        state != CallState.ACTIVE -> remoteSlot
        videoState.localIsPrimary -> localSlot
        else -> remoteSlot
    }
    // VideoStage handles its own background — using the avatar's dominant colour when
    // there's no video to show. The outer Box just stays transparent so we don't double
    // up colours and leave a white halo through translucent edges.
    Box(modifier = Modifier.fillMaxSize()) {
        Crossfade(
            targetState = primarySlot,
            animationSpec = androidx.compose.animation.core.tween(260),
            label = "primaryStage"
        ) { shown ->
            VideoStage(
                slot = shown,
                eglBaseContext = videoState.eglBaseContext,
                modifier = Modifier.fillMaxSize()
            )
        }
    }
}

@Composable
fun CallScreen(
    currentUser: UserInfo,
    recipient: String,
    state: CallState,
    isCaller: Boolean,
    mediaPermissionsGranted: Boolean,
    socket: Socket?,
    backdrop: GlassBackdrop,
    videoState: CallVideoState,
    onAccept: () -> Unit,
    onReject: () -> Unit,
    // Multi-party: the second arg lists every OTHER participant still
    // on the call when this device hangs up. Parent forwards it to
    // `end_call` so the server can fan out `participant_left` to each
    // (call continues for them) instead of `call_ended` to one
    // recipient (which would tear everyone's UI down).
    onHangUp: (durationSec: Long, otherParticipants: List<String>) -> Unit,
    onCameraToggle: (Boolean) -> Unit,
    onMinimize: () -> Unit = {},
    recipientAvatarUrl: String? = null,
    inPipMode: Boolean = false,
    // When true, the screen renders the classic phone-call audio UI
    // (AudioCallContent) instead of the video composition. All the
    // call-management plumbing (WebRtcCallManager, signaling, mic,
    // timer) stays unified — only the visual layer branches.
    isAudioCall: Boolean = false,
    // Multi-party: usernames already on the call besides this device's
    // user and the caller. Drives the INCOMING screen's status text and
    // (post-accept) the participant-avatar grid.
    otherParticipants: List<String> = emptyList(),
    // Fired when the user taps "Camera" while in audio mode — parent
    // flips `callKind` to "video" so the next recomposition swaps the
    // UI surface. The signal to the peer is emitted from inside this
    // composable so the peer-side promotion also fires.
    onPromoteToVideo: () -> Unit = {}
) {
    val context = LocalContext.current
    val lifecycleOwner = remember(context) { context.findLifecycleOwner() }
    var connectionState by remember { mutableStateOf(PeerConnection.IceConnectionState.NEW) }
    var microphoneEnabled by remember { mutableStateOf(true) }
    // Multi-party per-peer state for the participant grid:
    //  * [extraVideoTracks]      — VideoTracks from the mesh extra
    //    PeerConnections, keyed by lowercased username.
    //  * [participantCamerasOn]  — whether each participant has their
    //    camera enabled (driven by their `camera_toggle` signal).
    // Combined with the track lookup, each tile decides whether to
    // render its peer's video or fall back to the avatar.
    val extraVideoTracks = remember { mutableStateMapOf<String, org.webrtc.VideoTrack>() }
    // "Both": second-camera tracks, mine and each peer's (CallInset).
    var localInsetTrack by remember { mutableStateOf<org.webrtc.VideoTrack?>(null) }
    // What my video really goes out at (short side), for the quality chip.
    var sendingHeight by remember { mutableStateOf(0) }
    val peerInsetTracks = remember { mutableStateMapOf<String, org.webrtc.VideoTrack>() }
    val participantCamerasOn = remember { mutableStateMapOf<String, Boolean>() }
    var cameraEnabled by remember { mutableStateOf(true) }
    var remoteCameraEnabled by remember { mutableStateOf(true) }
    var localCameraReady by remember { mutableStateOf(false) }
    var localMicrophoneReady by remember { mutableStateOf(false) }
    var localMediaError by remember { mutableStateOf<String?>(null) }
    var offerSent by remember { mutableStateOf(false) }
    var elapsedSeconds by remember { mutableStateOf(0L) }
    var activeStartedAt by remember { mutableStateOf<Long?>(null) }
    val mainHandler = remember { Handler(Looper.getMainLooper()) }

    // isAudioCall is included in the remember key so a fresh call of the
    // opposite kind (after teardown / new call to same peer) re-creates
    // the manager with the right initial media set. We also gate on a
    // non-blank recipient: during the slide-out exit animation after a
    // call ends, the cleanup clears `callRecipient` and `callKind` ——
    // without this guard the still-composed CallScreen would happily
    // build a brand-new manager with audioOnly=false (because callKind
    // reset to "video") and that manager's init would open the camera
    // for a beat. No recipient, no manager.
    val callManager = remember(currentUser.id, recipient, mediaPermissionsGranted, isAudioCall) {
        if (!mediaPermissionsGranted) {
            localMediaError = "Allow camera and microphone"
            null
        } else if (recipient.isBlank()) {
            null
        } else {
            localMediaError = null
            WebRtcCallManager(
                context = context.applicationContext,
                lifecycleOwner = lifecycleOwner,
                currentUsername = currentUser.username,
                remoteUsername = recipient,
                sendSignal = { event, payload -> socket?.emit(event, payload) },
                onLocalVideoTrack = {
                    videoState.localVideoTrack = it
                    if (it == null) videoState.localVideoHasFrames = false
                },
                onRemoteVideoTrack = {
                    videoState.remoteVideoTrack = it
                    if (it == null) videoState.remoteVideoHasFrames = false
                },
                onConnectionState = { connectionState = it },
                onLocalMediaState = { cameraReady, microphoneReady, error ->
                    localCameraReady = cameraReady
                    localMicrophoneReady = microphoneReady
                    localMediaError = error
                    if (!cameraReady) videoState.localVideoHasFrames = false
                },
                onLocalVideoFrame = {
                    localCameraReady = true
                    videoState.localVideoHasFrames = true
                },
                onRemoteVideoFrame = {
                    videoState.remoteVideoHasFrames = true
                },
                onExtraVideoTrack = { peer, track ->
                    val key = peer.lowercase()
                    if (track != null) extraVideoTracks[key] = track
                    else extraVideoTracks.remove(key)
                },
                onLocalInsetTrack = { localInsetTrack = it },
                onSendingHeight = { sendingHeight = it },
                onRemoteInsetTrack = { peer, track ->
                    val key = peer.lowercase()
                    if (track != null) peerInsetTracks[key] = track else peerInsetTracks.remove(key)
                },
                audioOnly = isAudioCall,
                startAudioNow = state != CallState.INCOMING
            )
        }
    }
    // Answered: now switch the phone to call audio.
    LaunchedEffect(state, callManager) {
        if (state == CallState.ACTIVE) callManager?.startCallAudio()
    }

    LaunchedEffect(callManager) {
        videoState.eglBaseContext = callManager?.eglBase?.eglBaseContext
    }

    // The video button's menu (DirectCallUi → VideoModeButton).
    var videoMode by remember(isAudioCall) {
        mutableStateOf(
            if (isAudioCall) CallVideoMode.Off
            else if (CallSettings.defaultCamera == "Back") CallVideoMode.Back else CallVideoMode.Front
        )
    }
    val videoModeScope = rememberCoroutineScope()
    var quality by remember { mutableStateOf<CallQuality?>(null) }
    fun applyQuality(q: CallQuality) { quality = q; callManager?.setQuality(q) }
    /** [announce] tells the other side whether video is now on (each branch has its own way). */
    fun applyVideoMode(mode: CallVideoMode, projection: android.content.Intent?, announce: (Boolean) -> Unit) {
        val mgr = callManager ?: return
        videoModeScope.launch {
            if (mode == CallVideoMode.Screen) CallForegroundService.allowScreenShare(context)
            mgr.setVideoMode(mode, projection) { error ->
                if (error != null) {
                    android.widget.Toast.makeText(context, error, android.widget.Toast.LENGTH_SHORT).show()
                    return@setVideoMode
                }
                val on = mode != CallVideoMode.Off
                val changed = on != cameraEnabled
                videoMode = mode
                cameraEnabled = on
                videoState.localCameraEnabled = on
                if (changed) announce(on)
            }
        }
    }

    // The call is over: drop camera, mic and the connection now. The screen
    // stays up a moment longer to say "Call ended".
    LaunchedEffect(state, callManager) {
        if (state == CallState.ENDED || state == CallState.DECLINED) callManager?.release()
    }

    // Mirror local camera-on/off into the shared videoState. CallBackground (rendered in
    // the capture layer outside CallScreen) and any other peer-facing surface need this
    // to swap to the profile-picture placeholder instead of a black/last-frame frame.
    LaunchedEffect(cameraEnabled) {
        videoState.localCameraEnabled = cameraEnabled
    }

    // The ring lives in IncomingRinger, not in this screen: it was started here
    // and only stopped when this effect saw the state change, so a screen that
    // left first (the call ended, another call started) buzzed on for good.
    LaunchedEffect(state) {
        if (state == CallState.INCOMING) {
            // The call notification is already ringing (and obeying DND): don't ring twice.
            val ring = if (Notifications.callNotificationUp) RingAllowance(sound = false, vibrate = false)
                else incomingRingAllowance(context)
            IncomingRinger.start(context, ring)
        } else IncomingRinger.stop()
    }
    DisposableEffect(Unit) { onDispose { IncomingRinger.stop() } }

    /**
     * Is the media actually flowing?
     *
     * CallState.ACTIVE only means the other side pressed answer — it is set the
     * moment `call_accepted` arrives, before a single packet has been
     * negotiated. ICE CONNECTED/COMPLETED is the first point at which there is
     * really a call.
     */
    // The PiP window's mute button acts on this call.
    DisposableEffect(callManager) {
        CallStateHolder.toggleMic = {
            microphoneEnabled = !microphoneEnabled
            callManager?.setMicrophoneEnabled(microphoneEnabled)
        }
        onDispose { CallStateHolder.toggleMic = null }
    }
    LaunchedEffect(microphoneEnabled) { CallStateHolder.micOn = microphoneEnabled }

    val mediaConnected = connectionState == PeerConnection.IceConnectionState.CONNECTED ||
        connectionState == PeerConnection.IceConnectionState.COMPLETED

    LaunchedEffect(state, mediaConnected) {
        // The timer used to start on ACTIVE, so the phone counted seconds of a
        // call that had not connected yet — and kept counting while the other
        // end still showed "Connecting". A duration that is not a duration is
        // worse than no duration: it is the one number in the UI people trust.
        if (state == CallState.ACTIVE && mediaConnected) {
            if (activeStartedAt == null) activeStartedAt = System.currentTimeMillis()
            while (true) {
                elapsedSeconds = (System.currentTimeMillis() - (activeStartedAt ?: System.currentTimeMillis())) / 1000L
                delay(1000L)
            }
        } else if (state != CallState.ACTIVE) {
            activeStartedAt = null
            elapsedSeconds = 0L
            offerSent = false
        }
        // ACTIVE but not yet connected: hold the clock at zero and keep
        // activeStartedAt null, so it starts from 0 when media arrives rather
        // than back-dating the call to when the invite was accepted.
    }

    /**
     * Who makes the WebRTC offer.
     *
     * The GLARE RULE, and it must be the same rule on every client: the
     * alphabetically smaller username offers, the other side waits.
     *
     * This used to be `isCaller`, which is a perfectly good rule on its own but
     * a different one from the web client's. Whenever the caller's username
     * sorted after the callee's, Android (caller, waiting because it is not
     * smaller... or offering because it is) disagreed with the browser about
     * whose turn it was, and the two either both waited — "Connecting..."
     * forever while the other end already showed a running timer — or both
     * offered and collided. It broke on roughly half of all username pairs,
     * which is why it looked random rather than broken.
     *
     * Comparing usernames rather than roles also survives multi-party, where
     * "the caller" is not a meaningful answer for every pair in the mesh.
     */
    val iMakeTheOffer = remember(currentUser.username, recipient) {
        currentUser.username.lowercase() < recipient.lowercase()
    }
    LaunchedEffect(state, iMakeTheOffer, callManager) {
        if (state == CallState.ACTIVE && iMakeTheOffer && !offerSent && callManager != null) {
            delay(300L)
            callManager.createOffer()
            offerSent = true
        }
    }

    DisposableEffect(socket, currentUser.username, recipient, callManager) {
        // Signaling routing: offers/answers/ICE from the primary peer
        // (the call's original `recipient`) go through the existing 1:1
        // path. Anything from an extra (multi-party) peer is routed to
        // the per-peer mesh handlers on the same WebRtcCallManager —
        // those auto-create the entry on the first incoming offer.
        val offerListener = Emitter.Listener { args ->
            val data = args.firstOrNull() as? JSONObject ?: return@Listener
            val to = data.optString("recipient", "")
            val from = data.optString("sender", "")
            if (!to.equals(currentUser.username, ignoreCase = true)) return@Listener
            if (from.equals(recipient, ignoreCase = true)) {
                callManager?.handleOffer(data.optString("sdp"))
            } else {
                callManager?.handleExtraOffer(from, data.optString("sdp"))
            }
        }
        val answerListener = Emitter.Listener { args ->
            val data = args.firstOrNull() as? JSONObject ?: return@Listener
            val to = data.optString("recipient", "")
            val from = data.optString("sender", "")
            if (!to.equals(currentUser.username, ignoreCase = true)) return@Listener
            if (from.equals(recipient, ignoreCase = true)) {
                callManager?.handleAnswer(data.optString("sdp"))
            } else {
                callManager?.handleExtraAnswer(from, data.optString("sdp"))
            }
        }
        val iceListener = Emitter.Listener { args ->
            val data = args.firstOrNull() as? JSONObject ?: return@Listener
            val to = data.optString("recipient", "")
            val from = data.optString("sender", "")
            if (!to.equals(currentUser.username, ignoreCase = true)) return@Listener
            val candidate = IceCandidate(
                data.optString("sdpMid"),
                data.optInt("sdpMLineIndex"),
                data.optString("candidate")
            )
            if (from.equals(recipient, ignoreCase = true)) {
                callManager?.handleRemoteIceCandidate(candidate)
            } else {
                callManager?.handleExtraIceCandidate(from, candidate)
            }
        }
        val cameraToggleListener = Emitter.Listener { args ->
            val data = args.firstOrNull() as? JSONObject ?: return@Listener
            val from = data.optString("sender", "").trim()
            val to = data.optString("recipient", "")
            if (from.isBlank()) return@Listener
            if (!to.equals(currentUser.username, ignoreCase = true)) return@Listener
            val enabled = data.optBoolean("enabled", true)
            mainHandler.post {
                participantCamerasOn[from.lowercase()] = enabled
                // Keep the primary peer's legacy flag in sync — used by
                // the existing video-call PiP and other surfaces.
                if (from.equals(recipient, ignoreCase = true)) {
                    remoteCameraEnabled = enabled
                    videoState.remoteCameraEnabled = enabled
                }
            }
        }

        socket?.on("webrtc_offer", offerListener)
        socket?.on("webrtc_answer", answerListener)
        socket?.on("webrtc_ice_candidate", iceListener)
        socket?.on("user_camera_toggle", cameraToggleListener)
        // Tell a cold-start answer it's now safe to emit accept_call (listeners up).
        CallStateHolder.setSignalingReady(true)

        onDispose {
            CallStateHolder.setSignalingReady(false)
            socket?.off("webrtc_offer", offerListener)
            socket?.off("webrtc_answer", answerListener)
            socket?.off("webrtc_ice_candidate", iceListener)
            socket?.off("user_camera_toggle", cameraToggleListener)
            IncomingRinger.stop()
            callManager?.release()
        }
    }

    val localSlot = VideoSlot(
        track = videoState.localVideoTrack,
        name = currentUser.username,
        avatarUrl = currentUser.avatar,
        mirror = true,
        cameraEnabled = cameraEnabled && localCameraReady,
        hasFrames = videoState.localVideoHasFrames
    )
    val remoteSlot = VideoSlot(
        track = videoState.remoteVideoTrack,
        name = recipient,
        avatarUrl = recipientAvatarUrl,
        mirror = false,
        cameraEnabled = remoteCameraEnabled,
        hasFrames = videoState.remoteVideoHasFrames
    )
    // Before the call connects there is no remote video, and filling the screen
    // with the caller's own camera answers a question nobody asked. The person
    // being called belongs in the background — their avatar is what the slot
    // falls back to, so this is simply "make them primary".
    val dialling = state != CallState.ACTIVE
    val localIsPrimary = videoState.localIsPrimary && !dialling
    val primarySlot = if (localIsPrimary) localSlot else remoteSlot
    val secondarySlot = if (localIsPrimary) remoteSlot else localSlot
    val statusText = localMediaError
        ?: callStatusText(state, elapsedSeconds, videoState.remoteVideoTrack, connectionState,
            localMicrophoneReady, isCaller, isAudioCall, mediaConnected)
    val eglContext = videoState.eglBaseContext

    val mainBgColor = Color.Transparent // Background is now handled by CallBackground

    // Adaptive content color: when the primary slot is showing the avatar's dominant
    // color (no video / camera off), pick dark icon+text if that color is bright enough.
    // When video is rendering, default to the standard white treatment since we can't
    // sample frame luminance cheaply.
    val primaryShowingVideo = primarySlot.track != null && primarySlot.cameraEnabled && eglContext != null
    val primaryBackdropColor = rememberAvatarBackdropColor(primarySlot.name, primarySlot.avatarUrl)
    val useDarkContent = !primaryShowingVideo && primaryBackdropColor.shouldUseDarkContent()

    // ─── Audio-call branch ──────────────────────────────────────
    // When the call is audio-only, we render an entirely different
    // surface (classic phone-call UI) but keep the same WebRtcCallManager
    // running underneath — so mic / signaling / timer / hang-up all stay
    // unified. Camera is force-disabled while in audio mode so the
    // remote peer doesn't see a flicker of self-view.
    if (isAudioCall) {
        // PiP: an audio call has no video to show in the floating window,
        // so just paint a blurred avatar fill — no buttons, no chrome,
        // matches how the OS dialer renders its PiP tile.
        if (inPipMode) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black),
                contentAlignment = Alignment.Center
            ) {
                if (recipientAvatarUrl != null) {
                    coil.compose.AsyncImage(
                        model = NetworkModule.absoluteUrl(recipientAvatarUrl),
                        contentDescription = null,
                        contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxSize()
                            .blur(24.dp)
                            .alpha(0.75f)
                    )
                }
                LiquidAvatar(
                    name = recipient,
                    avatarUrl = recipientAvatarUrl,
                    modifier = Modifier.size(72.dp),
                    fontSize = 28.sp
                )
            }
            return
        }

        // No camera setup needed — WebRtcCallManager was constructed with
        // audioOnly=true, so the camera pipeline is never initialized
        // (no privacy LED, no leaked preview frame, no battery drain).
        // We still seed the shared cameraEnabled flag so other surfaces
        // know there's no local video to render.
        LaunchedEffect(callManager) {
            cameraEnabled = false
            videoState.localCameraEnabled = false
            onCameraToggle(false)
        }
        val audioManager = remember {
            context.getSystemService(android.content.Context.AUDIO_SERVICE) as android.media.AudioManager
        }
        // Audio routing — defaults to the earpiece (top speaker only) just
        // like a normal phone call. The OS dialer's Output picker lets the
        // user move to the loudspeaker or a paired Bluetooth headset; the
        // route is committed via AudioManager.setCommunicationDevice on
        // API 31+, with a graceful isSpeakerphoneOn fallback otherwise.
        var currentOutput by remember {
            mutableStateOf<CallAudioOutput>(CallAudioOutput.Earpiece)
        }
        var availableBtDevices by remember {
            mutableStateOf<List<CallAudioOutput.Bluetooth>>(emptyList())
        }
        fun refreshBtDevices() {
            availableBtDevices = if (android.os.Build.VERSION.SDK_INT >=
                android.os.Build.VERSION_CODES.S
            ) {
                runCatching {
                    audioManager.availableCommunicationDevices
                        .filter {
                            it.type == android.media.AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                                it.type == android.media.AudioDeviceInfo.TYPE_BLE_HEADSET
                        }
                        .map { dev ->
                            CallAudioOutput.Bluetooth(
                                name = (dev.productName?.toString() ?: "Bluetooth").trim(),
                                deviceId = dev.id
                            )
                        }
                }.getOrDefault(emptyList())
            } else emptyList()
        }
        fun applyOutput(target: CallAudioOutput) {
            currentOutput = target
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
                val devices = audioManager.availableCommunicationDevices
                val pick = when (target) {
                    CallAudioOutput.Earpiece -> devices.firstOrNull {
                        it.type == android.media.AudioDeviceInfo.TYPE_BUILTIN_EARPIECE
                    }
                    CallAudioOutput.Speaker -> devices.firstOrNull {
                        it.type == android.media.AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
                    }
                    is CallAudioOutput.Bluetooth -> devices.firstOrNull {
                        it.id == target.deviceId
                    }
                }
                if (pick != null) {
                    runCatching { audioManager.setCommunicationDevice(pick) }
                } else {
                    // Earpiece / BT device disappeared — fall back to the
                    // boolean toggle so the user isn't stuck on the wrong
                    // route. Speaker on/off covers the common case.
                    runCatching {
                        audioManager.isSpeakerphoneOn = target == CallAudioOutput.Speaker
                    }
                }
            } else {
                // Pre-S: no setCommunicationDevice, only isSpeakerphoneOn.
                runCatching {
                    audioManager.isSpeakerphoneOn = target == CallAudioOutput.Speaker
                }
            }
        }
        // Re-query BT every time the call enters ACTIVE — that's when the
        // user has time to plug in a headset and expect to see it.
        LaunchedEffect(state) {
            if (state == CallState.ACTIVE) {
                refreshBtDevices()
                applyOutput(currentOutput)
            }
        }
        LaunchedEffect(Unit) {
            // Reset to the earpiece on first composition. The WebRtcCallManager
            // flipped speakerphone ON during init (good for video calls);
            // for audio we want earpiece by default.
            applyOutput(CallAudioOutput.Earpiece)
        }

        // Proximity wake lock — when the user holds the phone to their ear
        // during an ACTIVE audio call, the OS turns the screen off (saves
        // battery, prevents accidental cheek touches). This is the same
        // mechanism the system dialer uses. Released the moment the call
        // ends or the composition leaves.
        val powerManager = remember {
            context.getSystemService(android.content.Context.POWER_SERVICE)
                as android.os.PowerManager
        }
        val proximityWakeLock = remember {
            runCatching {
                if (powerManager.isWakeLockLevelSupported(
                        android.os.PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK
                    )
                ) {
                    powerManager.newWakeLock(
                        android.os.PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK,
                        "AllineChat:CallProximity"
                    )
                } else null
            }.getOrNull()
        }
        LaunchedEffect(state) {
            val lock = proximityWakeLock ?: return@LaunchedEffect
            if (state == CallState.ACTIVE) {
                if (!lock.isHeld) runCatching { lock.acquire() }
            } else {
                if (lock.isHeld) runCatching { lock.release() }
            }
        }
        DisposableEffect(proximityWakeLock) {
            onDispose {
                val lock = proximityWakeLock
                if (lock != null && lock.isHeld) runCatching { lock.release() }
            }
        }
        // Decryption keys for the in-call message panel — fetched once per
        // logged-in user, then reused for every preview-decode.
        val ownPrivateKey = remember(currentUser.id) { CryptoKeyStore.ownPrivateKey(context) }
        val ownDeviceId = remember(currentUser.id) { CryptoKeyStore.ownDeviceId(context) }

        // Shared hold state — flipped by either side via `call_hold_toggle`.
        // We track WHO initiated it so the status line can say "On Hold"
        // for the holder and "{peer} is on hold" for the receiver, the
        // way real-phone hold indicators work.
        var holdState by remember { mutableStateOf(HoldState.None) }

        // Multi-party: usernames the local user has invited into the
        // call beyond [recipient]. Each Add+ pick appends here so the
        // contact picker can filter them out next time, and the active
        // UI can render their avatars. Persists for the call's lifetime.
        var extraParticipants by remember { mutableStateOf<List<String>>(emptyList()) }

        // Usernames who have left the multi-party call. A leaver gets
        // filtered out of [allParticipants] so they disappear from the
        // grid + status text, and their extra WebRTC peer connection
        // is closed so we stop trying to send them audio.
        val leftParticipants = remember { mutableStateListOf<String>() }

        // Everyone on the call besides us. Caller side: [recipient] +
        // anyone we've added. Receiver side: [recipient (caller)] + the
        // others the server told us about. AudioCallContent renders the
        // avatar grid and the incoming-call status text from this list.
        // [leftParticipants] gets filtered out so a hangup-by-one
        // doesn't keep ghost tiles around for everyone else.
        val allParticipants = remember(
            recipient,
            extraParticipants,
            otherParticipants,
            leftParticipants.size
        ) {
            val left = leftParticipants.map { it.lowercase() }.toSet()
            val set = LinkedHashSet<String>()
            if (recipient.isNotBlank() && recipient.lowercase() !in left) set.add(recipient)
            extraParticipants.forEach {
                if (it.isNotBlank() && it.lowercase() !in left) set.add(it)
            }
            otherParticipants.forEach {
                if (it.isNotBlank() && it.lowercase() !in left) set.add(it)
            }
            set.toList()
        }

        // Usernames currently speaking. Local user is added when their
        // mic RMS crosses [SPEAKING_RMS_ON] and removed when it falls
        // below [SPEAKING_RMS_OFF] (hysteresis keeps the green ring
        // from flickering on every breath). Peers go in via the
        // `speaking_state` socket event below.
        var speakingUsers by remember { mutableStateOf<Set<String>>(emptySet()) }

        // Local speaking detector — polls the WebRtcCallManager's
        // smoothed mic RMS at 100 ms. Hysteresis (different on/off
        // thresholds) prevents the green outline from flickering
        // between word breaks. When the boolean flips, we fan out a
        // `speaking_state` to every other participant AND flip our own
        // entry in `speakingUsers` so the local avatar lights up too.
        LaunchedEffect(callManager, state, allParticipants) {
            if (state != CallState.ACTIVE) return@LaunchedEffect
            val mgr = callManager ?: return@LaunchedEffect
            val myKey = currentUser.username.lowercase()
            var amSpeaking = false
            while (true) {
                val lvl = mgr.getLocalAudioLevel()
                val next = if (amSpeaking) lvl > SPEAKING_RMS_OFF else lvl > SPEAKING_RMS_ON
                if (next != amSpeaking) {
                    amSpeaking = next
                    speakingUsers = if (next) speakingUsers + myKey
                    else speakingUsers - myKey
                    allParticipants.forEach { peer ->
                        socket?.emit("speaking_state", JSONObject().apply {
                            put("sender", currentUser.username)
                            put("recipient", peer)
                            put("isSpeaking", next)
                        })
                    }
                }
                kotlinx.coroutines.delay(100L)
            }
        }

        // Bus carrying live peer events (incoming messages + typing) into
        // the in-call SendMessage panel. extraBufferCapacity > 0 lets the
        // panel collect lazily without dropping back-pressured events.
        val panelEvents = remember {
            kotlinx.coroutines.flow.MutableSharedFlow<InCallPanelEvent>(
                extraBufferCapacity = 32
            )
        }
        val emitScope = rememberCoroutineScope()

        DisposableEffect(socket, currentUser.id, recipient) {
            val s = socket
            if (s == null) return@DisposableEffect onDispose { }

            // Decrypted preview of each in-call message, pushed into the
            // panel's bus. Multi-party = temporary group chat: accept
            // messages from ANY current participant (not just the
            // original peer) so everyone sees what everyone sends.
            val newMsgListener = io.socket.emitter.Emitter.Listener { args ->
                val data = args.firstOrNull() as? JSONObject ?: return@Listener
                val from = data.optString("sender", "").trim()
                val to = data.optString("recipient", "")
                if (!to.equals(currentUser.username, ignoreCase = true)) return@Listener
                val knownPeers = (extraParticipants + recipient + otherParticipants)
                    .map { it.lowercase() }
                    .toSet()
                if (from.lowercase() !in knownPeers) return@Listener
                val raw = data.optString("text", "")
                val decoded = if (E2EEncrypt.isEncrypted(raw)) {
                    E2EEncrypt.decrypt(raw, ownDeviceId, ownPrivateKey, false)
                        ?: E2EEncrypt.unreadable(raw, ownDeviceId)
                } else raw
                emitScope.launch {
                    panelEvents.emit(
                        InCallPanelEvent.IncomingMessage(
                            InCallMessagePreview(
                                text = MessageDisplay.preview(decoded),
                                isFromMe = false,
                                sender = from
                            )
                        )
                    )
                }
            }
            val typingListener = io.socket.emitter.Emitter.Listener { args ->
                val data = args.firstOrNull() as? JSONObject ?: return@Listener
                val from = data.optString("sender", "")
                if (!from.equals(recipient, ignoreCase = true)) return@Listener
                emitScope.launch { panelEvents.emit(InCallPanelEvent.PeerTyping(true)) }
            }
            val stopTypingListener = io.socket.emitter.Emitter.Listener { args ->
                val data = args.firstOrNull() as? JSONObject ?: return@Listener
                val from = data.optString("sender", "")
                if (!from.equals(recipient, ignoreCase = true)) return@Listener
                emitScope.launch { panelEvents.emit(InCallPanelEvent.PeerTyping(false)) }
            }

            // Multi-party: a participant hung up but the call lives on
            // for everyone else. Mark them as left so the grid + status
            // text drop them, and close our WebRTC connection to them
            // so we stop sending audio into the void. If they were the
            // only remaining participant, end the call locally.
            val participantLeftListener = io.socket.emitter.Emitter.Listener { args ->
                val data = args.firstOrNull() as? JSONObject ?: return@Listener
                val who = data.optString("sender", "").trim()
                if (who.isBlank()) return@Listener
                emitScope.launch {
                    val keyLc = who.lowercase()
                    if (keyLc !in leftParticipants.map { it.lowercase() }) {
                        leftParticipants.add(who)
                    }
                    callManager?.removeExtraPeer(who)
                    // Compute remaining participants manually since the
                    // Compose-derived `allParticipants` may not have
                    // recomposed yet inside this coroutine.
                    val left = leftParticipants.map { it.lowercase() }.toSet()
                    val remaining = LinkedHashSet<String>().apply {
                        if (recipient.isNotBlank() && recipient.lowercase() !in left) add(recipient)
                        extraParticipants.forEach {
                            if (it.isNotBlank() && it.lowercase() !in left) add(it)
                        }
                        otherParticipants.forEach {
                            if (it.isNotBlank() && it.lowercase() !in left) add(it)
                        }
                    }
                    if (remaining.isEmpty()) {
                        // Alone in the call → end it. Pass empty
                        // otherParticipants so the server doesn't
                        // re-fan-out (no one to notify).
                        onHangUp(elapsedSeconds, emptyList())
                    }
                }
            }

            // Peer's speaking state — flip them into / out of
            // `speakingUsers` so their avatar tile gets the animated
            // green outline. Sender is normalised lowercase, but we
            // also store the canonical-case version when we have it
            // so the UI lookup matches `allParticipants`.
            val speakingStateListener = io.socket.emitter.Emitter.Listener { args ->
                val data = args.firstOrNull() as? JSONObject ?: return@Listener
                val from = data.optString("sender", "").trim()
                if (from.isBlank()) return@Listener
                val isSpeaking = data.optBoolean("isSpeaking", false)
                emitScope.launch {
                    val key = from.lowercase()
                    speakingUsers = if (isSpeaking) speakingUsers + key
                    else speakingUsers - key
                }
            }

            // Multi-party mesh: when one of our extras (or our primary
            // invitee, but the primary path is already covered by
            // MainActivity) ACCEPTS, the server forwards call_accepted
            // here. We open the outbound WebRTC connection for them by
            // adding them as an extra-peer initiator.
            val acceptedExtraListener = io.socket.emitter.Emitter.Listener { args ->
                val data = args.firstOrNull() as? JSONObject ?: return@Listener
                val from = data.optString("sender", "").trim()
                if (from.isBlank()) return@Listener
                // Only act when this isn't the primary 1:1 acceptance —
                // that's handled by the existing offer/answer cycle.
                if (from.equals(recipient, ignoreCase = true)) return@Listener
                if (from.equals(currentUser.username, ignoreCase = true)) return@Listener
                emitScope.launch {
                    callManager?.addExtraPeer(from, asInitiator = true)
                }
            }

            // Multi-party mesh: an existing participant (not us) added
            // a new user, and that user has now accepted. We need to
            // open a WebRTC peer connection to them.
            val participantJoinedListener = io.socket.emitter.Emitter.Listener { args ->
                val data = args.firstOrNull() as? JSONObject ?: return@Listener
                val joiner = data.optString("joiner", "").trim()
                if (joiner.isBlank()) return@Listener
                if (joiner.equals(currentUser.username, ignoreCase = true)) return@Listener
                if (joiner.equals(recipient, ignoreCase = true)) return@Listener
                emitScope.launch {
                    callManager?.addExtraPeer(joiner, asInitiator = true)
                }
            }

            // Multi-party: someone else (the inviter) just added a new
            // user to our call. Merge them into our local list so the
            // UI flips into the multi-party grid + footer mode and the
            // contact picker filters them out of future Add lookups.
            val participantAddedListener = io.socket.emitter.Emitter.Listener { args ->
                val data = args.firstOrNull() as? JSONObject ?: return@Listener
                val joined = data.optString("participant", "").trim()
                if (joined.isBlank()) return@Listener
                // Skip if it's us, the original peer, or already known.
                if (joined.equals(currentUser.username, ignoreCase = true)) return@Listener
                if (joined.equals(recipient, ignoreCase = true)) return@Listener
                emitScope.launch {
                    val seen = (extraParticipants + otherParticipants)
                        .map { it.lowercase() }
                        .toSet()
                    if (joined.lowercase() !in seen) {
                        extraParticipants = extraParticipants + joined
                    }
                }
            }

            // Peer-side hold toggle: flip our shared state to PeerHeld and
            // apply the same mic/remote-audio gating locally so both ends
            // go silent. Multi-party: accept the signal from ANY current
            // participant, not just the original peer — when A holds in a
            // 3-way call, both B and C should flip into PeerHeld.
            val holdListener = io.socket.emitter.Emitter.Listener { args ->
                val data = args.firstOrNull() as? JSONObject ?: return@Listener
                val from = data.optString("sender", "").trim().lowercase()
                if (from.isBlank()) return@Listener
                val knownPeers = (extraParticipants + recipient + otherParticipants)
                    .map { it.lowercase() }
                    .toSet()
                if (from !in knownPeers) return@Listener
                val peerHeld = data.optBoolean("held", false)
                emitScope.launch {
                    holdState = if (peerHeld) HoldState.PeerHeld else HoldState.None
                    callManager?.setMicrophoneEnabled(
                        if (peerHeld) false else microphoneEnabled
                    )
                    callManager?.setRemoteAudioEnabled(!peerHeld)
                }
            }

            s.on("new_message", newMsgListener)
            s.on("user_typing", typingListener)
            s.on("user_stop_typing", stopTypingListener)
            s.on("call_hold_toggle", holdListener)
            s.on("participant_added", participantAddedListener)
            s.on("participant_joined", participantJoinedListener)
            s.on("participant_left", participantLeftListener)
            s.on("call_accepted", acceptedExtraListener)
            s.on("speaking_state", speakingStateListener)

            onDispose {
                s.off("new_message", newMsgListener)
                s.off("user_typing", typingListener)
                s.off("user_stop_typing", stopTypingListener)
                s.off("call_hold_toggle", holdListener)
                s.off("participant_added", participantAddedListener)
                s.off("participant_joined", participantJoinedListener)
                s.off("participant_left", participantLeftListener)
                s.off("call_accepted", acceptedExtraListener)
                s.off("speaking_state", speakingStateListener)
            }
        }
        // The new call UI (DirectCallUi.kt), the same design as group calls.
        DirectCallUi(
            state = state,
            isAudioCall = true,
            me = currentUser,
            peer = recipient,
            peerAvatarUrl = recipientAvatarUrl,
            participants = allParticipants,
            speaking = speakingUsers,
            micOn = microphoneEnabled,
            camOn = cameraEnabled,
            speakerOn = currentOutput == CallAudioOutput.Speaker,
            mediaConnected = mediaConnected,
            isCaller = isCaller,
            elapsedSeconds = elapsedSeconds,
            localTrack = videoState.localVideoTrack,
            peerTracks = buildMap {
                videoState.remoteVideoTrack?.let { put(recipient.lowercase(), it) }
                extraVideoTracks.forEach { (k, v) -> put(k, v) }
            },
            localInset = localInsetTrack,
            peerInsets = peerInsetTracks,
            peerCamOn = { id ->
                participantCamerasOn[id]
                    ?: if (id == recipient.lowercase()) videoState.remoteCameraEnabled else true
            },
            eglContext = videoState.eglBaseContext,
            inPipMode = inPipMode,
            onToggleMic = {
                microphoneEnabled = !microphoneEnabled
                callManager?.setMicrophoneEnabled(microphoneEnabled)
            },
            // Video in a voice call: the tile switches to video, the call stays a voice call.
            videoMode = videoMode,
            quality = quality,
            onQuality = { applyQuality(it) },
            sendingHeight = sendingHeight,
            onVideoMode = { mode, data ->
                applyVideoMode(mode, data) { on ->
                    allParticipants.forEach { peer ->
                        socket?.emit("camera_toggle", JSONObject().apply {
                            put("sender", currentUser.username)
                            put("recipient", peer)
                            put("enabled", on)
                        })
                    }
                }
            },
            onToggleSpeaker = {
                refreshBtDevices()
                applyOutput(if (currentOutput == CallAudioOutput.Speaker) CallAudioOutput.Earpiece else CallAudioOutput.Speaker)
            },
            onHangUp = { onHangUp(elapsedSeconds, allParticipants) },
            onAccept = onAccept,
            onReject = onReject,
            onMinimize = onMinimize,
        )
        return  // skip the video render below
    }

    // The new call UI (DirectCallUi.kt), the same design as group calls.
    val audioManager = remember {
        context.getSystemService(android.content.Context.AUDIO_SERVICE) as android.media.AudioManager
    }
    // WebRtcCallManager turns the loudspeaker on for video calls.
    var speakerOn by remember { mutableStateOf(true) }
    fun setSpeaker(on: Boolean) {
        speakerOn = on
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val type = if (on) android.media.AudioDeviceInfo.TYPE_BUILTIN_SPEAKER else android.media.AudioDeviceInfo.TYPE_BUILTIN_EARPIECE
            val dev = audioManager.availableCommunicationDevices.firstOrNull { it.type == type }
            if (dev != null) runCatching { audioManager.setCommunicationDevice(dev) }
            else runCatching { audioManager.isSpeakerphoneOn = on }
        } else runCatching { audioManager.isSpeakerphoneOn = on }
    }
    DirectCallUi(
        state = state,
        isAudioCall = false,
        me = currentUser,
        peer = recipient,
        peerAvatarUrl = recipientAvatarUrl,
        participants = listOf(recipient),
        speaking = emptySet(),
        micOn = microphoneEnabled,
        camOn = cameraEnabled,
        speakerOn = speakerOn,
        mediaConnected = mediaConnected,
        isCaller = isCaller,
        elapsedSeconds = elapsedSeconds,
        localTrack = videoState.localVideoTrack,
        peerTracks = videoState.remoteVideoTrack?.let { mapOf(recipient.lowercase() to it) } ?: emptyMap(),
        localInset = localInsetTrack,
        peerInsets = peerInsetTracks,
        peerCamOn = { remoteCameraEnabled },
        eglContext = eglContext,
        inPipMode = inPipMode,
        onToggleMic = {
            microphoneEnabled = !microphoneEnabled
            callManager?.setMicrophoneEnabled(microphoneEnabled)
        },
        videoMode = videoMode,
        onVideoMode = { mode, data -> applyVideoMode(mode, data) { on -> onCameraToggle(on) } },
        quality = quality,
        onQuality = { applyQuality(it) },
        sendingHeight = sendingHeight,
        onToggleSpeaker = { setSpeaker(!speakerOn) },
        onHangUp = { onHangUp(elapsedSeconds, emptyList()) },
        onAccept = onAccept,
        onReject = onReject,
        onMinimize = onMinimize,
    )
}

@Composable
private fun VideoStage(
    slot: VideoSlot,
    eglBaseContext: EglBase.Context?,
    modifier: Modifier = Modifier
) {
    val showVideo = slot.track != null && slot.cameraEnabled && eglBaseContext != null
    // GlassBackdrop colour rules:
    //   - actively rendering video           → transparent (let the renderer fill the box)
    //   - camera disabled or no frames yet   → dominant colour of the peer's avatar so the
    //                                          tile reads as "their profile" rather than
    //                                          a stuck last-frame or stark white panel.
    val avatarColor = rememberAvatarBackdropColor(name = slot.name, avatarUrl = slot.avatarUrl)
    val stageBgColor = if (showVideo) Color.Transparent else avatarColor
    Box(modifier = modifier.background(stageBgColor), contentAlignment = Alignment.Center) {
        if (showVideo) {
            WebRtcVideoRenderer(
                track = slot.track!!,
                eglBaseContext = eglBaseContext!!,
                mirror = slot.mirror,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            CameraPlaceholder(
                name = slot.name,
                avatarUrl = slot.avatarUrl,
                cameraEnabled = slot.cameraEnabled,
                large = true
            )
        }
    }
}

@Composable
private fun VideoTile(
    slot: VideoSlot,
    eglBaseContext: EglBase.Context?,
    backdrop: GlassBackdrop,
    onClick: () -> Unit,
    onDrag: (Offset) -> Unit = {},
    onMeasured: (Size) -> Unit = {}
) {
    val showVideo = slot.track != null && slot.cameraEnabled && eglBaseContext != null
    val avatarColor = rememberAvatarBackdropColor(name = slot.name, avatarUrl = slot.avatarUrl)

    // Tapping swaps who is full screen. The swap itself is a content change one
    // layer up, which would otherwise be instantaneous and jarring — so the tile
    // dips and springs back, giving the eye something continuous to follow
    // across the cut.
    var swapping by remember { mutableStateOf(false) }
    val tileScale by animateFloatAsState(
        targetValue = if (swapping) 0.86f else 1f,
        animationSpec = spring(dampingRatio = 0.55f, stiffness = 420f),
        label = "tileScale"
    )
    LaunchedEffect(swapping) {
        if (swapping) { kotlinx.coroutines.delay(140); swapping = false }
    }

    Box(
        modifier = Modifier
            .width(128.dp)
            .aspectRatio(0.68f)
            .onSizeChanged { onMeasured(Size(it.width.toFloat(), it.height.toFloat())) }
            .graphicsLayer { scaleX = tileScale; scaleY = tileScale }
            .clip(RoundedCornerShape(32.dp))
            .background(if (showVideo) Color.Transparent else avatarColor)
            .then(if (showVideo) Modifier.glass(backdrop, rememberGlassState(backdrop), GlassShape.rounded(32.dp)) else Modifier)
            // Drag first: a pointerInput that consumes drags still lets the
            // clickable below it see taps, so both gestures live on one tile.
            .pointerInput(Unit) {
                detectDragGestures { change, delta ->
                    change.consume()
                    onDrag(delta)
                }
            }
            .clickable {
                swapping = true
                onClick()
            },
        contentAlignment = Alignment.Center
    ) {
        if (showVideo) {
            WebRtcVideoRenderer(
                track = slot.track!!,
                eglBaseContext = eglBaseContext!!,
                mirror = slot.mirror,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            CameraPlaceholder(
                name = slot.name,
                avatarUrl = slot.avatarUrl,
                cameraEnabled = slot.cameraEnabled,
                large = false
            )
        }
    }
}

@Composable
private fun CameraPlaceholder(
    name: String,
    avatarUrl: String?,
    cameraEnabled: Boolean,
    large: Boolean
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        LiquidAvatar(
            name = name,
            avatarUrl = avatarUrl,
            modifier = Modifier.size(if (large) 112.dp else 46.dp),
            fontSize = if (large) 42.sp else 17.sp
        )
        Spacer(modifier = Modifier.height(if (large) 18.dp else 8.dp))
        val dark = LocalCallContentDark.current
        val nameTint = if (dark) Color.Black.copy(alpha = if (large) 0.9f else 0.72f)
            else Color.White.copy(alpha = if (large) 0.9f else 0.72f)
        Text(
            text = name,
            color = nameTint,
            fontSize = if (large) 22.sp else 11.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        if (!cameraEnabled && large) {
            // Subtle hint that this is the camera-off state, not just a connection delay.
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "Camera off",
                color = if (dark) Color.Black.copy(alpha = 0.55f) else Color.White.copy(alpha = 0.6f),
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1
            )
        }
    }
}

@Composable
internal fun WebRtcVideoRenderer(
    track: org.webrtc.VideoTrack,
    eglBaseContext: org.webrtc.EglBase.Context,
    mirror: Boolean,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    // TextureView is required for the backdrop system to capture and refract the video frames.
    // SurfaceView is invisible to Skia capture because it renders on a separate hardware surface.
    val eglRenderer = remember {
        org.webrtc.EglRenderer("LiquidVideoRenderer").apply {
            init(eglBaseContext, org.webrtc.EglBase.CONFIG_PLAIN, org.webrtc.GlRectDrawer())
        }
    }

    AndroidView(
        factory = {
            android.view.TextureView(context).apply {
                surfaceTextureListener = object : android.view.TextureView.SurfaceTextureListener {
                    override fun onSurfaceTextureAvailable(st: android.graphics.SurfaceTexture, w: Int, h: Int) {
                        eglRenderer.createEglSurface(st)
                        if (w > 0 && h > 0) {
                            eglRenderer.setLayoutAspectRatio(w.toFloat() / h.toFloat())
                        }
                    }
                    override fun onSurfaceTextureSizeChanged(st: android.graphics.SurfaceTexture, w: Int, h: Int) {
                        if (w > 0 && h > 0) {
                            eglRenderer.setLayoutAspectRatio(w.toFloat() / h.toFloat())
                        }
                    }
                    override fun onSurfaceTextureDestroyed(st: android.graphics.SurfaceTexture): Boolean {
                        // The surface may only go once the render thread has let go
                        // of it (a frame drawn into a destroyed surface = GL error
                        // 1282 = crash, hanging up a ringing video call). That used
                        // to be waited for HERE, up to a second per video on the main
                        // thread, which is what made the call screen stutter away.
                        // Now: keep the SurfaceTexture (return false) and release it
                        // ourselves when the render thread says it is done.
                        eglRenderer.releaseEglSurface { runCatching { st.release() } }
                        return false
                    }
                    override fun onSurfaceTextureUpdated(st: android.graphics.SurfaceTexture) {}
                }
            }
        },
        update = { view ->
            // Apply mirroring via scaleX if needed
            view.scaleX = if (mirror) -1f else 1f
        },
        modifier = modifier
    )

    // Effects dispose in reverse order, so the renderer's own teardown is
    // declared FIRST: it then runs LAST, after the sink is unhooked below.
    DisposableEffect(eglRenderer) {
        onDispose {
            // Drop anything queued, then release (its GL work runs on the
            // render thread, after the queued drop).
            runCatching { eglRenderer.clearImage() }
            runCatching { eglRenderer.release() }
        }
    }

    DisposableEffect(track, eglRenderer) {
        try { track.addSink(eglRenderer) } catch (_: Throwable) {}
        onDispose {
            // Unhook first so no new frame reaches a renderer being torn down.
            // The track may already be disposed by WebRtcCallManager.release();
            // swallow that native error rather than crashing the UI.
            try { track.removeSink(eglRenderer) } catch (_: Throwable) {}
        }
    }
}

// Helper to find the renderer if needed, or just keep a reference

@Composable
private fun CallHeader(
    name: String,
    avatarUrl: String?,
    status: String,
    backdrop: GlassBackdrop,
    modifier: Modifier = Modifier
) {
    GlassSurface(backdrop, modifier.widthIn(max = 260.dp), GlassShape.rounded(32.dp)) {
        val ink = LocalGlassContentColor.current
        Row(
            Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            LiquidAvatar(name = name, avatarUrl = avatarUrl, modifier = Modifier.size(40.dp), fontSize = 15.sp)
            Spacer(modifier = Modifier.width(10.dp))
            Column {
                Text(
                    text = name,
                    color = ink,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = status,
                    color = ink.copy(alpha = 0.65f),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun ActiveControls(
    /** Slides away with the rest of the chrome after five idle seconds. */
    visible: Boolean = true,
    microphoneEnabled: Boolean,
    cameraEnabled: Boolean,
    onToggleMicrophone: () -> Unit,
    onToggleCamera: () -> Unit,
    onFlipCamera: () -> Unit,
    onHangUp: () -> Unit,
    backdrop: GlassBackdrop,
    modifier: Modifier = Modifier
) {
    AnimatedVisibility(
        visible = visible,
        // Slides down out of frame rather than fading in place: leaving downward
        // reads as "tucked away, still there", which is what a tap brings back.
        enter = fadeIn(tween(180)) + slideInVertically(tween(240)) { it / 2 },
        exit = fadeOut(tween(180)) + slideOutVertically(tween(240)) { it / 2 },
        modifier = modifier
    ) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically
    ) {
        LiquidCallButton(
            onClick = onToggleMicrophone,
            icon = if (microphoneEnabled) AppIcons.Mic else AppIcons.MicOff,
            label = if (microphoneEnabled) "Mute" else "Muted",
            backdrop = backdrop
        )
        LiquidCallButton(
            onClick = onToggleCamera,
            icon = if (cameraEnabled) AppIcons.Videocam else AppIcons.VideocamOff,
            label = if (cameraEnabled) "Camera" else "Off",
            backdrop = backdrop
        )
        LiquidCallButton(onClick = onFlipCamera, icon = AppIcons.FlipCameraIos, label = "Flip", backdrop = backdrop)
        LiquidCallButton(onClick = onHangUp, icon = AppIcons.CallEnd, label = "End", accent = CallColors.Red, backdrop = backdrop)
    }
    }
}

@Composable
private fun IncomingControls(
    cameraEnabled: Boolean,
    onToggleCamera: () -> Unit,
    onReject: () -> Unit,
    onAccept: () -> Unit,
    backdrop: GlassBackdrop,
    modifier: Modifier = Modifier
) {
    // Locked: slide to answer. A tap target is the wrong affordance for a phone
    // in a pocket — which is exactly where it is when it rings — and it is why
    // every phone on earth answers by slide from the lock screen.
    if (rememberDeviceLocked()) {
        // The slide is the whole control. There is no decline BUTTON: on a
        // lock screen the two would live a thumb's width apart, and the cost of
        // the wrong one is lopsided — a missed call you can return, an answered
        // one you cannot un-answer. Declining is the same knob pulled the other
        // way, which no thumb reaches by accident.
        Box(
            modifier = modifier.fillMaxWidth().padding(horizontal = 22.dp),
            contentAlignment = Alignment.Center
        ) {
            SlideToAnswer(onAnswer = onAccept, onDecline = onReject, backdrop = backdrop)
        }
        return
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically
    ) {
        LiquidCallButton(
            onClick = onToggleCamera,
            icon = if (cameraEnabled) AppIcons.Videocam else AppIcons.VideocamOff,
            label = if (cameraEnabled) "Camera" else "Off",
            backdrop = backdrop
        )
        LiquidCallButton(onClick = onReject, icon = AppIcons.Close, label = "Decline", accent = CallColors.Red, backdrop = backdrop)
        LiquidCallButton(onClick = onAccept, icon = AppIcons.Call, label = "Accept", accent = CallColors.Green, backdrop = backdrop)
    }
}

@Composable
private fun ControlDock(
    backdrop: GlassBackdrop,
    modifier: Modifier = Modifier,
    content: @Composable RowScope.() -> Unit
) {
    GlassSurface(backdrop, modifier.fillMaxWidth(), GlassShape.rounded(44.dp)) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceEvenly,
            content = content
        )
    }
}

@Composable
private fun LiquidCallButton(
    onClick: () -> Unit,
    icon: ImageVector,
    label: String,
    backdrop: com.alline.liquidglass.GlassBackdrop,
    accent: Color? = null,
    modifier: Modifier = Modifier
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = modifier) {
        GlassIconButton(
            onClick = onClick,
            backdrop = backdrop,
            icon = icon,
            contentDescription = label,
            style = if (accent != null) GlassStyles.tinted(accent) else GlassStyles.Regular,
            size = 64.dp,
            iconSize = 26.dp
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = label,
            color = if (accent == null && LocalCallContentDark.current) Color.Black.copy(alpha = 0.72f)
                else Color.White.copy(alpha = 0.88f),
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold
        )
    }
}

private fun isSignalForThisCall(data: JSONObject, currentUsername: String, remoteUsername: String): Boolean {
    val sender = data.optString("sender").trim().lowercase()
    val recipient = data.optString("recipient").trim().lowercase()
    return sender == remoteUsername.trim().lowercase() && recipient == currentUsername.trim().lowercase()
}

private fun callStatusText(
    state: CallState,
    elapsedSeconds: Long,
    remoteVideoTrack: VideoTrack?,
    connectionState: PeerConnection.IceConnectionState,
    localMicrophoneReady: Boolean,
    isCaller: Boolean,
    isAudioCall: Boolean,
    mediaConnected: Boolean
): String {
    val kindWord = if (isAudioCall) "voice" else "video"
    return when {
        state == CallState.RINGING -> "Ringing"
        state == CallState.INCOMING -> if (isAudioCall) "Incoming voice call" else "Incoming video call"
        state == CallState.ACTIVE && !localMicrophoneReady -> "Microphone unavailable"
        state == CallState.ACTIVE && connectionState == PeerConnection.IceConnectionState.FAILED -> "Connection lost"
        // Accepted but no media yet. This is the honest line, and it is the one
        // the other end is showing too.
        state == CallState.ACTIVE && !mediaConnected -> "Connecting\u2026"
        // Connected, but their camera has not produced a track yet. Only
        // meaningful for a video call — an audio call has no video track to
        // wait for, and saying "Connecting video" forever was nonsense.
        state == CallState.ACTIVE && !isAudioCall && remoteVideoTrack == null -> "Connecting video"
        state == CallState.ACTIVE -> formatCallTime(elapsedSeconds)
        state == CallState.ENDED ->
            "${if (isCaller) "Outgoing" else "Incoming"} $kindWord call \u2022 ${formatCallTime(elapsedSeconds)}"
        state == CallState.DECLINED ->
            "Declined ${if (isCaller) "outgoing" else "incoming"} $kindWord call"
        else -> ""
    }
}

private fun formatCallTime(totalSeconds: Long): String {
    val minutes = totalSeconds / 60L
    val seconds = totalSeconds % 60L
    // Use Locale.ROOT to keep ASCII digits regardless of system locale.
    return String.format(java.util.Locale.ROOT, "%02d:%02d", minutes, seconds)
}

private object CallColors {
    val Background = Color(0xFF050608)
    val Panel = Color(0xFF101217)
    val Glass = Color(0xCC0A0D12)
    val Red = Color(0xFFE5484D)
    val Green = Color(0xFF23C965)
}

private tailrec fun Context.findLifecycleOwner(): LifecycleOwner? {
    return when (this) {
        is LifecycleOwner -> this
        is ContextWrapper -> baseContext.findLifecycleOwner()
        else -> null
    }
}

/** What an incoming ring may do right now. */
data class RingAllowance(val sound: Boolean, val vibrate: Boolean)

/**
 * Do Not Disturb and the ringer switch decide, as they do for the phone's
 * own calls. DND silences the ring completely unless the user let Alline's
 * call channel through it in the system settings; silent mode is silent;
 * vibrate mode vibrates. The ringing screen still shows either way.
 */
internal fun incomingRingAllowance(context: android.content.Context): RingAllowance {
    val nm = context.getSystemService(android.app.NotificationManager::class.java)
    val filter = nm?.currentInterruptionFilter ?: android.app.NotificationManager.INTERRUPTION_FILTER_ALL
    if (filter != android.app.NotificationManager.INTERRUPTION_FILTER_ALL &&
        filter != android.app.NotificationManager.INTERRUPTION_FILTER_UNKNOWN) {
        val letThrough = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            nm?.getNotificationChannel(NotificationSettings.callsChannelId())?.canBypassDnd() == true
        if (!letThrough) return RingAllowance(sound = false, vibrate = false)
    }
    val am = context.getSystemService(android.media.AudioManager::class.java)
    return when (am?.ringerMode) {
        android.media.AudioManager.RINGER_MODE_SILENT -> RingAllowance(sound = false, vibrate = false)
        android.media.AudioManager.RINGER_MODE_VIBRATE -> RingAllowance(sound = false, vibrate = true)
        else -> RingAllowance(sound = true, vibrate = true)
    }
}

/**
 * The one ringtone + vibration of an incoming call, app-wide. Anything that
 * ends a ring stops it: the state leaving INCOMING, the ringing screen going
 * away, the ring timeout, a cancel push (MainActivity). Never repeats forever
 * on its own: it also stops itself after [Notifications.RING_TIMEOUT_MS].
 */
object IncomingRinger {
    private var tone: android.media.Ringtone? = null
    private var vibrator: Vibrator? = null
    private val main = android.os.Handler(android.os.Looper.getMainLooper())
    private val timeout = Runnable { stop() }

    @Synchronized fun start(context: android.content.Context, ring: RingAllowance) {
        stop()
        val app = context.applicationContext
        if (ring.sound) runCatching {
            val uri = CallSettings.ringtoneUri(app)
            tone = uri?.let { RingtoneManager.getRingtone(app, it) }?.apply {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) isLooping = true
                audioAttributes = android.media.AudioAttributes.Builder()
                    .setUsage(android.media.AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
                    .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
                play()
            }
        }
        if (ring.vibrate) runCatching {
            val v = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                app.getSystemService(VibratorManager::class.java)?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                app.getSystemService(android.content.Context.VIBRATOR_SERVICE) as? Vibrator
            }
            vibrator = v
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                v?.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 500, 1000), 0))
            } else {
                @Suppress("DEPRECATION")
                v?.vibrate(longArrayOf(0, 500, 1000), 0)
            }
        }
        main.removeCallbacks(timeout)
        main.postDelayed(timeout, Notifications.RING_TIMEOUT_MS)
    }

    @Synchronized fun stop() {
        main.removeCallbacks(timeout)
        runCatching { tone?.stop() }
        runCatching { vibrator?.cancel() }
        tone = null
        vibrator = null
    }
}
