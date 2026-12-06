package com.alline.chat

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.Ringtone
import android.media.RingtoneManager
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateIntOffsetAsState
import androidx.compose.animation.core.animateIntSizeAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.VectorConverter
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import kotlin.math.roundToInt
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import com.alline.liquidglass.GlassBackdrop
import com.alline.liquidglass.GlassShape
import com.alline.liquidglass.GlassStyles
import com.alline.liquidglass.GlassSurface
import com.alline.liquidglass.components.GlassIconButton
import com.alline.liquidglass.glassSource
import com.alline.liquidglass.rememberGlassBackdrop
import com.twilio.audioswitch.AudioDevice
import io.livekit.android.LiveKit
import io.livekit.android.RoomOptions
import io.livekit.android.events.RoomEvent
import io.livekit.android.events.collect
import io.livekit.android.renderer.TextureViewRenderer
import io.livekit.android.room.Room
import io.livekit.android.room.participant.Participant
import io.livekit.android.room.track.CameraPosition
import io.livekit.android.room.track.LocalVideoTrack
import io.livekit.android.room.track.LocalVideoTrackOptions
import io.livekit.android.room.track.screencapture.ScreenCaptureParams
import io.livekit.android.room.track.VideoCaptureParameter
import io.livekit.android.room.track.VideoEncoding
import io.livekit.android.room.participant.VideoTrackPublishOptions
import io.livekit.android.room.participant.VideoTrackPublishDefaults
import io.livekit.android.room.track.Track
import io.livekit.android.room.track.VideoTrack
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext
import org.json.JSONObject

// ─────────────────────────────────────────────────────────────────────────────
//  Group calls (voice and video) on the LiveKit SFU.
//
//  The server only rings and mints tokens (POST /calls/token, the
//  sfu_call_invite / sfu_call_incoming / sfu_call_decline socket events); media
//  goes through the SFU. One room per group: starting a call in a group that
//  already has one simply joins it.
//
//  1:1 calls are untouched: they stay on WebRtcCallManager + CallScreen.
// ─────────────────────────────────────────────────────────────────────────────

/** One person in the call, as the screen draws them. */
data class GroupCallMember(
    val id: String,              // lower-case username
    val name: String,
    val isLocal: Boolean,
    val micOn: Boolean,
    val camOn: Boolean,
    val video: VideoTrack?,
    /** Their front camera while they send "Both" (CallInset): drawn as a floating window. */
    val inset: VideoTrack? = null,
)

enum class GroupCallPhase { Connecting, Live, Reconnecting, Failed }

