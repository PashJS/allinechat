package com.alline.chat

import android.content.Context
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.lifecycle.LifecycleOwner
import org.json.JSONObject
import org.webrtc.AudioSource
import org.webrtc.AudioTrack
import org.webrtc.Camera1Enumerator
import org.webrtc.Camera2Capturer
import org.webrtc.Camera2Enumerator
import org.webrtc.CameraEnumerator
import org.webrtc.CameraVideoCapturer
import org.webrtc.DefaultVideoDecoderFactory
import org.webrtc.DefaultVideoEncoderFactory
import org.webrtc.EglBase
import org.webrtc.IceCandidate
import org.webrtc.MediaConstraints
import org.webrtc.MediaStream
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.RtpReceiver
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import org.webrtc.SurfaceTextureHelper
import org.webrtc.VideoCapturer
import org.webrtc.VideoFrame
import org.webrtc.VideoSink
import org.webrtc.VideoSource
import org.webrtc.VideoTrack
import org.webrtc.audio.JavaAudioDeviceModule
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

class WebRtcCallManager(
    private val context: Context,
    private val lifecycleOwner: LifecycleOwner?,
    private val currentUsername: String,
    private val remoteUsername: String,
    private val sendSignal: (event: String, payload: JSONObject) -> Unit,
    private val onLocalVideoTrack: (VideoTrack?) -> Unit,
    private val onRemoteVideoTrack: (VideoTrack?) -> Unit,
    private val onConnectionState: (PeerConnection.IceConnectionState) -> Unit,
    private val onLocalMediaState: (cameraReady: Boolean, microphoneReady: Boolean, error: String?) -> Unit,
    private val onLocalVideoFrame: () -> Unit = {},
    private val onRemoteVideoFrame: () -> Unit = {},
    // Multi-party: fires when an extra peer's video track arrives or
    // is removed. CallScreen uses this to maintain a Compose state map
    // so each grid tile can render its peer's live camera in place of
    // the avatar.
    private val onExtraVideoTrack: (peer: String, track: VideoTrack?) -> Unit = { _, _ -> },
    // "Both": our front camera as a second track, and each peer's (see CallInset).
    private val onLocalInsetTrack: (VideoTrack?) -> Unit = {},
    private val onRemoteInsetTrack: (peer: String, track: VideoTrack?) -> Unit = { _, _ -> },
    /** The height (short side) of the video really going out, every few seconds; 0 = none. */
    private val onSendingHeight: (Int) -> Unit = {},
    // When true, the camera pipeline is NOT initialized at call start.
    // Audio-only calls used to call setEnabled(false) on the track AFTER
    // the camera had already opened — the OS still lit the privacy LED
    // and a brief preview frame would leak. We now skip startLocalVideo
    // entirely so the camera is never opened. Promote-to-video calls
    // [enableVideoMidCall] later to spin up the camera on demand.
    private val audioOnly: Boolean = false,
    /** False while our phone is still ringing: call audio starts on answer ([startCallAudio]). */
    private val startAudioNow: Boolean = true
) {
    val eglBase: EglBase = EglBase.create()

    private var factory: PeerConnectionFactory? = null
    private var peerConnection: PeerConnection? = null
    private var videoCapturer: VideoCapturer? = null
    private var surfaceTextureHelper: SurfaceTextureHelper? = null
    private var localVideoSource: VideoSource? = null
    private var localAudioSource: AudioSource? = null
    private var localVideoTrack: VideoTrack? = null
    private var remoteVideoTrack: VideoTrack? = null
    private var localAudioTrack: AudioTrack? = null
    private var remoteAudioTrack: AudioTrack? = null
    private var audioDeviceModule: JavaAudioDeviceModule? = null
    private var localFrameSink: VideoSink? = null
    private var remoteFrameSink: VideoSink? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val previousAudioMode = audioManager.mode
    private val previousSpeakerphoneState = audioManager.isSpeakerphoneOn
    private var audioFocusRequest: android.media.AudioFocusRequest? = null
    private val pendingRemoteCandidates = java.util.concurrent.CopyOnWriteArrayList<IceCandidate>()
    @Volatile private var remoteDescriptionSet = false
    @Volatile private var released = false
    @Volatile private var localFrameSeen = false
    @Volatile private var remoteFrameSeen = false
    private val mediaStartLatch = CountDownLatch(1)
    private var initThread: android.os.HandlerThread? = null

    // ── The video button's menu (setVideoMode) ──
    /** Every video change runs here, one after another, never on the main thread. */
    private val videoOps = java.util.concurrent.Executors.newSingleThreadExecutor { r ->
        Thread(r, "AllineVideoMode").apply { isDaemon = true }
    }
    /** Which way the main camera faces. Starts as Settings → Calls → Default camera picked. */
    @Volatile private var frontFacing = CallSettings.defaultCamera != "Back"
    private var screenCapturer: org.webrtc.ScreenCapturerAndroid? = null
    private var screenHelper: SurfaceTextureHelper? = null
    // The front camera as a second track ("Both"). Its own source, helper and
    // capturer; one sender per peer connection, so it can be taken back out.
    private var insetCapturer: Camera2Capturer? = null
    private var insetHelper: SurfaceTextureHelper? = null
    private var insetSource: VideoSource? = null
    private var insetTrack: VideoTrack? = null
    private val insetSenders = java.util.IdentityHashMap<PeerConnection, org.webrtc.RtpSender>()
    private var remoteInsetTrack: VideoTrack? = null
    /** The quality slider's choice, or null for the Settings ladder. */
    @Volatile private var quality: CallQuality? = null

    /** What the menu last asked for; the camera is brought back to it if Android drops it. */
    @Volatile private var currentMode: CallVideoMode? = null
    /** The camera capturer isn't running (the screen took over, or Android dropped it). */
    @Volatile private var cameraDown = false
    private var lastRecovery = 0L

    // Smoothed RMS of the local mic in 0..1 range. Updated from the
    // ADM's samples-ready callback (raw 16-bit PCM straight off the
    // mic, before WebRTC encodes it). Polled by CallScreen to decide
    // when to emit `speaking_state` for the green-outline indicator.
    @Volatile private var localAudioLevelInternal: Float = 0f
    fun getLocalAudioLevel(): Float = localAudioLevelInternal

    // Multi-party mesh: in addition to the single [peerConnection] above
    // (the original 1:1 partner) we maintain a PeerConnection per extra
    // participant from the SAME factory and the SAME local audio/video
    // tracks. Mic is captured once; audio is broadcast to every peer.
    // Signaling for these is addressed by sender — CallScreen routes
    // offers/answers/ICE candidates to the matching entry by lowercased
    // username.
    private class ExtraPeer(
        val username: String,
        val pc: PeerConnection,
        @Volatile var remoteInset: VideoTrack? = null,
        @Volatile var remoteAudio: AudioTrack? = null,
        @Volatile var remoteVideo: VideoTrack? = null,
        val pendingCandidates: java.util.concurrent.CopyOnWriteArrayList<IceCandidate> =
            java.util.concurrent.CopyOnWriteArrayList(),
        @Volatile var remoteDescSet: Boolean = false
    )
    private val extraPeers = java.util.concurrent.ConcurrentHashMap<String, ExtraPeer>()

    /** Snapshot of extra peers' video tracks for the UI. */
    fun getExtraVideoTracks(): Map<String, VideoTrack> =
        extraPeers.mapNotNull { (k, v) -> v.remoteVideo?.let { k to it } }.toMap()

    init {
        initializeFactory()
        // The callee's manager is built while the phone is still ringing.
        // Call audio (communication mode, speakerphone, focus) waits for the
        // answer, or the ringtone plays through it at full call loudness.
        if (startAudioNow) configureCallAudio()
        createPeerConnection()
        initThread = android.os.HandlerThread("WebRtcInitThread").apply { start() }
        android.os.Handler(initThread!!.looper).post {
            try {
                startLocalMedia()
            } finally {
                mediaStartLatch.countDown()
            }
        }
    }

    @Volatile private var offerQueued = false

    fun createOffer() {
        Thread {
            try {
                if (!mediaStartLatch.await(5, TimeUnit.SECONDS)) {
                    Log.w(TAG, "Media start timeout before creating offer")
                }
            } catch (e: InterruptedException) {
                return@Thread
            }
            
            mainHandler.post {
                val pc = peerConnection ?: return@post
                // One renegotiation at a time: a second offer while the first is
                // unanswered left the two sides disagreeing about what was sent
                // (video on, then "Both", 150 ms apart). It goes once answered.
                if (pc.signalingState() == PeerConnection.SignalingState.HAVE_LOCAL_OFFER) {
                    offerQueued = true
                    Log.d(TAG, "offer queued until the current one is answered")
                    return@post
                }
                Log.d(TAG, "Creating WebRTC offer...")
                tuneForQuality(pc)
                pc.createOffer(object : SimpleSdpObserver() {
                    override fun onCreateSuccess(description: SessionDescription) {
                        Log.d(TAG, "Offer created successfully")
                        pc.setLocalDescription(object : SimpleSdpObserver() {
                            override fun onSetSuccess() {
                                Log.d(TAG, "Local description set (OFFER)")
                                sendSessionDescription("webrtc_offer", description)
                            }
                        }, description)
                    }
                }, offerAnswerConstraints())
            }
        }.start()
    }

    fun handleOffer(sdp: String) {
        Log.d(TAG, "Handling remote offer...")
        val pc = peerConnection ?: return
        // Glare protection: only accept an offer when we're not already in have-local-offer.
        val sigState = pc.signalingState()
        if (sigState != PeerConnection.SignalingState.STABLE &&
            sigState != PeerConnection.SignalingState.HAVE_REMOTE_OFFER
        ) {
            Log.w(TAG, "Ignoring remote offer in signaling state $sigState")
            return
        }
        val description = SessionDescription(SessionDescription.Type.OFFER, CallSettings.plusVoice(sdp))
        pc.setRemoteDescription(object : SimpleSdpObserver() {
            override fun onSetSuccess() {
                Log.d(TAG, "Remote description set (OFFER)")
                synchronized(pendingRemoteCandidates) { remoteDescriptionSet = true }
                flushRemoteCandidates()
                createAnswer()
            }
        }, description)
    }

    fun handleAnswer(sdp: String) {
        Log.d(TAG, "Handling remote answer...")
        val pc = peerConnection ?: return
        if (pc.signalingState() != PeerConnection.SignalingState.HAVE_LOCAL_OFFER) {
            Log.w(TAG, "Ignoring remote answer in signaling state ${pc.signalingState()}")
            return
        }
        val description = SessionDescription(SessionDescription.Type.ANSWER, CallSettings.plusVoice(sdp))
        pc.setRemoteDescription(object : SimpleSdpObserver() {
            override fun onSetSuccess() {
                Log.d(TAG, "Remote description set (ANSWER)")
                synchronized(pendingRemoteCandidates) { remoteDescriptionSet = true }
                flushRemoteCandidates()
                if (offerQueued) { offerQueued = false; createOffer() }
            }
        }, description)
    }

    fun handleRemoteIceCandidate(candidate: IceCandidate) {
        Log.d(TAG, "Received remote ICE candidate")
        synchronized(pendingRemoteCandidates) {
            if (remoteDescriptionSet) {
                peerConnection?.addIceCandidate(candidate)
            } else {
                Log.d(TAG, "Remote description not set yet, buffering ICE candidate")
                pendingRemoteCandidates.add(candidate)
            }
        }
    }

    fun setMicrophoneEnabled(enabled: Boolean) {
        localAudioTrack?.setEnabled(enabled)
    }

    /**
     * Mute/unmute every remote audio track — both the primary peer and
     * every extra (multi-party) peer. Used by the "Hold call" action,
     * paired with [setMicrophoneEnabled], so when held nobody hears
     * anybody in either direction across the entire mesh.
     */
    fun setRemoteAudioEnabled(enabled: Boolean) {
        remoteAudioTrack?.setEnabled(enabled)
        extraPeers.values.forEach { it.remoteAudio?.setEnabled(enabled) }
    }

    fun setCameraEnabled(enabled: Boolean) {
        localVideoTrack?.setEnabled(enabled)
    }

    // ───────────────────────── Multi-party mesh ─────────────────────────
    //
    // `addExtraPeer` creates a new PeerConnection (from the same factory)
    // wired to `username`, attaches the same local audio/video tracks
    // (single mic captured once, broadcast to every peer), and either
    // emits an offer (when we're the existing-participant inviting the
    // joiner) or sits waiting for one (when we're the new joiner being
    // dialed in).
    //
    // Signaling for extras is routed by sender — CallScreen receives
    // `webrtc_offer/answer/ice_candidate` events and calls the matching
    // `handleExtraOffer/Answer/IceCandidate(fromUser, …)` here.

    fun addExtraPeer(username: String, asInitiator: Boolean) {
        if (released) return
        val key = username.lowercase()
        if (extraPeers.containsKey(key)) return
        if (key == remoteUsername.lowercase()) return  // primary peer
        val activeFactory = factory ?: return
        val iceServers = listOf(
            PeerConnection.IceServer.builder("stun:stun.l.google.com:19302").createIceServer(),
            PeerConnection.IceServer.builder("stun:stun1.l.google.com:19302").createIceServer(),
            PeerConnection.IceServer.builder("stun:stun2.l.google.com:19302").createIceServer(),
            PeerConnection.IceServer.builder("turn:openrelay.metered.ca:80")
                .setUsername("openrelayproject").setPassword("openrelayproject").createIceServer(),
            PeerConnection.IceServer.builder("turn:openrelay.metered.ca:443")
                .setUsername("openrelayproject").setPassword("openrelayproject").createIceServer(),
            PeerConnection.IceServer.builder("turn:openrelay.metered.ca:443?transport=tcp")
                .setUsername("openrelayproject").setPassword("openrelayproject").createIceServer()
        )
        val rtcConfig = PeerConnection.RTCConfiguration(iceServers).apply {
            sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
            continualGatheringPolicy = PeerConnection.ContinualGatheringPolicy.GATHER_CONTINUALLY
            // Privacy -> "Relay all calls". RELAY drops host/srflx candidates
            // so the only path offered is through a TURN server -- the peer
            // sees the relay's address, never your real IP. Costs latency and
            // depends on TURN staying reachable, which is why it is opt-in.
            iceTransportsType = if (PrivacySettings.relayCalls)
                PeerConnection.IceTransportsType.RELAY
            else PeerConnection.IceTransportsType.ALL
        }
        var entryRef: ExtraPeer? = null
        val pc = activeFactory.createPeerConnection(rtcConfig, object : PeerConnection.Observer {
            override fun onSignalingChange(state: PeerConnection.SignalingState) = Unit
            override fun onIceConnectionReceivingChange(receiving: Boolean) = Unit
            override fun onIceGatheringChange(state: PeerConnection.IceGatheringState) = Unit
            override fun onIceCandidatesRemoved(candidates: Array<out IceCandidate>) = Unit
            override fun onAddStream(stream: MediaStream) = Unit
            override fun onRemoveStream(stream: MediaStream) = Unit
            override fun onDataChannel(dataChannel: org.webrtc.DataChannel) = Unit
            override fun onRenegotiationNeeded() = Unit
            override fun onIceConnectionChange(state: PeerConnection.IceConnectionState) {
                Log.d(TAG, "extra $username ICE $state")
                // In a 3+ person call, being connected to ANYONE means the call is
                // up. The status used to follow only the inviter's connection, so
                // a phone talking to the others still said "Connecting...".
                val up = state == PeerConnection.IceConnectionState.CONNECTED ||
                    state == PeerConnection.IceConnectionState.COMPLETED
                val mainUp = peerConnection?.iceConnectionState().let {
                    it == PeerConnection.IceConnectionState.CONNECTED || it == PeerConnection.IceConnectionState.COMPLETED
                }
                if (up && !mainUp) notifyConnectionState(state)
            }
            override fun onIceCandidate(candidate: IceCandidate) {
                val payload = JSONObject()
                    .put("sender", currentUsername)
                    .put("recipient", username)
                    .put("sdpMid", candidate.sdpMid)
                    .put("sdpMLineIndex", candidate.sdpMLineIndex)
                    .put("candidate", candidate.sdp)
                sendSignal("webrtc_ice_candidate", payload)
            }
            override fun onAddTrack(receiver: RtpReceiver, mediaStreams: Array<out MediaStream>) {
                val track = receiver.track() ?: return
                val e = entryRef ?: return
                when (track) {
                    is VideoTrack -> if (mediaStreams.any { it.id == CallInset.STREAM_ID }) {
                        e.remoteInset = track
                        mainHandler.post { onRemoteInsetTrack(username, track) }
                    } else {
                        e.remoteVideo = track
                        mainHandler.post { onExtraVideoTrack(username, track) }
                    }
                    is AudioTrack -> {
                        e.remoteAudio = track
                    }
                }
            }
        }) ?: run {
            Log.w(TAG, "Failed to create extra peer connection for $username")
            return
        }
        val entry = ExtraPeer(username, pc)
        entryRef = entry
        extraPeers[key] = entry
        // Attach the SAME local tracks the primary peer uses. Mic is
        // captured once at the factory level; addTrack just routes the
        // existing track to this new connection's outbound stream.
        try { localAudioTrack?.let { pc.addTrack(it, listOf(STREAM_ID)) } } catch (_: Throwable) {}
        try { localVideoTrack?.let { pc.addTrack(it, listOf(STREAM_ID)) } } catch (_: Throwable) {}
        try { insetTrack?.let { insetSenders[pc] = capInset(pc.addTrack(it, listOf(CallInset.STREAM_ID))) } } catch (_: Throwable) {}
        if (asInitiator) {
            createOfferForExtra(username)
        }
    }

    private fun createOfferForExtra(username: String) {
        val entry = extraPeers[username.lowercase()] ?: return
        Thread {
            try { mediaStartLatch.await(5, TimeUnit.SECONDS) } catch (_: InterruptedException) { return@Thread }
            mainHandler.post {
                tuneForQuality(entry.pc)
                entry.pc.createOffer(object : SimpleSdpObserver() {
                    override fun onCreateSuccess(description: SessionDescription) {
                        entry.pc.setLocalDescription(object : SimpleSdpObserver() {
                            override fun onSetSuccess() {
                                val payload = JSONObject()
                                    .put("sender", currentUsername)
                                    .put("recipient", username)
                                    .put("type", description.type.canonicalForm())
                                    .put("sdp", description.description)
                                sendSignal("webrtc_offer", payload)
                            }
                        }, description)
                    }
                }, offerAnswerConstraints())
            }
        }.start()
    }

    private fun createAnswerForExtra(entry: ExtraPeer) {
        Thread {
            try { mediaStartLatch.await(5, TimeUnit.SECONDS) } catch (_: InterruptedException) { return@Thread }
            mainHandler.post {
                tuneForQuality(entry.pc)
                entry.pc.createAnswer(object : SimpleSdpObserver() {
                    override fun onCreateSuccess(description: SessionDescription) {
                        entry.pc.setLocalDescription(object : SimpleSdpObserver() {
                            override fun onSetSuccess() {
                                val payload = JSONObject()
                                    .put("sender", currentUsername)
                                    .put("recipient", entry.username)
                                    .put("type", description.type.canonicalForm())
                                    .put("sdp", description.description)
                                sendSignal("webrtc_answer", payload)
                            }
                        }, description)
                    }
                }, offerAnswerConstraints())
            }
        }.start()
    }

    /**
     * Called by CallScreen when a `webrtc_offer` arrives whose sender is
     * not the primary [remoteUsername]. Auto-creates the extra-peer
     * entry on the first incoming offer (we're the receiving side).
     */
    fun handleExtraOffer(fromUser: String, sdp: String) {
        if (released) return
        val key = fromUser.lowercase()
        var entry = extraPeers[key]
        if (entry == null) {
            addExtraPeer(fromUser, asInitiator = false)
            entry = extraPeers[key] ?: return
        }
        val pc = entry.pc
        val sigState = pc.signalingState()
        if (sigState != PeerConnection.SignalingState.STABLE &&
            sigState != PeerConnection.SignalingState.HAVE_REMOTE_OFFER) {
            Log.w(TAG, "Ignoring extra offer from $fromUser in signaling state $sigState")
            return
        }
        val desc = SessionDescription(SessionDescription.Type.OFFER, sdp)
        pc.setRemoteDescription(object : SimpleSdpObserver() {
            override fun onSetSuccess() {
                entry.remoteDescSet = true
                flushExtraCandidates(entry)
                createAnswerForExtra(entry)
            }
        }, desc)
    }

    fun handleExtraAnswer(fromUser: String, sdp: String) {
        val entry = extraPeers[fromUser.lowercase()] ?: return
        val pc = entry.pc
        if (pc.signalingState() != PeerConnection.SignalingState.HAVE_LOCAL_OFFER) return
        val desc = SessionDescription(SessionDescription.Type.ANSWER, sdp)
        pc.setRemoteDescription(object : SimpleSdpObserver() {
            override fun onSetSuccess() {
                entry.remoteDescSet = true
                flushExtraCandidates(entry)
            }
        }, desc)
    }

    fun handleExtraIceCandidate(fromUser: String, candidate: IceCandidate) {
        val entry = extraPeers[fromUser.lowercase()] ?: return
        if (entry.remoteDescSet) {
            entry.pc.addIceCandidate(candidate)
        } else {
            entry.pendingCandidates.add(candidate)
        }
    }

    private fun flushExtraCandidates(entry: ExtraPeer) {
        val cands = entry.pendingCandidates.toList()
        entry.pendingCandidates.clear()
        cands.forEach { runCatching { entry.pc.addIceCandidate(it) } }
    }

    fun removeExtraPeer(username: String) {
        val entry = extraPeers.remove(username.lowercase()) ?: return
        try { entry.pc.close() } catch (_: Throwable) {}
        try { entry.pc.dispose() } catch (_: Throwable) {}
    }

    /** Returns the set of extra peer usernames currently connected. */
    fun extraPeerNames(): Set<String> = extraPeers.values.map { it.username }.toSet()

    /**
     * What the call's video button picked: off, front or back camera, the screen, or
     * both cameras (back filling the picture, front in a square). Everything goes out
     * on the ONE video track the call already has, so the other side needs nothing new.
     * [projection] is the screen-capture permission result, for [CallVideoMode.Screen].
     * [onDone] gets null, or why it could not be done; it runs on the main thread.
     */
    fun setVideoMode(mode: CallVideoMode, projection: android.content.Intent?, onDone: (String?) -> Unit = {}) {
        if (released) return
        try {
            videoOps.execute {
                Log.d(TAG, "video mode -> $mode")
                val error = try { applyVideoMode(mode, projection) } catch (t: Throwable) {
                    Log.w(TAG, "video mode $mode failed", t); t.message ?: "That didn't work"
                }
                if (error == null) applyQualityToSenders()
                Log.d(TAG, "video mode $mode: ${error ?: "ok"}")
                mainHandler.post { onDone(error) }
            }
        } catch (_: java.util.concurrent.RejectedExecutionException) {}
    }

    private fun applyVideoMode(mode: CallVideoMode, projection: android.content.Intent?): String? {
        if (released) return "Call ended"
        if (mode != CallVideoMode.Off && localVideoTrack == null && !enableVideoBlocking()) return "Camera unavailable"
        val track = localVideoTrack ?: return null
        // Leave whatever is not wanted any more.
        if (mode != CallVideoMode.Both && insetTrack != null) stopInsetBlocking()
        if (mode != CallVideoMode.Screen && screenCapturer != null) stopScreenBlocking()
        currentMode = mode
        when (mode) {
            CallVideoMode.Off -> track.setEnabled(false)
            CallVideoMode.Front, CallVideoMode.Back -> {
                track.setEnabled(true)
                if (!faceBlocking(mode == CallVideoMode.Front)) return "Camera unavailable"
            }
            CallVideoMode.Both -> {
                val (backId, frontId) = VideoModes.bothCameraIds(context) ?: return "This phone can't use both cameras at once"
                track.setEnabled(true)
                // The back camera first, running, then the front one: opening both at
                // once is what some camera drivers drop. It must be THIS back camera
                // (the pair's), at a size both may run at (BOTH_MAX_SHORT_SIDE).
                if (cameraId != backId || cameraDown || videoCapturer == null) {
                    if (!rebuildCamera(false, backId)) return "Camera unavailable"
                }
                if (insetTrack == null && !startInsetBlocking(frontId)) return "Couldn't open the front camera"
                plusVideoCeilingAll()
            }
            CallVideoMode.Screen -> {
                val data = projection ?: return "Screen sharing wasn't allowed"
                track.setEnabled(true)
                if (screenCapturer == null) startScreenBlocking(data) ?: return "Couldn't share the screen"
            }
        }
        return null
    }

    /** The front camera as a second track, small and cheap, added to every peer and renegotiated. */
    /**
     * Block (up to [timeoutMs]) until Android reports camera [id] free. A camera
     * stops asynchronously: when the main camera was the front one and moved to
     * the back for "Both", opening the front one again at once collided with its
     * own closing session and ran the camera memory out (dma_heap OOM).
     */
    private fun waitCameraFree(id: String, timeoutMs: Long) {
        val cm = context.getSystemService(android.hardware.camera2.CameraManager::class.java) ?: return
        val free = java.util.concurrent.CountDownLatch(1)
        val cb = object : android.hardware.camera2.CameraManager.AvailabilityCallback() {
            override fun onCameraAvailable(cameraId: String) { if (cameraId == id) free.countDown() }
        }
        runCatching { cm.registerAvailabilityCallback(cb, mainHandler) }.onFailure { return }
        try { free.await(timeoutMs, TimeUnit.MILLISECONDS) } catch (_: InterruptedException) {}
        runCatching { cm.unregisterAvailabilityCallback(cb) }
    }

    private fun startInsetBlocking(frontId: String): Boolean {
        val f = factory ?: return false
        waitCameraFree(frontId, 2000)
        val source = f.createVideoSource(false)
        val helper = SurfaceTextureHelper.create("$CAPTURE_THREAD-Inset", eglBase.eglBaseContext) ?: run { source.dispose(); return false }
        val capturer = Camera2Capturer(context, frontId, cameraEventsHandler("Inset:$frontId"))
        val track = f.createVideoTrack(CallInset.TRACK, source)
        return try {
            capturer.initialize(helper, context.applicationContext, source.capturerObserver)
            capturer.startCapture(CallInset.HEIGHT, CallInset.WIDTH, CallInset.FPS)
            synchronized(this) {
                insetCapturer = capturer; insetHelper = helper; insetSource = source; insetTrack = track
                (listOfNotNull(peerConnection) + extraPeers.values.map { it.pc }).forEach { pc ->
                    try { insetSenders[pc] = capInset(pc.addTrack(track, listOf(CallInset.STREAM_ID))) } catch (_: Throwable) {}
                }
            }
            mainHandler.post { onLocalInsetTrack(track) }
            createOffer()
            extraPeers.keys.toList().forEach { createOfferForExtra(it) }
            true
        } catch (t: Throwable) {
            Log.w(TAG, "inset camera failed", t)
            runCatching { capturer.dispose() }; runCatching { helper.dispose() }; runCatching { source.dispose() }; runCatching { track.dispose() }
            false
        }
    }

    private fun stopInsetBlocking() {
        val track = insetTrack ?: return
        mainHandler.post { onLocalInsetTrack(null) }
        synchronized(this) {
            insetSenders.forEach { (pc, sender) -> runCatching { pc.removeTrack(sender) } }
            insetSenders.clear()
            runCatching { insetCapturer?.stopCapture() }
            runCatching { insetCapturer?.dispose() }
            runCatching { insetHelper?.dispose() }
            runCatching { track.dispose() }
            runCatching { insetSource?.dispose() }
            insetCapturer = null; insetHelper = null; insetSource = null; insetTrack = null
        }
        createOffer()
        extraPeers.keys.toList().forEach { createOfferForExtra(it) }
    }

    /** The inset is a small window: cap what it may cost. */
    private fun capInset(sender: org.webrtc.RtpSender?): org.webrtc.RtpSender? {
        if (sender == null) return null
        try {
            val p = sender.parameters
            p.encodings.forEach { it.maxBitrateBps = CallInset.MAX_BPS; it.maxFramerate = CallInset.FPS }
            sender.parameters = p
        } catch (_: Throwable) {}
        return sender
    }

    private fun plusVideoCeilingAll() { applyQualityToSenders() }

    /**
     * The quality slider: the camera captures at the chosen size, and every video
     * sender may spend up to its bitrate, keeping resolution over frame rate.
     */
    fun setQuality(q: CallQuality) {
        if (released) return
        try {
            videoOps.execute {
                quality = q
                val avail = lastAvail
                if (avail == null && screenCapturer == null) {   // a shared screen keeps its own size
                    val (w, h) = bothSafe(q.width, q.height)
                    runCatching { videoCapturer?.changeCaptureFormat(w, h, 30) }
                }
                // Only the ceiling moves. Restarting the estimate near the new rate (as
                // this once did) overshot a real 9 Mb/s uplink by 3x: the estimate
                // collapsed to 0.6 Mb/s and the call froze for 5 s. Measured, not guessed.
                capHeight = 0
                avail?.let { adaptToNetwork(it, null) }
                applyQualityToSenders()
                Log.d(TAG, "quality -> ${q.label}")
            }
        } catch (_: java.util.concurrent.RejectedExecutionException) {}
    }

    /** What the camera video may spend: the slider's choice, else by what Settings captures. */
    private fun videoCeilingBps(): Int {
        quality?.let { return it.bps }
        val top = CallSettings.captureLadder().firstOrNull()?.second ?: 720
        return if (top >= 1080) 8_000_000 else 5_000_000
    }

    private fun applyQualityToSenders() {
        val ceiling = videoCeilingBps()
        val pcs = listOfNotNull(peerConnection) + extraPeers.values.map { it.pc }
        pcs.forEach { pc ->
            runCatching { pc.setBitrate(MIN_BPS, null, ceiling + CallInset.MAX_BPS + 200_000) }
            runCatching { pc.senders }.getOrDefault(emptyList())
                .filter { runCatching { it.track()?.id() }.getOrNull() == VIDEO_TRACK_ID }
                .forEach { s ->
                    runCatching {
                        val p = s.parameters
                        // BALANCED, not MAINTAIN_RESOLUTION: holding the resolution switches
                        // off WebRTC's quality scaler, and then motion the network can't carry
                        // comes out as blocks ("Minecraft"). Balanced steps down only while it
                        // has to, and the ceilings below are sized so it rarely has to.
                        p.degradationPreference = org.webrtc.RtpParameters.DegradationPreference.BALANCED
                        p.encodings.forEach { e -> e.maxBitrateBps = ceiling; e.maxFramerate = 30; e.scaleResolutionDownBy = scaleDown }
                        s.parameters = p
                    }
                }
        }
    }

    @Volatile private var statsRunning = false

    // ── Resolution that fits the connection ──
    // A real call (Galaxy → a browser over the internet, 2026-11-14) measured a
    // 3-9 Mb/s uplink: "2160p" fell to 1440p at once and then ran at 2-5 Mb/s with
    // QP 28-35, soft and smeared on motion, where 1080p would have been sharper. So
    // the picture is sized to the bandwidth WebRTC measures, at ~0.08 bits per pixel
    // per frame (30 fps): 3 Mb/s ~ 720p, 5 ~ 1080p, 9 ~ 1440p, 20+ ~ 2160p. The slider
    // is the most it may send. Down at once; up only after 10 s of room, so it
    // doesn't flicker between sizes.
    @Volatile private var scaleDown = 1.0
    @Volatile private var capHeight = 0
    @Volatile private var lastAvail: Int? = null
    private var upVotes = 0

    private fun adaptToNetwork(avail: Int, sentHeight: Int?) {
        if (released || screenCapturer != null) return
        lastAvail = avail
        val (cw, ch) = quality?.let { it.width to it.height } ?: CallSettings.captureLadder().first().let { it.first to it.second }
        val capShort = minOf(cw, ch)
        val rungs = listOf(2160, 1440, 1080, 720, 540, 360).filter { it <= capShort }.ifEmpty { listOf(capShort) }
        val budgetPx = avail / (BITS_PER_PIXEL * 30)
        val fit = rungs.firstOrNull { r -> r.toDouble() * r * 16 / 9 <= budgetPx } ?: rungs.last()
        val current = if (capHeight == 0) capShort else capHeight
        val target = when {
            fit < current -> { upVotes = 0; fit }
            fit > current -> if (++upVotes >= 2) { upVotes = 0; fit } else current
            else -> { upVotes = 0; current }
        }
        if (target != capHeight) {
            capHeight = target
            // The CAMERA changes size, rather than the encoder scaling a bigger picture
            // down: the encoder never gets more pixels than will be sent (less heat,
            // less battery, and no huge frames for a hardware encoder to choke on).
            val (w, h) = sizeFor(target).let { bothSafe(it.first, it.second) }
            if (screenCapturer == null) runCatching { videoCapturer?.changeCaptureFormat(w, h, 30) }
            scaleDown = 1.0
            applyQualityToSenders()
            Log.d(TAG, "network cap: ${target}p (avail ${avail / 1000}k, max ${capShort}p)")
        }
    }

    private fun sizeFor(shortSide: Int): Pair<Int, Int> = when {
        shortSide >= 1440 -> 2560 to 1440
        shortSide >= 1080 -> 1920 to 1080
        shortSide >= 720 -> 1280 to 720
        shortSide >= 540 -> 960 to 540
        else -> 640 to 360
    }

    // ── Getting a dropped connection back ──
    // A network change (Wi-Fi to mobile data, a moment out of range) breaks the
    // path the call was using. Without an ICE restart it never finds a new one and
    // the picture freezes for good. The side that makes offers (the smaller
    // username, the same glare rule as everywhere) restarts; the other side
    // answers the new offer as usual.
    private var iceRestarts = 0
    private val iceRestart = Runnable {
        val pc = peerConnection ?: return@Runnable
        if (released || iceRestarts >= 5) return@Runnable
        val st = pc.iceConnectionState()
        if (st != PeerConnection.IceConnectionState.DISCONNECTED && st != PeerConnection.IceConnectionState.FAILED) return@Runnable
        iceRestarts++
        Log.w(TAG, "connection $st: ICE restart $iceRestarts")
        runCatching { pc.restartIce() }
        createOffer()
    }
    private fun scheduleIceRestart(afterMs: Long) {
        if (currentUsername.lowercase() >= remoteUsername.lowercase()) return   // they offer
        mainHandler.removeCallbacks(iceRestart)
        mainHandler.postDelayed(iceRestart, afterMs)
    }

    /** Connections that already got their starting bitrate (given once: again would reset the estimate). */
    private val started = java.util.Collections.newSetFromMap(java.util.IdentityHashMap<PeerConnection, Boolean>())

    /**
     * Sets a connection up for quality, right before an offer or an answer:
     *
     *  - A STARTING bitrate. WebRTC begins every call at 300 kb/s and feels its way
     *    up, so a call used to open as a 320-pixel smear and step up through four
     *    resolutions over half a minute. Starting at 3 Mb/s it opens sharp, and the
     *    estimator still backs off at once if the network can't carry it.
     *  - A floor, so a moment of doubt can't drop the picture to nothing.
     *  - H.264 first: the phone's hardware encoder at High profile gives clearly more
     *    picture per bit than VP8, and holds 1080p and up. Nothing is removed, so a
     *    peer without H.264 still gets VP8.
     */
    private fun tuneForQuality(pc: PeerConnection) {
        // Started here, not in createPeerConnection: that runs while this object is
        // still being constructed, before statsTick exists.
        if (!statsRunning) { statsRunning = true; mainHandler.postDelayed(statsTick, 5000) }
        val ceiling = videoCeilingBps()
        val max = ceiling + CallInset.MAX_BPS + 200_000
        runCatching {
            if (started.add(pc)) pc.setBitrate(MIN_BPS, minOf(START_BPS, ceiling), max)
            else pc.setBitrate(MIN_BPS, null, max)
        }
        runCatching {
            val caps = factory?.getRtpSenderCapabilities(org.webrtc.MediaStreamTrack.MediaType.MEDIA_TYPE_VIDEO)?.codecs ?: return@runCatching
            fun rank(c: org.webrtc.RtpCapabilities.CodecCapability): Int {
                if (!c.name.equals("H264", ignoreCase = true)) return 2
                val profile = c.parameters["profile-level-id"].orEmpty().lowercase()
                return if (profile.startsWith("64")) 0 else 1      // High before Baseline
            }
            if (caps.none { rank(it) < 2 }) return@runCatching
            val ordered = caps.sortedBy { rank(it) }                 // stable: the rest keep their order
            pc.transceivers
                .filter { it.mediaType == org.webrtc.MediaStreamTrack.MediaType.MEDIA_TYPE_VIDEO }
                .forEach { t -> runCatching { t.setCodecPreferences(ordered) } }
        }
        applyQualityToSenders()
    }

    // ── What the call is actually doing, for the log (every 5 s) ──
    private val statsTick = object : Runnable {
        override fun run() {
            if (released) return
            val pc = peerConnection
            if (pc != null) runCatching {
                pc.getStats { report ->
                    val all = report.statsMap.values
                    fun m(s: org.webrtc.RTCStats, k: String) = s.members[k]
                    val out = all.firstOrNull { it.type == "outbound-rtp" && m(it, "kind") == "video" && (m(it, "frameWidth") != null) }
                    val inn = all.firstOrNull { it.type == "inbound-rtp" && m(it, "kind") == "video" && (m(it, "frameWidth") != null) }
                    val pair = all.firstOrNull { it.type == "candidate-pair" && m(it, "nominated") == true && m(it, "state") == "succeeded" }
                    val local = pair?.let { p -> report.statsMap[m(p, "localCandidateId") as? String] }
                    val remote = pair?.let { p -> report.statsMap[m(p, "remoteCandidateId") as? String] }
                    val avail = (pair?.let { m(it, "availableOutgoingBitrate") } as? Number)?.toInt()
                    val sentH = out?.let { o ->
                        val w = (m(o, "frameWidth") as? Number)?.toInt() ?: 0
                        val h = (m(o, "frameHeight") as? Number)?.toInt() ?: 0
                        minOf(w, h)
                    } ?: 0
                    mainHandler.post {
                        onSendingHeight(sentH)
                        if (avail != null && avail > 0) adaptToNetwork(avail, sentH)
                    }
                    Log.d(TAG, "stats send ${out?.let { "${m(it, "frameWidth")}x${m(it, "frameHeight")}@${m(it, "framesPerSecond")} " +
                        "target=${(m(it, "targetBitrate") as? Number)?.toLong()?.div(1000)}k ${m(it, "encoderImplementation")} limit=${m(it, "qualityLimitationReason")}" } ?: "-"}" +
                        " | recv ${inn?.let { "${m(it, "frameWidth")}x${m(it, "frameHeight")}@${m(it, "framesPerSecond")} ${m(it, "decoderImplementation")}" } ?: "-"}" +
                        " | net ${local?.let { m(it, "candidateType") }}/${remote?.let { m(it, "candidateType") }}" +
                        " avail=${(pair?.let { m(it, "availableOutgoingBitrate") } as? Number)?.toLong()?.div(1000)}k")
                }
            }
            mainHandler.postDelayed(this, 5000)
        }
    }

    /** Have the main camera running and facing [front]. True once it gives frames. */
    private fun faceBlocking(front: Boolean): Boolean {
        if (frontFacing == front && !cameraDown && videoCapturer != null) return true
        return rebuildCamera(front)
    }

    /**
     * A fresh camera capturer facing [front], on the same source and track, waiting
     * for its first frame. Replaces "switching" the old one: a switch asked for while
     * a camera was still starting (leaving a screen share) is what froze the picture.
     */
    /** The camera the main capturer has open, by Camera2 id. */
    @Volatile private var cameraId: String? = null

    /** A capture size, held to what two cameras may share while "Both" is on. */
    private fun bothSafe(w: Int, h: Int): Pair<Int, Int> {
        if (currentMode != CallVideoMode.Both || minOf(w, h) <= VideoModes.BOTH_MAX_SHORT_SIDE) return w to h
        return sizeFor(VideoModes.BOTH_MAX_SHORT_SIDE)
    }

    private fun rebuildCamera(front: Boolean, wantedId: String? = null): Boolean {
        val source = localVideoSource ?: return false
        val track = localVideoTrack ?: return false
        if (!Camera2Enumerator.isSupported(context)) return false
        runCatching { videoCapturer?.stopCapture() }
        runCatching { videoCapturer?.dispose() }
        runCatching { surfaceTextureHelper?.dispose() }
        videoCapturer = null
        surfaceTextureHelper = null
        val enumerator = Camera2Enumerator(context)
        val name = wantedId?.takeIf { it in enumerator.deviceNames }
            ?: enumerator.deviceNames.firstOrNull { enumerator.isFrontFacing(it) == front } ?: return false
        val label = "Camera2:$name"
        val capturer = enumerator.createCapturer(name, cameraEventsHandler(label)) ?: return false
        val helper = SurfaceTextureHelper.create("$CAPTURE_THREAD-$name", eglBase.eglBaseContext) ?: run {
            capturer.dispose(); return false
        }
        return try {
            capturer.initialize(helper, context.applicationContext, source.capturerObserver)
            videoCapturer = capturer
            surfaceTextureHelper = helper
            frontFacing = front
            cameraId = name
            cameraDown = false
            // No waiting for a first frame here (that is for the first start, where
            // formats are tried in turn): a camera change should feel instant.
            val (w0, h0, fps) = if (capHeight > 0) sizeFor(capHeight).let { Triple(it.first, it.second, 30) }
                else quality?.let { Triple(it.width, it.height, 30) } ?: CallSettings.captureLadder().first()
            val (w, h) = bothSafe(w0, h0)
            capturer.startCapture(w, h, fps)
            Log.d(TAG, "camera rebuilt: $label ${w}x$h@$fps")
            true
        } catch (e: Exception) {
            Log.w(TAG, "camera rebuild failed: $label", e)
            cameraDown = true
            false
        }
    }

    /** Android dropped the camera mid-call: bring back what the menu last asked for. */
    private fun recoverCamera() {
        if (released) return
        val mode = currentMode ?: return
        if (mode == CallVideoMode.Off || mode == CallVideoMode.Screen) return
        val now = System.currentTimeMillis()
        if (now - lastRecovery < 3000) return       // once per few seconds, never a loop
        lastRecovery = now
        if (videoOps.isShutdown) return
        videoOps.execute {
            Thread.sleep(400)
            if (released || currentMode != mode) return@execute
            Log.w(TAG, "recovering camera for $mode")
            runCatching { applyVideoMode(mode, null) }
        }
    }

    /** Turn the camera into the screen: same source, same track, a different capturer. */
    private fun startScreenBlocking(data: android.content.Intent): Unit? {
        val source = localVideoSource ?: return null
        runCatching { videoCapturer?.stopCapture() }
        cameraDown = true
        val helper = SurfaceTextureHelper.create("$CAPTURE_THREAD-Screen", eglBase.eglBaseContext) ?: return null
        val capturer = org.webrtc.ScreenCapturerAndroid(data, object : android.media.projection.MediaProjection.Callback() {
            override fun onStop() {
                // Stopped from the system's own control: back to the camera.
                setVideoMode(if (frontFacing) CallVideoMode.Front else CallVideoMode.Back, null)
            }
        })
        return try {
            capturer.initialize(helper, context.applicationContext, source.capturerObserver)
            val dm = context.resources.displayMetrics
            val scale = minOf(1f, 1280f / maxOf(dm.widthPixels, dm.heightPixels))
            capturer.startCapture((dm.widthPixels * scale).toInt() and 1.inv(), (dm.heightPixels * scale).toInt() and 1.inv(), 15)
            screenCapturer = capturer
            screenHelper = helper
            Unit
        } catch (t: Throwable) {
            Log.w(TAG, "screen share failed", t)
            runCatching { capturer.dispose() }
            runCatching { helper.dispose() }
            rebuildCamera(frontFacing)
            null
        }
    }

    private fun stopScreenBlocking() {
        runCatching { screenCapturer?.stopCapture() }
        runCatching { screenCapturer?.dispose() }
        runCatching { screenHelper?.dispose() }
        screenCapturer = null
        screenHelper = null
        // The camera is started again by whatever comes next (faceBlocking), fresh.
        cameraDown = true
    }

    fun switchCamera() {
        // Run off the main thread — CameraXVideoCapturer.switchCamera blocks on a main-thread
        // latch, which would deadlock if called directly from the UI thread.
        Thread {
            try {
                when (val capturer = videoCapturer) {
                    is CameraXVideoCapturer -> capturer.switchCamera()
                    is CameraVideoCapturer -> capturer.switchCamera(null)
                }
            } catch (e: Exception) {
                Log.w(TAG, "Unable to switch camera", e)
            }
        }.apply { name = "AllineSwitchCamera"; isDaemon = true }.start()
    }

    fun release() {
        if (released) return
        released = true
        videoOps.shutdown()
        mainHandler.removeCallbacks(statsTick)
        mainHandler.removeCallbacks(iceRestart)

        // First, immediately tell observers there is no more local/remote track. Do this on
        // the main thread before native disposal so any active EglRenderer can detach its
        // sink from the still-alive track.
        notifyRemoteVideoTrack(null)
        notifyLocalVideoTrack(null)
        // "Both": the front camera's window here, and the peers' second
        // tracks, come off the screen the same way.
        mainHandler.post { onLocalInsetTrack(null) }
        (listOf(remoteUsername) + extraPeers.keys.toList()).forEach { p -> mainHandler.post { onRemoteInsetTrack(p, null) } }

        // Disposing a track while a renderer on screen still draws it left
        // each renderer's teardown blocking the main thread for up to a
        // second (several with both cameras up): the freeze on hang-up. Give
        // the UI two frames to recompose and unhook its renderers first.
        val uiLetGo = java.util.concurrent.CountDownLatch(1)
        mainHandler.post {
            runCatching {
                android.view.Choreographer.getInstance().postFrameCallback {
                    android.view.Choreographer.getInstance().postFrameCallback { uiLetGo.countDown() }
                }
            }.onFailure { uiLetGo.countDown() }
        }

        val releaseThread = Thread {
            // Bound the wait so a pathologically slow startLocalMedia can't leak this thread.
            try { mediaStartLatch.await(5, TimeUnit.SECONDS) } catch (_: InterruptedException) {}
            try { uiLetGo.await(400, TimeUnit.MILLISECONDS) } catch (_: InterruptedException) {}

            synchronized(this) {
                try { insetCapturer?.stopCapture() } catch (_: Throwable) {}
                try { insetCapturer?.dispose() } catch (_: Throwable) {}
                try { insetHelper?.dispose() } catch (_: Throwable) {}
                try { insetTrack?.dispose() } catch (_: Throwable) {}
                try { insetSource?.dispose() } catch (_: Throwable) {}
                insetCapturer = null; insetHelper = null; insetSource = null; insetTrack = null
                insetSenders.clear()
                try { screenCapturer?.stopCapture() } catch (_: Throwable) {}
                try { screenCapturer?.dispose() } catch (_: Throwable) {}
                try { screenHelper?.dispose() } catch (_: Throwable) {}
                screenCapturer = null
                screenHelper = null
                localFrameSink?.let { sink -> try { localVideoTrack?.removeSink(sink) } catch (_: Throwable) {} }
                remoteFrameSink?.let { sink -> try { remoteVideoTrack?.removeSink(sink) } catch (_: Throwable) {} }
                localFrameSink = null
                remoteFrameSink = null

                try { videoCapturer?.stopCapture() } catch (e: Exception) { Log.w(TAG, "Unable to stop camera capture", e) }
                try { videoCapturer?.dispose() } catch (_: Throwable) {}
                try { surfaceTextureHelper?.dispose() } catch (_: Throwable) {}
                try { localVideoSource?.dispose() } catch (_: Throwable) {}
                try { localAudioSource?.dispose() } catch (_: Throwable) {}
                try { peerConnection?.close() } catch (_: Throwable) {}
                try { peerConnection?.dispose() } catch (_: Throwable) {}
                // Tear down every multi-party extra peer. Their video
                // tracks were held only by these connections, so closing
                // the connection releases them.
                extraPeers.values.forEach { entry ->
                    try { entry.pc.close() } catch (_: Throwable) {}
                    try { entry.pc.dispose() } catch (_: Throwable) {}
                }
                extraPeers.clear()
                try { factory?.dispose() } catch (_: Throwable) {}
                try { audioDeviceModule?.release() } catch (_: Throwable) {}

                videoCapturer = null
                surfaceTextureHelper = null
                localVideoSource = null
                localAudioSource = null
                localVideoTrack = null
                remoteVideoTrack = null
                localAudioTrack = null
                remoteAudioTrack = null
                peerConnection = null
                factory = null
                audioDeviceModule = null

                initThread?.quitSafely()
                initThread = null

                restoreAudio()
            }

            // EGL release must happen after factory/source disposal so encoders/decoders
            // built on the EGL context have already been freed. Posting to main keeps it
            // serialized with EglRenderer.release() calls in DisposableEffects, which also
            // run on main.
            // Later than the renderers: the call screen stays up ~2 s saying "Call
            // ended", and a renderer drawing on a released context crashes the app.
            mainHandler.postDelayed({
                try { eglBase.release() } catch (_: Throwable) {}
            }, 4000)
        }
        releaseThread.name = "AllineWebRtcRelease"
        releaseThread.isDaemon = true
        releaseThread.start()
    }

    @Volatile private var callAudioOn = false

    /** Switch to call audio now (the call was answered). Safe to repeat. */
    fun startCallAudio() = configureCallAudio()

    private fun configureCallAudio() {
        if (callAudioOn) return
        callAudioOn = true
        // Request audio focus so background music/podcasts pause for the duration of the call.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val attrs = android.media.AudioAttributes.Builder()
                .setUsage(android.media.AudioAttributes.USAGE_VOICE_COMMUNICATION)
                .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SPEECH)
                .build()
            val req = android.media.AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                .setAudioAttributes(attrs)
                .setOnAudioFocusChangeListener { }
                .build()
            audioFocusRequest = req
            try { audioManager.requestAudioFocus(req) } catch (_: Throwable) {}
        } else {
            @Suppress("DEPRECATION")
            try {
                audioManager.requestAudioFocus(
                    null,
                    AudioManager.STREAM_VOICE_CALL,
                    AudioManager.AUDIOFOCUS_GAIN_TRANSIENT
                )
            } catch (_: Throwable) {}
        }
        audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
        // Settings → Calls & Video → Audio output. "Automatic" keeps the old
        // behaviour (speaker on); Speaker/Earpiece force the route.
        CallSettings.applyAudioRoute(audioManager, videoCall = true)
    }

    private fun restoreAudio() {
        // The "previous" snapshot was taken at construction; if we're sandwiched between
        // two managers, only restore to MODE_NORMAL so we never leave the system in
        // MODE_IN_COMMUNICATION after the last call ends.
        try {
            audioManager.mode = if (previousAudioMode == AudioManager.MODE_IN_COMMUNICATION) {
                AudioManager.MODE_NORMAL
            } else previousAudioMode
            audioManager.isSpeakerphoneOn = previousSpeakerphoneState
        } catch (_: Throwable) {}
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            audioFocusRequest?.let { req ->
                try { audioManager.abandonAudioFocusRequest(req) } catch (_: Throwable) {}
            }
            audioFocusRequest = null
        } else {
            @Suppress("DEPRECATION")
            try { audioManager.abandonAudioFocus(null) } catch (_: Throwable) {}
        }
    }

    private fun initializeFactory() {
        synchronized(WebRtcCallManager::class.java) {
            if (!factoryInitialized) {
                PeerConnectionFactory.initialize(
                    PeerConnectionFactory.InitializationOptions.builder(context.applicationContext)
                        .setEnableInternalTracer(false)
                        .createInitializationOptions()
                )
                factoryInitialized = true
            }
        }
        val encoderFactory = DefaultVideoEncoderFactory(eglBase.eglBaseContext, true, true)
        val decoderFactory = DefaultVideoDecoderFactory(eglBase.eglBaseContext)
        audioDeviceModule = JavaAudioDeviceModule.builder(context.applicationContext)
            .setUseHardwareAcousticEchoCanceler(true)
            .setUseHardwareNoiseSuppressor(true)
            // Tap raw mic samples to compute an RMS-based audio level for
            // the speaking-indicator. We exponentially smooth so a single
            // sample spike doesn't flip the green outline on and off.
            .setSamplesReadyCallback { samples ->
                val data = samples.data ?: return@setSamplesReadyCallback
                val bytes = data.size
                if (bytes < 2) return@setSamplesReadyCallback
                val sampleCount = bytes / 2
                var sumSq = 0.0
                var i = 0
                while (i + 1 < bytes) {
                    val lo = data[i].toInt() and 0xFF
                    val hi = data[i + 1].toInt()
                    val signed = (hi shl 8) or lo
                    val s = if (signed > 32767) signed - 65536 else signed
                    sumSq += (s.toDouble()) * s.toDouble()
                    i += 2
                }
                val rms = kotlin.math.sqrt(sumSq / sampleCount) / 32768.0
                val level = rms.toFloat().coerceIn(0f, 1f)
                // Exponential smoothing: snap up fast, decay slow — matches
                // perceived speech onset/release.
                val prev = localAudioLevelInternal
                localAudioLevelInternal = if (level > prev) {
                    prev + (level - prev) * 0.6f
                } else {
                    prev + (level - prev) * 0.15f
                }
            }
            .createAudioDeviceModule()
        factory = PeerConnectionFactory.builder()
            .setVideoEncoderFactory(encoderFactory)
            .setVideoDecoderFactory(decoderFactory)
            .setAudioDeviceModule(audioDeviceModule)
            .createPeerConnectionFactory()
    }

    private fun createPeerConnection() {
        val iceServers = listOf(
            PeerConnection.IceServer.builder("stun:stun.l.google.com:19302").createIceServer(),
            PeerConnection.IceServer.builder("stun:stun1.l.google.com:19302").createIceServer(),
            PeerConnection.IceServer.builder("stun:stun2.l.google.com:19302").createIceServer(),
            PeerConnection.IceServer.builder("stun:openrelay.metered.ca:80").createIceServer(),
            PeerConnection.IceServer.builder("turn:openrelay.metered.ca:80")
                .setUsername("openrelayproject")
                .setPassword("openrelayproject")
                .createIceServer(),
            PeerConnection.IceServer.builder("turn:openrelay.metered.ca:443")
                .setUsername("openrelayproject")
                .setPassword("openrelayproject")
                .createIceServer(),
            PeerConnection.IceServer.builder("turn:openrelay.metered.ca:443?transport=tcp")
                .setUsername("openrelayproject")
                .setPassword("openrelayproject")
                .createIceServer()
        )
        val rtcConfig = PeerConnection.RTCConfiguration(iceServers).apply {
            sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
            continualGatheringPolicy = PeerConnection.ContinualGatheringPolicy.GATHER_CONTINUALLY
            // Privacy -> "Relay all calls". RELAY drops host/srflx candidates
            // so the only path offered is through a TURN server -- the peer
            // sees the relay's address, never your real IP. Costs latency and
            // depends on TURN staying reachable, which is why it is opt-in.
            iceTransportsType = if (PrivacySettings.relayCalls)
                PeerConnection.IceTransportsType.RELAY
            else PeerConnection.IceTransportsType.ALL
        }

        peerConnection = factory?.createPeerConnection(rtcConfig, object : PeerConnection.Observer {
            override fun onSignalingChange(state: PeerConnection.SignalingState) = Unit
            override fun onIceConnectionReceivingChange(receiving: Boolean) = Unit
            override fun onIceGatheringChange(state: PeerConnection.IceGatheringState) = Unit
            override fun onIceCandidatesRemoved(candidates: Array<out IceCandidate>) = Unit
            override fun onAddStream(stream: MediaStream) = Unit
            override fun onRemoveStream(stream: MediaStream) = Unit
            override fun onDataChannel(dataChannel: org.webrtc.DataChannel) = Unit
            override fun onRenegotiationNeeded() = Unit

            override fun onIceConnectionChange(state: PeerConnection.IceConnectionState) {
                Log.d(TAG, "main $remoteUsername ICE $state")
                notifyConnectionState(state)
                when (state) {
                    PeerConnection.IceConnectionState.DISCONNECTED -> scheduleIceRestart(3000)
                    PeerConnection.IceConnectionState.FAILED -> scheduleIceRestart(0)
                    PeerConnection.IceConnectionState.CONNECTED, PeerConnection.IceConnectionState.COMPLETED -> {
                        mainHandler.removeCallbacks(iceRestart); iceRestarts = 0
                    }
                    else -> Unit
                }
            }

            override fun onIceCandidate(candidate: IceCandidate) {
                val payload = basePayload()
                    .put("sdpMid", candidate.sdpMid)
                    .put("sdpMLineIndex", candidate.sdpMLineIndex)
                    .put("candidate", candidate.sdp)
                sendSignal("webrtc_ice_candidate", payload)
            }

            override fun onRemoveTrack(receiver: RtpReceiver) {
                val id = runCatching { receiver.track()?.id() }.getOrNull() ?: return
                if (id == remoteInsetTrack?.id()) {
                    remoteInsetTrack = null
                    mainHandler.post { onRemoteInsetTrack(remoteUsername, null) }
                }
            }

            override fun onAddTrack(receiver: RtpReceiver, mediaStreams: Array<out MediaStream>) {
                val track = receiver.track()
                if (track is VideoTrack && mediaStreams.any { it.id == CallInset.STREAM_ID }) {
                    remoteInsetTrack = track
                    mainHandler.post { onRemoteInsetTrack(remoteUsername, track) }
                } else if (track is VideoTrack) {
                    remoteVideoTrack = track
                    attachRemoteFrameObserver(track)
                    notifyRemoteVideoTrack(track)
                } else if (track is AudioTrack) {
                    remoteAudioTrack = track
                }
            }
        })
    }

    private fun startLocalMedia() {
        val pc = peerConnection ?: return
        val activeFactory = factory ?: return
        var mediaError: String? = null

        try {
            localAudioSource = activeFactory.createAudioSource(audioConstraints())
            localAudioTrack = activeFactory.createAudioTrack(AUDIO_TRACK_ID, localAudioSource)
            localAudioTrack?.setEnabled(true)
        } catch (e: Exception) {
            Log.e(TAG, "Unable to start local microphone", e)
            mediaError = "Microphone failed"
            localAudioTrack = null
        }

        // Skip the camera pipeline entirely on audio-only calls. The
        // capturer never opens, so the OS doesn't show the camera-in-use
        // indicator and no preview frame leaks. [enableVideoMidCall]
        // can spin it up later if the user promotes to video.
        if (!audioOnly) {
            startLocalVideo(activeFactory)?.let { error -> mediaError = error }
        }

        synchronized(this) {
            if (released) {
                return
            }
            localAudioTrack?.let { pc.addTrack(it, listOf(STREAM_ID)) }
            localVideoTrack?.let {
                plusVideoCeiling(pc.addTrack(it, listOf(STREAM_ID)))
                attachLocalFrameObserver(it)
                notifyLocalVideoTrack(it)
            }
            notifyLocalMediaState(localVideoTrack != null, localAudioTrack != null, mediaError)
        }
    }

    /**
     * Spin up the camera mid-call for an audio-only session that wants to
     * promote to video. Creates the local video track, adds it to the
     * peer connection, and renegotiates by emitting a fresh offer. The
     * peer's existing `webrtc_offer` listener handles the renegotiation
     * the same way as the initial connection.
     */
    fun enableVideoMidCall() {
        if (released) return
        if (localVideoTrack != null) return
        Thread { enableVideoBlocking() }.apply { name = "AllineEnableVideo"; isDaemon = true }.start()
    }

    /** Opens the camera mid-call and renegotiates so every peer gets it. True when there is video. */
    private fun enableVideoBlocking(): Boolean {
        if (released) return false
        if (localVideoTrack != null) return true
        val pc = peerConnection ?: return false
        val activeFactory = factory ?: return false
        run {
            val error = startLocalVideo(activeFactory)
            synchronized(this) {
                if (released) return@synchronized
                val track = localVideoTrack
                if (track != null) {
                    plusVideoCeiling(pc.addTrack(track, listOf(STREAM_ID)))
                    attachLocalFrameObserver(track)
                    notifyLocalVideoTrack(track)
                    // Attach to every extra (multi-party) peer too so
                    // they receive our new video track. Each connection
                    // then needs a fresh offer to renegotiate the new m=
                    // line.
                    extraPeers.values.forEach { entry ->
                        try { entry.pc.addTrack(track, listOf(STREAM_ID)) } catch (_: Throwable) {}
                    }
                }
                notifyLocalMediaState(track != null, localAudioTrack != null, error)
            }
            if (localVideoTrack != null) {
                // Renegotiate so every connected peer (primary + extras)
                // receives the new video track.
                createOffer()
                extraPeers.keys.toList().forEach { createOfferForExtra(it) }
            }
        }
        return localVideoTrack != null
    }

    private fun startLocalVideo(activeFactory: PeerConnectionFactory): String? {
        var lastError: String? = null

        val capturers = buildList {
            if (Camera2Enumerator.isSupported(context)) {
                createCameraCapturer(Camera2Enumerator(context), "Camera2")?.let {
                    add("Camera2" to it)
                }
            }
            createCameraCapturer(Camera1Enumerator(true), "Camera1Texture")?.let {
                add("Camera1Texture" to it)
            }
            createCameraCapturer(Camera1Enumerator(false), "Camera1")?.let {
                add("Camera1" to it)
            }
            if (lifecycleOwner != null) {
                add(
                    "CameraX" to CameraXVideoCapturer(
                        context = context,
                        lifecycleOwner = lifecycleOwner,
                        onCameraError = { error ->
                            notifyLocalMediaState(false, localAudioTrack != null, error)
                        },
                        onCameraFrame = {
                            notifyLocalVideoFrame()
                        }
                    )
                )
            }
        }

        for ((label, capturer) in capturers) {
            if (released) return "Released"
            val source = activeFactory.createVideoSource(false)
            val helper = SurfaceTextureHelper.create("$CAPTURE_THREAD-$label", eglBase.eglBaseContext)
            val track = activeFactory.createVideoTrack(VIDEO_TRACK_ID, source)
            if (helper == null) {
                lastError = "Camera renderer failed"
                track.dispose()
                source.dispose()
                capturer.dispose()
                continue
            }
            try {
                capturer.initialize(helper, context.applicationContext, source.capturerObserver)
                startCaptureWithFrame(capturer, track, label)
                
                synchronized(this) {
                    if (released) {
                        try { capturer.stopCapture() } catch (_: Exception) {}
                        capturer.dispose()
                        helper.dispose()
                        track.dispose()
                        source.dispose()
                        return "Released"
                    }
                    surfaceTextureHelper = helper
                    localVideoSource = source
                    videoCapturer = capturer
                    localVideoTrack = track
                    localVideoTrack?.setEnabled(true)
                }
                
                Log.d(TAG, "$label camera capture started")
                return null
            } catch (e: Exception) {
                lastError = "Camera failed: ${e.localizedMessage ?: e.javaClass.simpleName}"
                Log.w(TAG, "$label camera failed, trying fallback", e)
                try {
                    capturer.stopCapture()
                } catch (_: Exception) {
                }
                capturer.dispose()
                helper.dispose()
                track.dispose()
                source.dispose()
            }
        }

        localVideoTrack = null
        localVideoSource = null
        surfaceTextureHelper = null
        return lastError ?: "No camera found"
    }

    private fun startCaptureWithFrame(capturer: VideoCapturer, track: VideoTrack, label: String) {
        // Settings → Calls & Video (HD video / Video quality) and Data &
        // Storage (low-data mode) decide the ladder; see CallSettings for the
        // precedence rules. Walked best-first, keeping the first format that
        // actually produces frames.
        val captureFormats = CallSettings.captureLadder()
        var lastError: Exception? = null

        for ((width, height, fps) in captureFormats) {
            if (released) throw IllegalStateException("Manager released")
            val frameLatch = CountDownLatch(1)
            val gotFrame = AtomicBoolean(false)
            val frameSink = VideoSink {
                if (gotFrame.compareAndSet(false, true)) {
                    frameLatch.countDown()
                }
            }
            try {
                track.addSink(frameSink)
                capturer.startCapture(width, height, fps)
                
                var frameReceived = false
                var waited = 0L
                while (waited < FIRST_FRAME_TIMEOUT_MS) {
                    if (released) throw IllegalStateException("Manager released")
                    if (frameLatch.await(50, TimeUnit.MILLISECONDS)) {
                        frameReceived = true
                        break
                    }
                    waited += 50
                }
                
                if (frameReceived) {
                    Log.d(TAG, "$label capture format ${width}x$height@$fps produced a frame")
                    track.removeSink(frameSink)
                    return
                }
                lastError = IllegalStateException("$label ${width}x$height@$fps produced no frames")
                Log.w(TAG, "$label capture format ${width}x$height@$fps produced no frames")
            } catch (e: Exception) {
                lastError = e
                Log.w(TAG, "$label capture format ${width}x$height@$fps failed", e)
            } finally {
                track.removeSink(frameSink)
                if (!gotFrame.get()) {
                    try {
                        capturer.stopCapture()
                    } catch (_: Exception) {
                    }
                }
            }
        }

        throw lastError ?: IllegalStateException("No camera capture format worked")
    }

    private fun notifyLocalVideoTrack(track: VideoTrack?) {
        mainHandler.post { onLocalVideoTrack(track) }
    }

    private fun notifyRemoteVideoTrack(track: VideoTrack?) {
        mainHandler.post { onRemoteVideoTrack(track) }
    }

    private fun notifyConnectionState(state: PeerConnection.IceConnectionState) {
        mainHandler.post { onConnectionState(state) }
    }

    private fun notifyLocalMediaState(cameraReady: Boolean, microphoneReady: Boolean, error: String?) {
        mainHandler.post { onLocalMediaState(cameraReady, microphoneReady, error) }
    }

    private fun notifyLocalVideoFrame() {
        mainHandler.post { onLocalVideoFrame() }
    }

    private fun notifyRemoteVideoFrame() {
        mainHandler.post { onRemoteVideoFrame() }
    }

    private fun createAnswer() {
        Thread {
            try {
                if (!mediaStartLatch.await(5, TimeUnit.SECONDS)) {
                    Log.w(TAG, "Media start timeout before creating answer")
                }
            } catch (e: InterruptedException) {
                return@Thread
            }

            mainHandler.post {
                Log.d(TAG, "Creating WebRTC answer...")
                val pc = peerConnection ?: return@post
                tuneForQuality(pc)
                pc.createAnswer(object : SimpleSdpObserver() {
                    override fun onCreateSuccess(description: SessionDescription) {
                        Log.d(TAG, "Answer created successfully")
                        pc.setLocalDescription(object : SimpleSdpObserver() {
                            override fun onSetSuccess() {
                                Log.d(TAG, "Local description set (ANSWER)")
                                sendSessionDescription("webrtc_answer", description)
                            }
                        }, description)
                    }
                }, offerAnswerConstraints())
            }
        }.start()
    }

    /** A new video sender: give it the ceiling at once (see [applyQualityToSenders]). */
    private fun plusVideoCeiling(sender: org.webrtc.RtpSender?) {
        if (sender == null) return
        applyQualityToSenders()
    }

    private fun sendSessionDescription(event: String, description: SessionDescription) {
        sendSignal(
            event,
            basePayload()
                .put("type", description.type.canonicalForm())
                .put("sdp", CallSettings.plusVoice(description.description))
        )
    }

    private fun flushRemoteCandidates() {
        synchronized(pendingRemoteCandidates) {
            pendingRemoteCandidates.forEach { peerConnection?.addIceCandidate(it) }
            pendingRemoteCandidates.clear()
        }
    }

    /** Opens the camera the user chose in Settings → Calls & Video → Default
     *  camera, falling back to the other one if it can't be opened. */
    private fun createCameraCapturer(enumerator: CameraEnumerator, label: String): CameraVideoCapturer? {
        val deviceNames = enumerator.deviceNames
        val preferBack = CallSettings.defaultCamera == "Back"
        val ordered = if (preferBack) {
            deviceNames.filter { !enumerator.isFrontFacing(it) } +
                deviceNames.filter { enumerator.isFrontFacing(it) }
        } else {
            deviceNames.filter { enumerator.isFrontFacing(it) } +
                deviceNames.filter { !enumerator.isFrontFacing(it) }
        }
        ordered.forEach { name ->
            enumerator.createCapturer(name, cameraEventsHandler("$label:$name"))?.let { return it }
        }
        return null
    }

    private fun cameraEventsHandler(label: String): CameraVideoCapturer.CameraEventsHandler {
        return object : CameraVideoCapturer.CameraEventsHandler {
            override fun onCameraError(errorDescription: String) {
                Log.e(TAG, "$label camera error: $errorDescription")
                cameraDown = true
                notifyLocalMediaState(false, localAudioTrack != null, "Camera failed: $errorDescription")
                recoverCamera()
            }

            override fun onCameraDisconnected() {
                Log.w(TAG, "$label camera disconnected")
                cameraDown = true
                notifyLocalMediaState(false, localAudioTrack != null, "Camera disconnected")
                recoverCamera()
            }

            override fun onCameraFreezed(errorDescription: String) {
                Log.e(TAG, "$label camera frozen: $errorDescription")
                notifyLocalMediaState(false, localAudioTrack != null, "Camera frozen")
            }

            override fun onCameraOpening(cameraName: String) {
                Log.d(TAG, "$label opening camera $cameraName")
            }

            override fun onFirstFrameAvailable() {
                Log.d(TAG, "$label first camera frame")
                if (!localFrameSeen) {
                    localFrameSeen = true
                    notifyLocalVideoFrame()
                }
            }

            override fun onCameraClosed() {
                Log.d(TAG, "$label camera closed")
            }
        }
    }

    private fun attachLocalFrameObserver(track: VideoTrack) {
        localFrameSink?.let { oldSink -> localVideoTrack?.removeSink(oldSink) }
        localFrameSeen = false
        val sink = object : VideoSink {
            override fun onFrame(frame: VideoFrame) {
                if (!localFrameSeen) {
                    localFrameSeen = true
                    notifyLocalVideoFrame()
                }
            }
        }
        localFrameSink = sink
        track.addSink(sink)
    }

    private fun attachRemoteFrameObserver(track: VideoTrack) {
        remoteFrameSink?.let { oldSink -> remoteVideoTrack?.removeSink(oldSink) }
        remoteFrameSeen = false
        val sink = object : VideoSink {
            override fun onFrame(frame: VideoFrame) {
                if (!remoteFrameSeen) {
                    remoteFrameSeen = true
                    notifyRemoteVideoFrame()
                }
            }
        }
        remoteFrameSink = sink
        track.addSink(sink)
    }

    private fun basePayload(): JSONObject {
        return JSONObject()
            .put("sender", currentUsername)
            .put("recipient", remoteUsername)
    }

    private fun offerAnswerConstraints(): MediaConstraints {
        return MediaConstraints().apply {
            mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveAudio", "true"))
            mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveVideo", "true"))
        }
    }

    /** Settings → Calls & Video → AUDIO. These are the real WebRTC audio
     *  constraints, so the three toggles change how the microphone is
     *  processed rather than merely being remembered. */
    private fun audioConstraints(): MediaConstraints {
        return MediaConstraints().apply {
            optional.add(MediaConstraints.KeyValuePair(
                "googEchoCancellation", CallSettings.echoCancellation.toString()))
            optional.add(MediaConstraints.KeyValuePair(
                "googAutoGainControl", CallSettings.autoGainControl.toString()))
            // The high-pass filter is part of the same noise-reduction chain.
            optional.add(MediaConstraints.KeyValuePair(
                "googHighpassFilter", CallSettings.noiseSuppression.toString()))
            optional.add(MediaConstraints.KeyValuePair(
                "googNoiseSuppression", CallSettings.noiseSuppression.toString()))
        }
    }

    private open class SimpleSdpObserver : SdpObserver {
        override fun onCreateSuccess(description: SessionDescription) = Unit
        override fun onSetSuccess() = Unit
        override fun onCreateFailure(error: String) {
            Log.e(TAG, "SDP create failed: $error")
        }
        override fun onSetFailure(error: String) {
            Log.e(TAG, "SDP set failed: $error")
        }
    }

    companion object {
        private const val TAG = "AllineWebRTC"
        /** Never below this, so a wobble can't turn the picture to mush. */
        private const val MIN_BPS = 600_000
        /** Where a call starts, instead of WebRTC's 300 kb/s. */
        private const val START_BPS = 3_000_000
        /** Below this, motion turns to blocks (measured QP > 30 on this phone's H.264). */
        private const val BITS_PER_PIXEL = 0.08
        private const val STREAM_ID = "alline-stream"
        private const val AUDIO_TRACK_ID = "alline-audio"
        private const val VIDEO_TRACK_ID = "alline-video"
        private const val CAPTURE_THREAD = "AllineCameraCapture"
        private const val FIRST_FRAME_TIMEOUT_MS = 1500L
        private var factoryInitialized = false
    }
}