class GroupCallSession(
    private val appContext: Context,
    val chatId: String,
    val title: String,
    val avatarUrl: String?,
    val startedWithVideo: Boolean,
    private val me: String,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    /**
     * Camera work runs here, one job at a time, never on the main thread.
     * Stopping a camera blocks until the driver lets go, and a driver in
     * trouble (two cameras at once) never did: the app froze, ANR.
     */
    private val camExecutor = java.util.concurrent.Executors.newSingleThreadExecutor { r ->
        Thread(r, "AllineGroupCam").apply { isDaemon = true }
    }
    private val camOps = camExecutor.asCoroutineDispatcher()
    var room: Room? = null; private set
    private var job: Job? = null

    var phase by mutableStateOf(GroupCallPhase.Connecting); private set
    var failure by mutableStateOf<String?>(null); private set
    var members by mutableStateOf<List<GroupCallMember>>(emptyList()); private set
    var speaking by mutableStateOf<Set<String>>(emptySet()); private set
    var micOn by mutableStateOf(true); private set
    var camOn by mutableStateOf(false); private set
    var speakerOn by mutableStateOf(true); private set
    var frontCamera by mutableStateOf(true); private set
    /** What the video button picked (front, back, screen, both, or off). */
    var videoMode by mutableStateOf(CallVideoMode.Off); private set
    /** The quality slider's choice; null until it's touched (LiveKit's defaults). */
    var quality by mutableStateOf<CallQuality?>(null); private set
    private var insetTrack: LocalVideoTrack? = null
    /** Wall-clock ms when the room first connected; 0 until then. */
    var connectedAt by mutableStateOf(0L); private set
    /** A short line that fades out by itself ("anna declined"). */
    var notice by mutableStateOf<String?>(null)

    fun connect() {
        val r = LiveKit.create(
            appContext,
            options = RoomOptions(
                adaptiveStream = true, dynacast = true,
                // Full HD from the camera and room to carry it; simulcast still gives
                // small tiles and slow networks a lighter copy.
                videoTrackCaptureDefaults = LocalVideoTrackOptions(captureParams = VideoCaptureParameter(1920, 1080, 30)),
                videoTrackPublishDefaults = VideoTrackPublishDefaults(videoEncoding = VideoEncoding(5_000_000, 30), simulcast = true),
            ),
        )
        room = r
        r.audioSwitchHandler?.apply {
            // A group call is a hands-free thing: headsets when there is one,
            // otherwise the loudspeaker. The earpiece is one tap away.
            preferredDeviceList = listOf(
                AudioDevice.BluetoothHeadset::class.java,
                AudioDevice.WiredHeadset::class.java,
                AudioDevice.Speakerphone::class.java,
                AudioDevice.Earpiece::class.java,
            )
            audioDeviceChangeListener = { _, selected -> speakerOn = selected is AudioDevice.Speakerphone }
        }
        job = scope.launch {
            launch {
                r.events.collect { e ->
                    when (e) {
                        is RoomEvent.ActiveSpeakersChanged ->
                            speaking = e.speakers.mapNotNull { it.identity?.value?.lowercase() }.toSet()
                        is RoomEvent.Reconnecting -> phase = GroupCallPhase.Reconnecting
                        is RoomEvent.Reconnected -> phase = GroupCallPhase.Live
                        is RoomEvent.Disconnected -> if (phase != GroupCallPhase.Failed) {
                            // Dropped for good (not by us): leave() cancels this job first.
                            fail("The call was disconnected.")
                        }
                        else -> Unit
                    }
                    // Any event can change who is here or what they publish; the
                    // room is the truth, so re-read it rather than patching state.
                    refresh()
                }
            }
            val creds = NetworkModule.groupCallToken(chatId)
            if (creds.token == null || creds.url == null) {
                fail(creds.error ?: "Couldn't start the call.")
                return@launch
            }
            try {
                r.connect(creds.url, creds.token)
                phase = GroupCallPhase.Live
                connectedAt = System.currentTimeMillis()
                runCatching { r.localParticipant.setMicrophoneEnabled(true) }
                if (startedWithVideo && hasCamera()) {
                    runCatching { r.localParticipant.setCameraEnabled(true) }.onSuccess { camOn = true; videoMode = CallVideoMode.Front }
                }
                refresh()
            } catch (e: Throwable) {
                android.util.Log.w("GroupCall", "connect failed: ${e.message}")
                fail("Couldn't connect to the call.")
            }
        }
    }

    private fun fail(message: String) {
        failure = message
        phase = GroupCallPhase.Failed
    }

    private fun hasCamera() =
        ContextCompat.checkSelfPermission(appContext, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

    private fun memberOf(p: Participant, local: Boolean): GroupCallMember {
        val id = (p.identity?.value ?: if (local) me else "").lowercase()
        // A shared screen wins over the camera: it's what they chose to show.
        val screen = p.getTrackPublication(Track.Source.SCREEN_SHARE)
        val screenTrack = (screen?.track as? VideoTrack)?.takeIf { screen?.muted == false }
        val pub = p.getTrackPublication(Track.Source.CAMERA)
        val track = screenTrack ?: pub?.track as? VideoTrack
        val cam = screenTrack != null || (track != null && pub?.muted == false)
        val insetPub = p.trackPublications.values.firstOrNull { it.name == CallInset.TRACK }
        val inset = (insetPub?.track as? VideoTrack)?.takeIf { insetPub?.muted == false }
        return GroupCallMember(
            id = id,
            name = if (local) "You" else (ProfileCache.name(id) ?: p.name?.takeIf { it.isNotBlank() } ?: id),
            isLocal = local,
            micOn = p.isMicrophoneEnabled,
            camOn = cam,
            video = if (cam) track else null,
            inset = if (cam) inset else null,
        )
    }

    private fun refresh() {
        val r = room ?: return
        val list = ArrayList<GroupCallMember>()
        list += memberOf(r.localParticipant, true)
        r.remoteParticipants.values
            .sortedBy { it.joinedAt ?: Long.MAX_VALUE }
            .forEach { list += memberOf(it, false) }
        members = list
    }

    fun toggleMic() {
        val r = room ?: return
        val next = !micOn
        scope.launch {
            runCatching { r.localParticipant.setMicrophoneEnabled(next) }.onSuccess { micOn = next; refresh() }
        }
    }

    private fun cameraTrack() =
        room?.localParticipant?.getTrackPublication(Track.Source.CAMERA)?.track as? LocalVideoTrack

    /** "Both": the front camera as a second, small track every receiver draws as a window. */
    private suspend fun publishInset(frontId: String) {
        val lp = room?.localParticipant ?: return
        if (insetTrack != null) return
        val capturer = livekit.org.webrtc.Camera2Capturer(appContext, frontId, null)
        val t = lp.createVideoTrack(
            CallInset.TRACK, capturer,
            LocalVideoTrackOptions(position = CameraPosition.FRONT, captureParams = VideoCaptureParameter(CallInset.HEIGHT, CallInset.WIDTH, CallInset.FPS)),
        )
        t.startCapture()
        lp.publishVideoTrack(
            t,
            VideoTrackPublishOptions(name = CallInset.TRACK, videoEncoding = VideoEncoding(CallInset.MAX_BPS, CallInset.FPS), simulcast = false, source = Track.Source.UNKNOWN),
        )
        insetTrack = t
    }

    /** What the camera captures when it's the only one: the slider's size, else Full HD. */
    private fun normalCaptureSize(): Pair<Int, Int> = quality?.let { it.width to it.height } ?: (1920 to 1080)

    /** Resize the running camera (landscape width x height). */
    private fun setCaptureSize(size: Pair<Int, Int>) {
        runCatching { cameraTrack()?.capturer?.changeCaptureFormat(size.first, size.second, 30) }
    }

    private fun dropInset(r: Room? = room) {
        val t = insetTrack ?: return
        insetTrack = null
        runCatching { r?.localParticipant?.unpublishTrack(t, true) }
        runCatching { t.stopCapture() }
    }

    /**
     * The video button's menu. Front / Back point the camera; Both keeps the back
     * camera and publishes the front one as a second track (publishInset) that every
     * receiver draws as a floating window; Screen publishes the screen instead.
     */
    fun setVideoMode(mode: CallVideoMode, projection: android.content.Intent?) {
        val r = room ?: return
        scope.launch {
            val lp = r.localParticipant
            try {
                val problem: String? = withContext(camOps) {
                    if (mode != CallVideoMode.Screen && lp.isScreenShareEnabled) lp.setScreenShareEnabled(false)
                    when (mode) {
                        CallVideoMode.Off -> { lp.setCameraEnabled(false); dropInset(); null }
                        CallVideoMode.Front, CallVideoMode.Back -> {
                            val wasBoth = insetTrack != null
                            dropInset()
                            val pos = if (mode == CallVideoMode.Front) CameraPosition.FRONT else CameraPosition.BACK
                            lp.setCameraEnabled(true)
                            cameraTrack()?.switchCamera(position = pos)
                            if (wasBoth) setCaptureSize(normalCaptureSize())
                            null
                        }
                        CallVideoMode.Both -> {
                            // A back + front pair this phone can run together, or nothing.
                            val ids = VideoModes.bothCameraIds(appContext)
                            if (ids == null) "This phone can't use both cameras at once" else {
                                // The back camera first, running and small enough to share
                                // (BOTH_MAX_SHORT_SIDE), then the front one joins it.
                                lp.setCameraEnabled(true)
                                setCaptureSize(1280 to VideoModes.BOTH_MAX_SHORT_SIDE)
                                cameraTrack()?.switchCamera(deviceId = ids.first, position = CameraPosition.BACK)
                                publishInset(ids.second)
                                null
                            }
                        }
                        CallVideoMode.Screen -> {
                            val data = projection
                            if (data == null) "Screen sharing wasn't allowed" else {
                                lp.setCameraEnabled(false)
                                dropInset()
                                lp.setScreenShareEnabled(true, ScreenCaptureParams(data))
                                null
                            }
                        }
                    }
                }
                if (problem != null) { notice = problem; refresh(); return@launch }
                videoMode = mode
                camOn = mode != CallVideoMode.Off
                frontCamera = mode == CallVideoMode.Front
            } catch (t: Throwable) {
                android.util.Log.w("GroupCall", "video mode $mode failed: ${t.message}")
                notice = if (mode == CallVideoMode.Screen) "Couldn't share the screen" else "Couldn't change the camera"
            }
            refresh()
        }
    }

    /**
     * The quality slider. New capture size and bitrate become the room's defaults,
     * and the camera is published again so they take effect (an encoding can't be
     * raised on a track that is already out).
     */
    fun changeQuality(q: CallQuality) {
        val r = room ?: return
        quality = q
        val mode = videoMode
        scope.launch {
            try {
                val pos = if (frontCamera) CameraPosition.FRONT else CameraPosition.BACK
                r.videoTrackCaptureDefaults = LocalVideoTrackOptions(position = pos, captureParams = VideoCaptureParameter(q.width, q.height, 30))
                r.videoTrackPublishDefaults = r.videoTrackPublishDefaults.copy(
                    videoEncoding = VideoEncoding(q.bps, 30),
                    degradationPreference = livekit.org.webrtc.RtpParameters.DegradationPreference.BALANCED,
                )
                if (mode != CallVideoMode.Off && mode != CallVideoMode.Screen) withContext(camOps) {
                    val lp = r.localParticipant
                    cameraTrack()?.let { lp.unpublishTrack(it, true) }
                    lp.setCameraEnabled(true)
                    if (mode == CallVideoMode.Both) setCaptureSize(1280 to VideoModes.BOTH_MAX_SHORT_SIDE)
                }
            } catch (t: Throwable) {
                android.util.Log.w("GroupCall", "quality ${q.label} failed: ${t.message}")
                notice = "Couldn't change the quality"
            }
            refresh()
        }
    }

    fun toggleSpeaker() {
        val h = room?.audioSwitchHandler ?: return
        val devices = h.availableAudioDevices
        val target = if (speakerOn) {
            devices.firstOrNull { it is AudioDevice.BluetoothHeadset }
                ?: devices.firstOrNull { it is AudioDevice.WiredHeadset }
                ?: devices.firstOrNull { it is AudioDevice.Earpiece }
        } else devices.firstOrNull { it is AudioDevice.Speakerphone }
        if (target != null) h.selectDevice(target)
    }

    fun leave() {
        job?.cancel(); job = null
        val r = room
        room = null
        scope.cancel()
        // Disconnecting stops the cameras, which blocks until the driver lets
        // go: on the camera thread, after anything still queued there, never
        // on the main thread (it froze the app on hang-up).
        camExecutor.execute {
            runCatching { dropInset(r) }
            r?.let { runCatching { it.disconnect() }; runCatching { it.release() } }
        }
        camExecutor.shutdown()
    }
}

data class GroupCallRing(val chatId: String, val title: String, val from: String, val video: Boolean)

/** App-wide group-call state. The host composable below is the only writer of [session]. */
object GroupCalls {
    data class Request(val chatId: String, val title: String, val avatarUrl: String?, val video: Boolean, val ring: Boolean)

    var request by mutableStateOf<Request?>(null); private set
    var incoming by mutableStateOf<GroupCallRing?>(null)
    var session by mutableStateOf<GroupCallSession?>(null)
    var minimized by mutableStateOf(false)

    val busy: Boolean get() = session != null

    /** Ask to start (or join) the call of a group. The host checks permissions and connects. */
    fun start(chatId: String, title: String, avatarUrl: String?, video: Boolean, ring: Boolean = true) {
        if (session?.chatId == chatId) { minimized = false; return }
        request = Request(chatId, title, avatarUrl, video, ring)
    }

    fun consumeRequest() { request = null }

    fun end(context: Context) {
        session?.leave()
        session = null
        minimized = false
        CallForegroundService.stop(context)
    }
}

// ─────────────────────────────────────────────────────────────────────────────
//  Host: mounted once at app level, above everything.
// ─────────────────────────────────────────────────────────────────────────────

@Composable
fun GroupCallHost(socket: io.socket.client.Socket?, me: String, appBackdrop: GlassBackdrop) {
    val context = LocalContext.current
    val session = GroupCalls.session
    val request = GroupCalls.request

    // ── ring in / declines ──
    DisposableEffect(socket, me) {
        val incoming = io.socket.emitter.Emitter.Listener { args ->
            val d = args.firstOrNull() as? JSONObject ?: return@Listener
            val chatId = d.optString("chatId")
            if (chatId.isBlank() || GroupCalls.busy || CallStateHolder.hasActiveCall || CallStateHolder.hasIncomingCall) return@Listener
            GroupCalls.incoming = GroupCallRing(
                chatId = chatId,
                title = d.optString("groupName", "Group"),
                from = d.optString("from"),
                video = d.optString("kind") != "audio",
            )
        }
        val declined = io.socket.emitter.Emitter.Listener { args ->
            val d = args.firstOrNull() as? JSONObject ?: return@Listener
            val s = GroupCalls.session ?: return@Listener
            if (d.optString("chatId") == s.chatId) {
                val who = d.optString("from")
                s.notice = "${ProfileCache.name(who) ?: who} declined"
            }
        }
        socket?.on("sfu_call_incoming", incoming)
        socket?.on("sfu_call_declined", declined)
        onDispose {
            socket?.off("sfu_call_incoming", incoming)
            socket?.off("sfu_call_declined", declined)
        }
    }

    // ── start: permissions, then connect ──
    fun begin(r: GroupCalls.Request) {
        GroupCalls.consumeRequest()
        if (CallStateHolder.hasActiveCall) {
            Toast.makeText(context, "Finish your current call first", Toast.LENGTH_SHORT).show()
            return
        }
        GroupCalls.session?.leave()
        val s = GroupCallSession(context.applicationContext, r.chatId, r.title, r.avatarUrl, r.video, me)
        GroupCalls.session = s
        GroupCalls.minimized = false
        s.connect()
        CallForegroundService.start(context, r.title)
        if (r.ring) socket?.emit("sfu_call_invite", JSONObject().apply {
            put("chatId", r.chatId); put("kind", if (r.video) "video" else "audio")
        })
    }
    val startPermissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { granted ->
        val r = GroupCalls.request ?: return@rememberLauncherForActivityResult
        if (granted[Manifest.permission.RECORD_AUDIO] == true ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        ) begin(r) else {
            GroupCalls.consumeRequest()
            Toast.makeText(context, "Alline needs the microphone for calls", Toast.LENGTH_SHORT).show()
        }
    }
    LaunchedEffect(request) {
        val r = request ?: return@LaunchedEffect
        val need = buildList {
            add(Manifest.permission.RECORD_AUDIO)
            if (r.video) add(Manifest.permission.CAMERA)
            if (Build.VERSION.SDK_INT >= 31) add(Manifest.permission.BLUETOOTH_CONNECT)
        }.filter { ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED }
        if (need.isEmpty()) begin(r) else startPermissions.launch(need.toTypedArray())
    }

    // PiP: a group call gets the window too, with the same mute and hang-up buttons.
    val inPip by CallStateHolder.inPipMode.collectAsState()
    LaunchedEffect(session) { CallStateHolder.hasGroupCall = session != null }
    DisposableEffect(session) {
        val s = session
        if (s != null) CallStateHolder.toggleMic = { s.toggleMic() }
        onDispose { if (s != null) CallStateHolder.toggleMic = null }
    }
    session?.let { s -> LaunchedEffect(s.micOn) { CallStateHolder.micOn = s.micOn } }

    // ── full screen ── (always while in PiP, even if it was minimized)
    AnimatedVisibility(
        visible = session != null && (!GroupCalls.minimized || inPip),
        enter = slideInVertically(spring(dampingRatio = 0.86f, stiffness = 320f)) { it / 3 } + fadeIn(tween(180)) +
            scaleIn(spring(dampingRatio = 0.86f, stiffness = 320f), initialScale = 0.94f),
        exit = slideOutVertically(tween(240)) { it / 3 } + fadeOut(tween(200)) + scaleOut(tween(240), targetScale = 0.94f),
    ) {
        // Keeps drawing the last session while the exit animation plays.
        val shown = remember { mutableStateOf(session) }
        if (session != null) shown.value = session
        shown.value?.let { s ->
            if (inPip) GroupCallPip(s) else GroupCallScreen(
                s,
                onMinimize = { GroupCalls.minimized = true },
                onLeave = { GroupCalls.end(context) },
            )
        }
    }

    // ── minimized: a glass pill under the status bar ──
    AnimatedVisibility(
        visible = session != null && GroupCalls.minimized && !inPip,
        enter = fadeIn(tween(200)) + scaleIn(spring(dampingRatio = 0.7f, stiffness = 420f), initialScale = 0.6f),
        exit = fadeOut(tween(160)) + scaleOut(tween(160), targetScale = 0.6f),
        modifier = Modifier.fillMaxWidth().statusBarsPadding().padding(top = 6.dp),
    ) {
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
            session?.let { s -> MiniCallPill(s, appBackdrop) { GroupCalls.minimized = false } }
        }
    }

    // ── incoming ──
    val ring = GroupCalls.incoming
    AnimatedVisibility(
        visible = ring != null && session == null,
        enter = fadeIn(tween(220)) + scaleIn(tween(260), initialScale = 1.06f),
        exit = fadeOut(tween(200)) + scaleOut(tween(220), targetScale = 1.06f),
    ) {
        val shown = remember { mutableStateOf(ring) }
        if (ring != null) shown.value = ring
        shown.value?.let { r ->
            IncomingGroupCall(
                r,
                onDecline = {
                    Notifications.cancelCall(context)
                    GroupCalls.incoming = null
                    socket?.emit("sfu_call_decline", JSONObject().apply { put("chatId", r.chatId) })
                },
                onJoin = {
                    Notifications.cancelCall(context)
                    (context as? MainActivity)?.dismissKeyguardForCall()
                    GroupCalls.incoming = null
                    GroupCalls.start(r.chatId, r.title, ProfileCache.avatar(r.chatId), r.video, ring = false)
                },
                onTimeout = { Notifications.cancelCall(context); GroupCalls.incoming = null },
            )
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
//  The call
// ─────────────────────────────────────────────────────────────────────────────

internal val CallStageBg = Color(0xFF0A0A0D)
internal val CallDanger = Color(0xFFFF3B30)
internal val CallGo = Color(0xFF34C759)
private const val MAX_TILES = 6

internal fun clock(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, (s % 3600) / 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}

@Composable
internal fun rememberElapsed(since: Long): Long {
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(since) { while (true) { now = System.currentTimeMillis(); delay(1000) } }
    return if (since == 0L) 0L else now - since
}

/** Where each tile sits, in pixels, for the grid or with one person in the spotlight. */
internal fun tileRects(
    ids: List<String>, focus: String?, w: Int, h: Int, gap: Int, stripH: Int, stripW: Int, dock: Int,
): Map<String, Pair<IntOffset, IntSize>> {
    val out = HashMap<String, Pair<IntOffset, IntSize>>()
    val n = ids.size
    if (n == 0) return out
    if (focus != null && n > 1 && focus in ids) {
        // Spotlight: one person takes the stage, the rest wait in a strip above the dock.
        out[focus] = IntOffset(0, 0) to IntSize(w, h)
        val rest = ids.filter { it != focus }
        val total = rest.size * stripW + (rest.size - 1) * gap
        var x = ((w - total) / 2).coerceAtLeast(gap)
        val y = h - dock - stripH - gap
        for (id in rest) { out[id] = IntOffset(x, y) to IntSize(stripW, stripH); x += stripW + gap }
        return out
    }
    val cols = if (n <= 2) 1 else 2
    val rows = (n + cols - 1) / cols
    val th = (h - gap * (rows - 1)) / rows
    ids.forEachIndexed { i, id ->
        val row = i / cols
        val col = i % cols
        // A lone tile on the last row takes the full width.
        val alone = cols == 2 && i == n - 1 && n % 2 == 1
        val tw = if (alone || cols == 1) w else (w - gap) / 2
        out[id] = IntOffset(if (alone) 0 else col * (tw + gap), row * (th + gap)) to IntSize(tw, th)
    }
    return out
}

/**
 * The PiP window of a group call: whoever is talking (or else the first person
 * with their camera on), filling the window. No chrome: the system draws the
 * buttons.
 */
@Composable
private fun GroupCallPip(s: GroupCallSession) {
    val others = s.members.filter { !it.isLocal }
    val m = others.firstOrNull { it.id in s.speaking } ?: others.firstOrNull { it.video != null } ?: others.firstOrNull()
    val room = s.room
    Box(Modifier.fillMaxSize().background(CallStageBg), contentAlignment = Alignment.Center) {
        val v = m?.video
        if (m != null && v != null && room != null) key(v) { LkVideo(room, v, mirror = false, Modifier.fillMaxSize()) }
        else LiquidAvatar(name = m?.id ?: s.title, avatarUrl = m?.let { ProfileCache.avatar(it.id) }, fontSize = 24.sp, modifier = Modifier.size(64.dp))
        if (m != null && m.id in s.speaking) Box(Modifier.fillMaxSize().border(3.dp, CallGo))
    }
}

@Composable
private fun GroupCallScreen(s: GroupCallSession, onMinimize: () -> Unit, onLeave: () -> Unit) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val backdrop = rememberGlassBackdrop()
    var focus by remember { mutableStateOf<String?>(null) }
    val elapsed = rememberElapsed(s.connectedAt)
    BackHandler(onBack = onMinimize)


    // The notice shows for a moment, then clears itself.
    LaunchedEffect(s.notice) { if (s.notice != null) { delay(2600); s.notice = null } }

    val all = s.members
    val shown = if (all.size > MAX_TILES) all.take(MAX_TILES - 1) else all
    val overflow = all.size - shown.size
    val ids = shown.map { it.id } + if (overflow > 0) listOf("+more") else emptyList()
    if (focus != null && focus !in ids) focus = null

    Box(Modifier.fillMaxSize().background(CallStageBg)) {
        // ── the stage: everything glass refracts ──
        BoxWithConstraints(
            Modifier
                .fillMaxSize()
                .glassSource(backdrop)
                .background(CallStageBg)
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(start = 8.dp, end = 8.dp, top = 64.dp, bottom = 8.dp)
        ) {
            val w = constraints.maxWidth
            val h = constraints.maxHeight
            val rects = with(density) {
                tileRects(ids, focus, w, h, 8.dp.roundToPx(), 112.dp.roundToPx(), 84.dp.roundToPx(), 92.dp.roundToPx())
            }
            // Strip tiles draw above the spotlight.
            val ordered = if (focus != null) shown.sortedBy { if (it.id == focus) 0 else 1 } else shown
            for (m in ordered) {
                key(m.id) {
                    val (pos, size) = rects[m.id] ?: (IntOffset.Zero to IntSize(w, h))
                    MemberTile(
                        s, m, pos, size,
                        speaking = m.id in s.speaking && m.micOn,
                        small = focus != null && m.id != focus,
                        onTap = { focus = if (focus == m.id || all.size < 2) null else m.id },
                    )
                }
            }
            if (overflow > 0) key("+more") {
                val (pos, size) = rects["+more"] ?: (IntOffset.Zero to IntSize(0, 0))
                OverflowTile(overflow, pos, size, small = focus != null)
            }

            // Alone, connecting or failed: say so in the middle of the stage.
            val status = when {
                s.phase == GroupCallPhase.Failed -> s.failure ?: "Call failed"
                s.phase == GroupCallPhase.Connecting -> "Connecting…"
                s.phase == GroupCallPhase.Reconnecting -> "Reconnecting…"
                all.size <= 1 -> "Waiting for others to join"
                else -> null
            }
            AnimatedVisibility(
                visible = status != null,
                enter = fadeIn() + scaleIn(initialScale = 0.9f),
                exit = fadeOut() + scaleOut(targetScale = 0.9f),
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 112.dp),
            ) {
                val text = remember { mutableStateOf(status) }
                if (status != null) text.value = status
                Text(
                    text.value ?: "",
                    color = Color.White.copy(0.92f), fontSize = 14.sp, fontWeight = FontWeight.Medium,
                    modifier = Modifier.clip(CircleShape).background(Color.Black.copy(0.45f)).padding(horizontal = 14.dp, vertical = 8.dp),
                )
            }
        }

        // ── header ──
        Row(
            Modifier.fillMaxWidth().statusBarsPadding().padding(start = 12.dp, end = 104.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            GlassIconButton(
                onClick = onMinimize, backdrop = backdrop, icon = AppIcons.KeyboardArrowDown,
                contentDescription = "Minimize call", size = 44.dp, iconSize = 18.dp,
            )
            Spacer(Modifier.width(10.dp))
            GlassSurface(backdrop, Modifier.height(44.dp).weight(1f, fill = false)) {
                Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        s.title, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
                        maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false),
                    )
                    Spacer(Modifier.width(8.dp))
                    val sub = if (s.connectedAt == 0L) "calling" else "${all.size} · ${clock(elapsed)}"
                    AnimatedContent(
                        sub, transitionSpec = { fadeIn(tween(160)) togetherWith fadeOut(tween(120)) }, label = "callSub",
                    ) { Text(it, color = Color.White.copy(0.7f), fontSize = 13.sp, maxLines = 1) }
                }
            }
        }

        // ── quality (while my camera is on) ──
        AnimatedVisibility(
            visible = s.camOn && s.videoMode != CallVideoMode.Screen,
            enter = fadeIn() + scaleIn(initialScale = 0.8f), exit = fadeOut() + scaleOut(targetScale = 0.8f),
            modifier = Modifier.align(Alignment.TopEnd),
        ) { QualityControl(backdrop, s.quality, onChange = { s.changeQuality(it) }) }

        // ── notice ("anna declined") ──
        AnimatedVisibility(
            visible = s.notice != null,
            enter = fadeIn() + slideInVertically { -it },
            exit = fadeOut() + slideOutVertically { -it },
            modifier = Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = 66.dp),
        ) {
            val text = remember { mutableStateOf(s.notice) }
            if (s.notice != null) text.value = s.notice
            Text(
                text.value ?: "", color = Color.White, fontSize = 13.sp,
                modifier = Modifier.clip(CircleShape).background(Color.Black.copy(0.55f)).padding(horizontal = 14.dp, vertical = 7.dp),
            )
        }

        // ── dock ──
        Row(
            Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 18.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            DockButton(backdrop, if (s.micOn) AppIcons.Mic else AppIcons.MicOff, if (s.micOn) "Mute" else "Unmute", lit = !s.micOn) { s.toggleMic() }
            VideoModeButton(backdrop, s.videoMode) { mode, data -> s.setVideoMode(mode, data) }
            DockButton(backdrop, AppIcons.VolumeUp, if (s.speakerOn) "Speaker off" else "Speaker on", lit = s.speakerOn) { s.toggleSpeaker() }
            GlassIconButton(
                onClick = onLeave, backdrop = backdrop, icon = AppIcons.CallEnd, contentDescription = "Leave call",
                style = GlassStyles.tinted(CallDanger), size = 58.dp, iconSize = 26.dp,
            )
        }
    }
}

/** A dock control. [lit] is the "off" look: a white disc, so a muted mic is obvious at a glance. */
@Composable
internal fun DockButton(backdrop: GlassBackdrop, icon: ImageVector, label: String, lit: Boolean = false, onClick: () -> Unit) {
    val pop by animateFloatAsState(if (lit) 1.06f else 1f, spring(dampingRatio = 0.5f, stiffness = 500f), label = "dockPop")
    GlassIconButton(
        onClick = onClick, backdrop = backdrop, icon = icon, contentDescription = label,
        style = if (lit) GlassStyles.tinted(Color.White, 0.92f) else GlassStyles.Regular,
        size = 58.dp, iconSize = 24.dp, modifier = Modifier.scale(pop),
    )
}

/**
 * The in-call quality control: a glass chip with the current quality; tap it and a
 * glass panel drops down with a three-step slider (1080p, 1440p, 2160p). The choice
 * is applied when the finger lets go, not on every step of the drag.
 */
@Composable
internal fun QualityControl(backdrop: GlassBackdrop, quality: CallQuality?, onChange: (CallQuality) -> Unit, sendingHeight: Int = 0) {
    // What really goes out, when the connection holds it below the choice.
    val sendingLabel = if (sendingHeight >= 300) "${listOf(2160, 1440, 1080, 720, 540, 360).firstOrNull { sendingHeight >= it - 40 } ?: sendingHeight}p" else null
    val limited = quality != null && sendingHeight in 300 until (quality.height - 40)
    var open by remember { mutableStateOf(false) }
    val steps = CallQuality.entries
    var pos by remember(quality) { mutableStateOf((quality ?: CallQuality.P1080).ordinal / (steps.size - 1f)) }
    val shown = steps[(pos * (steps.size - 1)).roundToInt().coerceIn(0, steps.size - 1)]
    Column(
        Modifier.statusBarsPadding().padding(top = 8.dp, end = 12.dp),
        horizontalAlignment = Alignment.End,
    ) {
        GlassSurface(
            backdrop,
            Modifier.height(44.dp)
                .clickable(remember { MutableInteractionSource() }, indication = null) { open = !open }
                .semantics { contentDescription = "Video quality, ${quality?.label ?: "automatic"}" },
        ) {
            Row(Modifier.padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(quality?.label ?: "Auto", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                AnimatedVisibility(limited && sendingLabel != null, enter = fadeIn() + expandHorizontally(), exit = fadeOut() + shrinkHorizontally()) {
                    Text(" · ${sendingLabel ?: ""}", color = Color.White.copy(0.6f), fontSize = 13.sp)
                }
                Spacer(Modifier.width(6.dp))
                val turn by animateFloatAsState(if (open) 180f else 0f, spring(dampingRatio = 0.7f), label = "qChevron")
                Icon(AppIcons.KeyboardArrowDown, null, tint = Color.White.copy(0.8f), modifier = Modifier.size(12.dp).graphicsLayer { rotationZ = turn })
            }
        }
        AnimatedVisibility(
            visible = open,
            enter = fadeIn(tween(160)) + scaleIn(spring(dampingRatio = 0.75f, stiffness = 420f), initialScale = 0.85f,
                transformOrigin = androidx.compose.ui.graphics.TransformOrigin(1f, 0f)),
            exit = fadeOut(tween(120)) + scaleOut(tween(160), targetScale = 0.85f,
                transformOrigin = androidx.compose.ui.graphics.TransformOrigin(1f, 0f)),
        ) {
            GlassSurface(backdrop, Modifier.padding(top = 8.dp).width(264.dp), shape = GlassShape.rounded(24.dp)) {
                Column(Modifier.padding(horizontal = 18.dp, vertical = 16.dp)) {
                    Text("Video quality", color = Color.White.copy(0.7f), fontSize = 13.sp)
                    AnimatedContent(shown.label, transitionSpec = { fadeIn(tween(140)) togetherWith fadeOut(tween(100)) }, label = "qLabel") {
                        Text(it, color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.Bold)
                    }
                    Spacer(Modifier.height(10.dp))
                    com.alline.liquidglass.components.GlassSlider(
                        value = pos,
                        onValueChange = { pos = it },
                        backdrop = backdrop,
                        steps = steps.size - 2,
                        onValueChangeFinished = { onChange(steps[(pos * (steps.size - 1)).roundToInt().coerceIn(0, steps.size - 1)]) },
                    )
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        steps.forEach { q ->
                            Text(q.label, color = Color.White.copy(if (q == shown) 0.95f else 0.5f), fontSize = 12.sp, fontWeight = FontWeight.Medium)
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    if (sendingLabel != null) {
                        Text(
                            if (limited) "Sending $sendingLabel now: your connection can't carry more." else "Sending $sendingLabel now.",
                            color = if (limited) Color(0xFFFFD60A) else Color.White.copy(0.75f), fontSize = 13.sp,
                        )
                        Spacer(Modifier.height(6.dp))
                    }
                    Text(
                        "This is the most it will send. The picture follows your connection: about 5 Mb/s of upload for 1080p, 9 for 1440p.",
                        color = Color.White.copy(0.55f), fontSize = 12.sp, lineHeight = 16.sp,
                    )
                }
            }
        }
    }
}

/**
 * The dock's video button: always opens the app's glass menu, upwards from the
 * dock as iOS does: Front, Back, Share screen, Both, and a way to turn video off
 * while it's on. Asks for the camera or the screen-capture permission as needed.
 * Group and 1:1 calls.
 */
@Composable
internal fun VideoModeButton(
    backdrop: GlassBackdrop,
    mode: CallVideoMode,
    onPick: (CallVideoMode, android.content.Intent?) -> Unit,
) {
    val context = LocalContext.current
    var waiting by remember { mutableStateOf<CallVideoMode?>(null) }
    val projection = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        if (r.resultCode == android.app.Activity.RESULT_OK && r.data != null) onPick(CallVideoMode.Screen, r.data)
    }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        val m = waiting
        waiting = null
        if (ok && m != null) onPick(m, null)
        else if (!ok) Toast.makeText(context, "Allow the camera to turn your video on", Toast.LENGTH_SHORT).show()
    }
    fun withCamera(m: CallVideoMode) {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) onPick(m, null)
        else { waiting = m; camera.launch(Manifest.permission.CAMERA) }
    }
    fun pick(m: CallVideoMode) {
        when (m) {
            CallVideoMode.Off -> onPick(m, null)
            CallVideoMode.Screen -> {
                val mpm = context.getSystemService(android.media.projection.MediaProjectionManager::class.java)
                runCatching { projection.launch(mpm.createScreenCaptureIntent()) }
            }
            CallVideoMode.Both ->
                if (VideoModes.bothSupported(context)) withCamera(m)
                else Toast.makeText(context, "This phone can't use both cameras at once", Toast.LENGTH_SHORT).show()
            else -> withCamera(m)
        }
    }
    val on = mode != CallVideoMode.Off
    val options = buildList {
        add(AppDropdownOption("Front", AppIcons.Person) { pick(CallVideoMode.Front) })
        add(AppDropdownOption("Back", AppIcons.PhotoCamera) { pick(CallVideoMode.Back) })
        add(AppDropdownOption("Share screen", AppIcons.Devices) { pick(CallVideoMode.Screen) })
        add(AppDropdownOption("Both", AppIcons.FileSlides) { pick(CallVideoMode.Both) })
        if (on) add(AppDropdownOption(
            if (mode == CallVideoMode.Screen) "Stop sharing" else "Turn off video", AppIcons.VideocamOff, isDestructive = true,
        ) { pick(CallVideoMode.Off) })
    }
    val pop by animateFloatAsState(if (!on) 1.06f else 1f, spring(dampingRatio = 0.5f, stiffness = 500f), label = "videoPop")
    AppDropdown(
        backdrop = backdrop,
        options = options,
        modifier = Modifier.scale(pop),
        icon = when (mode) {
            CallVideoMode.Off -> AppIcons.VideocamOff
            CallVideoMode.Screen -> AppIcons.Devices
            CallVideoMode.Both -> AppIcons.FileSlides
            else -> AppIcons.Videocam
        },
        size = 58.dp,
        iconSize = 24.dp,
        // Off is the white disc, like a muted mic.
        style = if (on) GlassStyles.Regular else GlassStyles.tinted(Color.White, 0.92f),
        contentDescription = "Video",
    )
}

@Composable
private fun MemberTile(
    s: GroupCallSession, m: GroupCallMember, pos: IntOffset, size: IntSize,
    speaking: Boolean, small: Boolean, onTap: () -> Unit,
) {
    val room = s.room
    val video = m.video
    val inset = m.inset
    CallTile(
        id = m.id, name = m.name, avatarUrl = ProfileCache.avatar(m.id), micOn = m.micOn,
        pos = pos, size = size, speaking = speaking, small = small, onTap = onTap,
        video = if (video != null && room != null) {
            { mod -> key(video) { LkVideo(room, video, mirror = m.isLocal && s.frontCamera, mod) } }
        } else null,
        inset = if (inset != null && room != null) {
            { mod -> key(inset) { LkVideo(room, inset, mirror = m.isLocal, mod) } }
        } else null,
    )
}

/** One person on the call stage: their video when there is any, otherwise their avatar. Group and 1:1 calls. */
@Composable
internal fun CallTile(
    id: String, name: String, avatarUrl: String?, micOn: Boolean, pos: IntOffset, size: IntSize,
    speaking: Boolean, small: Boolean, onTap: () -> Unit,
    video: (@Composable (Modifier) -> Unit)?,
    /** Their second camera ("Both"): a floating window over the video. */
    inset: (@Composable (Modifier) -> Unit)? = null,
) {
    val density = LocalDensity.current
    // Tap the window to trade places with the big picture.
    var swapped by remember { mutableStateOf(false) }
    if (inset == null && swapped) swapped = false
    val mainVideo = if (swapped) inset else video
    val windowVideo = if (swapped) video else inset
    val move = spring<IntOffset>(dampingRatio = 0.82f, stiffness = 380f)
    val grow = spring<IntSize>(dampingRatio = 0.82f, stiffness = 380f)
    val aPos by animateIntOffsetAsState(pos, move, label = "tilePos")
    val aSize by animateIntSizeAsState(size, grow, label = "tileSize")
    // Arrive with a little pop rather than appearing.
    val enter = remember { Animatable(0f) }
    LaunchedEffect(Unit) { enter.animateTo(1f, spring(dampingRatio = 0.7f, stiffness = 360f)) }
    val ring by animateDpAsState(if (speaking) 3.dp else 0.dp, tween(160), label = "ring")
    val ringColor by animateColorAsState(if (speaking) CallGo else Color.Transparent, tween(160), label = "ringColor")
    val corner by animateDpAsState(if (small) 18.dp else 26.dp, label = "corner")
    val shape = RoundedCornerShape(corner)
    val tint = lerp(avatarColorFor(id), Color.Black, 0.72f)

    Box(
        Modifier
            .offset { aPos }
            .size(with(density) { aSize.width.toDp() }, with(density) { aSize.height.toDp() })
            .graphicsLayer { val k = 0.86f + 0.14f * enter.value; scaleX = k; scaleY = k; alpha = enter.value.coerceIn(0f, 1f) }
            .clip(shape)
            .background(tint)
            .border(ring, ringColor, shape)
            .clickable(remember { MutableInteractionSource() }, indication = null, onClick = onTap)
            .semantics { contentDescription = name + if (speaking) ", speaking" else "" },
        contentAlignment = Alignment.Center,
    ) {
        // Video fades in over the avatar, and back out when the camera goes off.
        val avatarAlpha by animateFloatAsState(if (mainVideo != null) 0f else 1f, tween(220), label = "avatarAlpha")
        mainVideo?.invoke(Modifier.fillMaxSize())
        if (!small) FloatingWindow(windowVideo, aSize) { swapped = !swapped }
        if (avatarAlpha > 0.01f) {
            val pulse by animateFloatAsState(if (speaking) 1.08f else 1f, spring(dampingRatio = 0.45f, stiffness = 300f), label = "avatarPulse")
            LiquidAvatar(
                name = id,
                avatarUrl = avatarUrl,
                fontSize = if (small) 18.sp else 30.sp,
                modifier = Modifier.size(if (small) 44.dp else 96.dp).scale(pulse).alpha(avatarAlpha),
            )
        }
        // Name, with a slashed mic when muted. Top-left, clear of the dock.
        if (!small) Row(
            Modifier.align(Alignment.TopStart).padding(10.dp).clip(CircleShape).background(Color.Black.copy(0.42f))
                .padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(name, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            AnimatedVisibility(!micOn, enter = fadeIn() + expandHorizontally(), exit = fadeOut() + shrinkHorizontally()) {
                Icon(AppIcons.MicOff, "Muted", tint = Color.White.copy(0.85f), modifier = Modifier.padding(start = 6.dp).size(13.dp))
            }
        }
    }
}

/**
 * The "Both" window: a rounded portrait window on a glass rim that floats over a
 * tile. Drag it anywhere; let go and it glides to the nearest corner. Tap it and
 * it trades places with the big picture. Drawn by the app, so it is crisp on any
 * screen and never part of the video.
 */
@Composable
private fun FloatingWindow(video: (@Composable (Modifier) -> Unit)?, tile: IntSize, onTap: () -> Unit) {
    val density = LocalDensity.current
    val short = minOf(tile.width, tile.height)
    if (short <= 0) return
    val w = (short * 0.30f).coerceAtLeast(with(density) { 72.dp.toPx() })
    val h = w * 4f / 3f
    val m = with(density) { 10.dp.toPx() }
    val maxX = (tile.width - w - m).coerceAtLeast(m)
    val maxY = (tile.height - h - m - with(density) { 44.dp.toPx() }).coerceAtLeast(m)  // above the dock
    // Which corner it lives in, not where: the tile grows from nothing as it appears,
    // and a position taken then would land top-left. 0 = top-right, the default.
    val corners = listOf(Offset(maxX, m), Offset(m, m), Offset(maxX, maxY), Offset(m, maxY))
    var corner by remember { mutableStateOf(0) }
    val pos = remember { Animatable(corners[0], Offset.VectorConverter) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(tile, corner) { pos.snapTo(corners[corner]) }
    val shown = remember { MutableTransitionState(false) }
    shown.targetState = video != null
    if (!shown.currentState && !shown.targetState) return
    val latest = remember { mutableStateOf(video) }
    if (video != null) latest.value = video

    AnimatedVisibility(
        visibleState = shown,
        enter = fadeIn(tween(180)) + scaleIn(spring(dampingRatio = 0.6f, stiffness = 420f), initialScale = 0.7f),
        exit = fadeOut(tween(160)) + scaleOut(tween(180), targetScale = 0.7f),
    ) {
        val shape = RoundedCornerShape(18.dp)
        Box(
            Modifier
                .offset { IntOffset(pos.value.x.roundToInt(), pos.value.y.roundToInt()) }
                .size(with(density) { w.toDp() }, with(density) { h.toDp() })
                .shadow(14.dp, shape, clip = false, ambientColor = Color.Black.copy(0.5f), spotColor = Color.Black.copy(0.6f))
                .clip(shape)
                .background(Color(0xFF1C1C21))
                .border(1.dp, Color.White.copy(0.35f), shape)
                .pointerInput(maxX, maxY) {
                    detectDragGestures(
                        onDrag = { change, drag ->
                            change.consume()
                            val next = Offset((pos.value.x + drag.x).coerceIn(m, maxX), (pos.value.y + drag.y).coerceIn(m, maxY))
                            scope.launch { pos.snapTo(next) }
                        },
                        onDragEnd = {
                            val i = corners.indices.minBy { (corners[it] - pos.value).getDistanceSquared() }
                            scope.launch {
                                pos.animateTo(corners[i], spring(dampingRatio = 0.75f, stiffness = 320f))
                                corner = i
                            }
                        },
                    )
                }
                .pointerInput(Unit) { detectTapGestures { onTap() } }
                .semantics { contentDescription = "Front camera window. Tap to swap, drag to move." },
        ) {
            latest.value?.invoke(Modifier.fillMaxSize())
        }
    }
}

@Composable
private fun OverflowTile(count: Int, pos: IntOffset, size: IntSize, small: Boolean) {
    val density = LocalDensity.current
    val aPos by animateIntOffsetAsState(pos, spring(dampingRatio = 0.82f, stiffness = 380f), label = "morePos")
    val aSize by animateIntSizeAsState(size, spring(dampingRatio = 0.82f, stiffness = 380f), label = "moreSize")
    Box(
        Modifier
            .offset { aPos }
            .size(with(density) { aSize.width.toDp() }, with(density) { aSize.height.toDp() })
            .clip(RoundedCornerShape(if (small) 18.dp else 26.dp))
            .background(Color(0xFF1C1C21)),
        contentAlignment = Alignment.Center,
    ) {
        Text("+$count", color = Color.White, fontSize = if (small) 18.sp else 28.sp, fontWeight = FontWeight.SemiBold)
    }
}

/** One LiveKit video track on a TextureView (a TextureView, so glass can refract it). */
@Composable
private fun LkVideo(room: Room, track: VideoTrack, mirror: Boolean, modifier: Modifier = Modifier) {
    var view by remember { mutableStateOf<TextureViewRenderer?>(null) }
    AndroidView(
        factory = { ctx ->
            TextureViewRenderer(ctx).apply {
                room.initVideoRenderer(this)
                setScalingType(livekit.org.webrtc.RendererCommon.ScalingType.SCALE_ASPECT_FILL)
                setMirror(mirror)
                view = this
            }
        },
        update = { it.setMirror(mirror) },
        onRelease = { runCatching { it.release() } },
        modifier = modifier,
    )
    DisposableEffect(track, view) {
        val v = view
        if (v != null) runCatching { track.addRenderer(v) }
        onDispose { if (v != null) runCatching { track.removeRenderer(v) } }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
//  Minimized pill
// ─────────────────────────────────────────────────────────────────────────────

@Composable
private fun MiniCallPill(s: GroupCallSession, backdrop: GlassBackdrop, onExpand: () -> Unit) {
    val elapsed = rememberElapsed(s.connectedAt)
    CallPill(s.title, if (s.connectedAt == 0L) "calling" else clock(elapsed), backdrop, onExpand)
}

/** A minimized call: a glass pill with a live dot, who, and the time. Group and 1:1 calls. */
@Composable
internal fun CallPill(title: String, status: String, backdrop: GlassBackdrop, onExpand: () -> Unit, modifier: Modifier = Modifier) {
    val beat by rememberInfiniteTransition(label = "live").animateFloat(
        0.45f, 1f, infiniteRepeatable(tween(900, easing = LinearEasing), RepeatMode.Reverse), label = "liveDot",
    )
    GlassSurface(
        backdrop,
        modifier.height(40.dp).clickable(remember { MutableInteractionSource() }, indication = null, onClick = onExpand)
            .semantics { contentDescription = "Return to call" },
    ) {
        Row(Modifier.padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(8.dp).alpha(beat).background(CallGo, CircleShape))
            Spacer(Modifier.width(8.dp))
            Text(
                title, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                color = com.alline.liquidglass.LocalGlassContentColor.current, modifier = Modifier.width(IntrinsicMaxTitle),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                status, fontSize = 13.sp,
                color = com.alline.liquidglass.LocalGlassContentColor.current.copy(alpha = 0.7f),
            )
        }
    }
}
private val IntrinsicMaxTitle = 120.dp

// ─────────────────────────────────────────────────────────────────────────────
//  Incoming
// ─────────────────────────────────────────────────────────────────────────────

@Composable
private fun IncomingGroupCall(ring: GroupCallRing, onDecline: () -> Unit, onJoin: () -> Unit, onTimeout: () -> Unit) {
    val context = LocalContext.current
    BackHandler(onBack = onDecline)

    // Ring with the ringtone from Settings → Calls; stop the moment this leaves
    // the screen. Same rules as a 1:1 ring: quiet when the call notification is
    // already ringing, and Do Not Disturb / silent mode decide (CallScreen.kt).
    DisposableEffect(Unit) {
        var tone: Ringtone? = null
        val allowed = !Notifications.callNotificationUp && incomingRingAllowance(context).sound
        if (allowed) runCatching {
            val uri = CallSettings.ringtoneUri(context) ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
            tone = RingtoneManager.getRingtone(context, uri)?.apply {
                if (Build.VERSION.SDK_INT >= 28) isLooping = true
                audioAttributes = android.media.AudioAttributes.Builder()
                    .setUsage(android.media.AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
                    .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
                play()
            }
        }
        onDispose { runCatching { tone?.stop() } }
    }
    LaunchedEffect(ring) { delay(40_000); onTimeout() }

    val caller = ProfileCache.name(ring.from) ?: ring.from
    IncomingCallView(
        title = ring.title,
        subtitle = "$caller started a group ${if (ring.video) "video" else "voice"} call",
        avatarName = ring.title, avatarUrl = ProfileCache.avatar(ring.chatId), video = ring.video,
        acceptLabel = "Join", onDecline = onDecline, onAccept = onJoin,
    )
}

/** The ringing screen: who, a pulsing avatar, and Decline / Accept on glass. Group and 1:1 calls. */
@Composable
internal fun IncomingCallView(
    title: String, subtitle: String, avatarName: String, avatarUrl: String?, video: Boolean,
    acceptLabel: String, onDecline: () -> Unit, onAccept: () -> Unit,
) {
    val backdrop = rememberGlassBackdrop()
    val wave = rememberInfiniteTransition(label = "ring")
    val w1 by wave.animateFloat(0f, 1f, infiniteRepeatable(tween(1800, easing = LinearEasing)), label = "w1")
    val w2 by wave.animateFloat(0f, 1f, infiniteRepeatable(tween(1800, 900, LinearEasing)), label = "w2")

    Box(Modifier.fillMaxSize().background(CallStageBg)) {
        Column(
            Modifier.fillMaxSize().glassSource(backdrop).background(CallStageBg).statusBarsPadding().padding(top = 96.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(contentAlignment = Alignment.Center, modifier = Modifier.size(220.dp)) {
                for (t in listOf(w1, w2)) Box(
                    Modifier.size(128.dp).scale(1f + 0.7f * t).alpha((1f - t) * 0.5f).border(2.dp, Color.White, CircleShape)
                )
                LiquidAvatar(name = avatarName, avatarUrl = avatarUrl, fontSize = 44.sp, modifier = Modifier.size(128.dp))
            }
            Spacer(Modifier.height(20.dp))
            Text(title, color = Color.White, fontSize = 30.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 32.dp))
            Spacer(Modifier.height(6.dp))
            Text(subtitle, color = Color.White.copy(0.7f), fontSize = 16.sp)
        }
        Row(
            Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 56.dp),
            horizontalArrangement = Arrangement.spacedBy(72.dp),
        ) {
            RingButton(backdrop, AppIcons.CallEnd, "Decline", CallDanger, onDecline)
            RingButton(backdrop, if (video) AppIcons.Videocam else AppIcons.Call, acceptLabel, CallGo, onAccept)
        }
    }
}

@Composable
internal fun RingButton(backdrop: GlassBackdrop, icon: ImageVector, label: String, color: Color, onClick: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        GlassIconButton(
            onClick = onClick, backdrop = backdrop, icon = icon, contentDescription = label,
            style = GlassStyles.tinted(color), size = 72.dp, iconSize = 30.dp,
        )
        Spacer(Modifier.height(8.dp))
        Text(label, color = Color.White.copy(0.85f), fontSize = 13.sp, fontWeight = FontWeight.Medium)
    }
}
