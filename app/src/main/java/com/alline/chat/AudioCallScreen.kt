package com.alline.chat

import android.media.AudioManager
import android.media.ToneGenerator
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.alline.liquidglass.GlassBackdrop
import com.alline.liquidglass.glassSource
import com.alline.liquidglass.rememberGlassBackdrop
import com.kyant.shapes.Capsule
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.launch
import androidx.compose.ui.res.stringResource
import com.alline.liquidglass.GlassStyles
import com.alline.liquidglass.GlassSurface
import com.alline.liquidglass.LocalGlassContentColor
import com.alline.liquidglass.components.GlassIconButton

private val QUICK_REPLIES = listOf(
    "Can't talk right now, I'll text you.",
    "Busy at the moment — call you later.",
    "Not a good time to pick up, sorry."
)

private val KEYPAD_ROWS = listOf(
    listOf("1", "2", "3"),
    listOf("4", "5", "6"),
    listOf("7", "8", "9"),
    listOf("*", "0", "#")
)

private val KEYPAD_LETTERS = mapOf(
    "1" to "", "2" to "ABC", "3" to "DEF",
    "4" to "GHI", "5" to "JKL", "6" to "MNO",
    "7" to "PQRS", "8" to "TUV", "9" to "WXYZ",
    "*" to "", "0" to "+", "#" to ""
)

/**
 * Minimal in-call view of a recent chat message — only what the
 * in-call mini-chat panel needs to render a preview bubble.
 */
data class InCallMessagePreview(
    val text: String,
    val isFromMe: Boolean,
    // Non-null when [isFromMe] is false in a multi-party call — used by
    // the panel to prefix each bubble with the sender's name so the
    // group chat doesn't blur together. For 1:1 calls this stays null.
    val sender: String? = null
)

/**
 * Live event pushed from the parent (CallScreen) into the in-call mini-chat
 * panel: either a freshly-received peer message, or the peer's typing
 * status flipping. The panel collects from a [SharedFlow] of these events
 * to keep its view in sync with what arrives during the call.
 */
sealed class InCallPanelEvent {
    data class IncomingMessage(val msg: InCallMessagePreview) : InCallPanelEvent()
    data class PeerTyping(val typing: Boolean) : InCallPanelEvent()
}

/**
 * Three-state hold for the in-call UI:
 *  - [None]      — call is live, normal status (elapsed timer, etc).
 *  - [SelfHeld]  — I tapped Hold. My side shows "On Hold". Mic + remote
 *                  audio are muted both ends.
 *  - [PeerHeld]  — The peer tapped Hold on their side. My side shows
 *                  "{peer} is on hold" so I know who paused the call.
 *
 * We don't merge SelfHeld and PeerHeld into a single boolean because the
 * status label has to differentiate "I'm holding them" from "they're
 * holding me" — and the audio routing is the same in both cases (full
 * mute both ways), so the only thing that varies is the message text.
 */
enum class HoldState { None, SelfHeld, PeerHeld }

/**
 * Where in-call audio is routed. The OS dialer presents the same three
 * categories so the user can pick freely; we model them as a sealed type
 * so the sheet UI stays simple and the audio manager wiring stays clear.
 */
sealed class CallAudioOutput {
    /** Top "earpiece" speaker only — the default for a held-to-ear call. */
    data object Earpiece : CallAudioOutput()
    /** Loudspeaker — both upper and lower speakers fire. */
    data object Speaker : CallAudioOutput()
    /** A connected Bluetooth audio device, identified by AudioDeviceInfo id. */
    data class Bluetooth(val name: String, val deviceId: Int) : CallAudioOutput()
}

/**
 * Process-lifetime store of callers the user has hit "Silence" on. The
 * Silence button doesn't kill the local ringtone — it puts the caller
 * on a 5-minute cooldown so a spammy caller can't keep hammering the
 * dialog. Lookups by lowercase username; entries auto-expire on read.
 *
 * Memory-only by design: a fresh app process resets the silence list,
 * which is what we want (silence is a transient annoyance reaction,
 * not a durable block).
 */
object CallSilenceStore {
    private const val SILENCE_DURATION_MS = 5L * 60L * 1000L
    private val silencedUntil = java.util.concurrent.ConcurrentHashMap<String, Long>()

    fun silence(username: String) {
        if (username.isBlank()) return
        silencedUntil[username.lowercase()] = System.currentTimeMillis() + SILENCE_DURATION_MS
    }

    fun isSilenced(username: String): Boolean {
        if (username.isBlank()) return false
        val key = username.lowercase()
        val until = silencedUntil[key] ?: return false
        if (System.currentTimeMillis() > until) {
            silencedUntil.remove(key)
            return false
        }
        return true
    }
}

/**
 * Classic phone-call style audio UI — same emotional shape as the OS
 * call screen, with our liquid-glass control set.
 *
 * Every action button is wired:
 *  - Add        → opens a contact picker, invites the chosen user via chat.
 *  - Mute       → toggles local microphone (parent-supplied callback).
 *  - Camera     → upgrades the call to video (parent flips callKind).
 *  - Output     → toggles speakerphone (parent-supplied callback).
 *  - Keypad     → opens a DTMF dialpad overlay; tones via ToneGenerator.
 *  - More       → popup with three actions:
 *      • Hold call    → mutes mic + remote-audio; status flips to "On Hold".
 *      • Send message → slides a mini-chat panel down from the top
 *                       showing the last 2 messages + an input bar.
 *      • Report user  → opens email composer to support@allinechat.com.
 *  - Hang up    → ends the call.
 *
 * INCOMING layout (bottom up):
 *   * 72 dp Decline (red) + Answer (green) — primary actions.
 *   * 56 dp Message + Silence — secondary row.
 *   * Tap Message → slides up a sheet of three canned replies; pick
 *     one and it's sent to the caller as a chat message and the
 *     call gets declined.
 *   * Tap Silence → adds the caller to a 5-minute silence list (see
 *     [CallSilenceStore]) and declines the current call.
 */
@Composable
fun AudioCallContent(
    recipient: String,
    recipientAvatarUrl: String?,
    state: CallState,
    elapsedSeconds: Long,
    @Suppress("UNUSED_PARAMETER") backdrop: GlassBackdrop,
    // Multi-party: every other person on the call (excludes self).
    // For a 1:1 call this is just [recipient]; for a multi-party call
    // it's the full list of co-participants. Drives the avatar grid in
    // the ACTIVE state and the "X and Y are calling" status text in the
    // INCOMING state.
    allParticipants: List<String> = emptyList(),
    // Lowercased usernames currently speaking. Drives the animated
    // green outline around each participant's avatar tile.
    speakingUsers: Set<String> = emptySet(),
    microphoneEnabled: Boolean,
    // Current audio route + the BT devices the user can pick from. The
    // Output button opens a sheet listing these; selection is committed
    // via [onSelectOutput].
    currentOutput: CallAudioOutput = CallAudioOutput.Earpiece,
    availableBtDevices: List<CallAudioOutput.Bluetooth> = emptyList(),
    onSelectOutput: (CallAudioOutput) -> Unit = {},
    onMinimize: () -> Unit,
    onToggleMute: () -> Unit,
    // Camera control inside the audio call. Tapping the "Camera" button
    // no longer promotes the whole call to video; it just enables the
    // local mic-mate camera, shows a small overlay window with the
    // feed, and signals peers so they see the same small window on
    // their side. Toggle again to turn it off.
    localCameraOn: Boolean = false,
    onToggleCamera: () -> Unit = {},
    // Flip between front/back cameras while in-call. Footer shows the
    // flip icon in place of the legacy Add button — Add itself moved
    // to the More menu.
    onFlipCamera: () -> Unit = {},
    localVideoTrack: org.webrtc.VideoTrack? = null,
    remoteVideoTrack: org.webrtc.VideoTrack? = null,
    remoteCameraOn: Boolean = false,
    eglBaseContext: org.webrtc.EglBase.Context? = null,
    // Multi-party: per-peer video tracks + camera-on flags, keyed by
    // lowercased username. When a peer's camera is on AND we have
    // their video track, their grid tile renders the live feed
    // instead of the avatar.
    participantVideoTracks: Map<String, org.webrtc.VideoTrack> = emptyMap(),
    participantCamerasOn: Map<String, Boolean> = emptyMap(),
    onHangUp: () -> Unit,
    onAccept: () -> Unit,
    onReject: () -> Unit,
    onSilence: () -> Unit = {},
    onQuickReply: (String) -> Unit = {},
    // Contact picker (Add) — load names, send invite to picked name.
    loadInviteContacts: suspend () -> List<String> = { emptyList() },
    onInviteContact: (String) -> Unit = {},
    // Shared hold state — `None`, `SelfHeld`, or `PeerHeld`. Parent owns
    // the source of truth so the peer's `call_hold_toggle` signal can
    // flip our UI without a separate code path.
    holdState: HoldState = HoldState.None,
    onToggleHold: () -> Unit = {},
    // In-call Send Message panel.
    loadRecentMessages: suspend () -> List<InCallMessagePreview> = { emptyList() },
    onSendInCallMessage: (String) -> Unit = {},
    // Live events fed from the parent: peer messages + typing status.
    peerEvents: SharedFlow<InCallPanelEvent>? = null,
    // Fired when the user types / stops typing inside the panel.
    // Parent emits the matching socket events to the peer.
    onPanelTyping: (Boolean) -> Unit = {},
    // Report user — parent fires Intent to support@allinechat.com.
    onReportUser: () -> Unit = {}
) {
    val audioBackdrop = rememberGlassBackdrop()
    var showQuickReplies by remember { mutableStateOf(false) }
    var silenced by remember(state) { mutableStateOf(false) }

    // Overlay states for the ACTIVE/RINGING UI.
    var showAddPerson by remember { mutableStateOf(false) }
    var showKeypad by remember { mutableStateOf(false) }
    var showMoreMenu by remember { mutableStateOf(false) }
    var showSendMessage by remember { mutableStateOf(false) }
    var showOutput by remember { mutableStateOf(false) }

    // Multi-party label for INCOMING. `recipient` is the caller, the
    // rest of `allParticipants` are everyone else already on the call.
    val othersBesideCaller = allParticipants.filter { !it.equals(recipient, ignoreCase = true) }
    val incomingText = when (othersBesideCaller.size) {
        0 -> "Incoming voice call"
        1 -> "$recipient and ${othersBesideCaller[0]} are calling"
        else -> "$recipient & ${othersBesideCaller.size} more are calling"
    }
    // We're in multi-party mode when more than one other person is on
    // the call. Drives the avatar-grid body + footer button layout.
    val isMultiParty = allParticipants.size > 1
    // 1:1 camera mode: once either side turns on their camera during an
    // ACTIVE 1:1 audio call, the screen flips to a video-call-like
    // layout — fullscreen primary view (peer's camera or avatar), small
    // bottom-right secondary tile (mine), tap-to-swap. Footer also
    // morphs to the multi-party style (Camera · Mic · End · Flip · More).
    val inCameraMode = !isMultiParty &&
        state == CallState.ACTIVE &&
        (localCameraOn || remoteCameraOn)
    // Default: peer is the fullscreen primary, I'm in the small tile.
    // Tap the secondary tile to flip — my camera (or avatar) takes the
    // fullscreen and the peer drops into the tile.
    var localIsPrimary by remember { mutableStateOf(false) }
    val statusText = when {
        state == CallState.ACTIVE && holdState == HoldState.SelfHeld -> "On Hold"
        state == CallState.ACTIVE && holdState == HoldState.PeerHeld ->
            "$recipient is on hold"
        state == CallState.RINGING -> "Calling..."
        state == CallState.INCOMING -> incomingText
        state == CallState.ACTIVE -> formatElapsed(elapsedSeconds)
        state == CallState.ENDED -> "Call ended"
        state == CallState.DECLINED -> "Declined"
        else -> ""
    }

    // Reset which side is primary whenever camera mode flips off, so the
    // next time a camera comes on we start from "peer is primary" again.
    LaunchedEffect(inCameraMode) {
        if (!inCameraMode) localIsPrimary = false
    }

    Box(modifier = Modifier.fillMaxSize()) {
        // ─── Captured background ─────────────────────────────
        // Gradient lives at the bottom of the captured layer. In camera
        // mode the primary fullscreen video also lives INSIDE this
        // layer so glass surfaces (chevron, footer buttons, header
        // pill) refract the actual visible content — not a fixed
        // gradient that's been covered up by the video.
        val ctx = eglBaseContext
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        0f to Color(0xFF101317),
                        0.4f to Color(0xFF1B2433),
                        1f to Color(0xFF2A2235)
                    )
                )
                .glassSource(audioBackdrop)
        ) {
            if (inCameraMode && ctx != null) {
                // Primary fullscreen — whichever side is "primary" right
                // now. If their camera is on, render the video; otherwise
                // fall back to a centered avatar+name treatment so the
                // screen never goes black just because a side toggled
                // their camera off mid-call.
                val primaryShowingLocal = localIsPrimary
                val primaryTrack = if (primaryShowingLocal) localVideoTrack else remoteVideoTrack
                val primaryCamOn = if (primaryShowingLocal) localCameraOn else remoteCameraOn
                val primaryName = if (primaryShowingLocal) "You" else recipient
                val primaryAvatar = if (primaryShowingLocal) null else recipientAvatarUrl
                val primaryMirror = primaryShowingLocal
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black)
                ) {
                    if (primaryTrack != null && primaryCamOn) {
                        WebRtcVideoRenderer(
                            track = primaryTrack,
                            eglBaseContext = ctx,
                            mirror = primaryMirror,
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        Column(
                            modifier = Modifier.fillMaxSize(),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center
                        ) {
                            LiquidAvatar(
                                name = primaryName,
                                avatarUrl = primaryAvatar,
                                modifier = Modifier
                                    .size(150.dp)
                                    .border(3.dp, Color.White.copy(alpha = 0.85f), CircleShape),
                                fontSize = 56.sp
                            )
                            Spacer(Modifier.height(20.dp))
                            Text(
                                text = primaryName,
                                fontSize = 30.sp,
                                color = Color.White,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = (-0.5).sp
                            )
                        }
                    }
                }
            }
        }

        // ─── Top bar: minimize chevron + (camera mode) header pill ───
        // Layout choice depends on whether camera mode is active:
        //   * camera mode → header pill (avatar + name + duration) at
        //     TopStart, chevron at TopEnd. Matches the video-call layout.
        //   * normal audio → chevron at TopStart, no pill (the big
        //     centered avatar + status text already cover identity +
        //     duration).
        val chevronAlignment = if (inCameraMode) Alignment.TopEnd else Alignment.TopStart
        val chevronPadding = if (inCameraMode) {
            Modifier.padding(top = 16.dp, end = 16.dp)
        } else {
            Modifier.padding(top = 16.dp, start = 16.dp)
        }
        AnimatedVisibility(
            visible = state == CallState.ACTIVE || state == CallState.RINGING,
            enter = fadeIn(animationSpec = tween(200)),
            exit = fadeOut(animationSpec = tween(200)),
            modifier = Modifier
                .align(chevronAlignment)
                .statusBarsPadding()
                .then(chevronPadding)
        ) {
            GlassIconButton(
                onClick = onMinimize,
                backdrop = audioBackdrop,
                icon = AppIcons.KeyboardArrowDown,
                contentDescription = "Minimize",
                size = 46.dp,
                iconSize = 24.dp
            )
        }

        // ─── Header pill (camera mode only) ───
        // Avatar + name (above) + call duration (below) inside one
        // capsule of liquid glass. Refracts the camera underneath so
        // the pill reads as glass-over-video, not a flat chip.
        if (inCameraMode) {
            CallInfoPill(
                backdrop = audioBackdrop,
                name = recipient,
                avatarUrl = recipientAvatarUrl,
                subtitle = when {
                    holdState == HoldState.SelfHeld -> "On Hold"
                    holdState == HoldState.PeerHeld -> "$recipient is on hold"
                    else -> formatElapsed(elapsedSeconds)
                },
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .statusBarsPadding()
                    .padding(top = 16.dp, start = 16.dp)
            )
        }

        // ─── Secondary tile ───
        //   * camera mode → the OTHER side (peer if I'm fullscreen, me
        //     otherwise). Tap-to-swap is the only way to switch primary.
        //   * multi-party / 1:1 my-camera-only → my self-view tile
        //     (the participant grid handles peer feeds in multi-party).
        if (inCameraMode && ctx != null) {
            val secondaryShowingLocal = !localIsPrimary
            val secondaryTrack = if (secondaryShowingLocal) localVideoTrack else remoteVideoTrack
            val secondaryCamOn = if (secondaryShowingLocal) localCameraOn else remoteCameraOn
            val secondaryName = if (secondaryShowingLocal) "You" else recipient
            val secondaryAvatar = if (secondaryShowingLocal) null else recipientAvatarUrl
            val secondaryMirror = secondaryShowingLocal
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .navigationBarsPadding()
                    .padding(end = 16.dp, bottom = 200.dp)
                    .size(width = 100.dp, height = 140.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color.Black)
                    .border(
                        1.dp,
                        Color.White.copy(alpha = 0.25f),
                        RoundedCornerShape(14.dp)
                    )
                    .clickable { localIsPrimary = !localIsPrimary },
                contentAlignment = Alignment.Center
            ) {
                if (secondaryTrack != null && secondaryCamOn) {
                    WebRtcVideoRenderer(
                        track = secondaryTrack,
                        eglBaseContext = ctx,
                        mirror = secondaryMirror,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    LiquidAvatar(
                        name = secondaryName,
                        avatarUrl = secondaryAvatar,
                        modifier = Modifier.size(46.dp),
                        fontSize = 17.sp
                    )
                }
            }
        } else if (localCameraOn && localVideoTrack != null && ctx != null) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .navigationBarsPadding()
                    .padding(end = 16.dp, bottom = 200.dp)
                    .size(width = 100.dp, height = 140.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color.Black)
                    .border(
                        1.dp,
                        Color.White.copy(alpha = 0.25f),
                        RoundedCornerShape(14.dp)
                    )
            ) {
                WebRtcVideoRenderer(
                    track = localVideoTrack,
                    eglBaseContext = ctx,
                    mirror = true,
                    modifier = Modifier.fillMaxSize()
                )
            }
        }

        // ─── Status + body ───
        // Rendered OUTSIDE the captured backdrop layer so the dominant
        // avatar colour never leaks into the glass surfaces. The body
        // swaps between a 1:1 portrait (single huge avatar + name) and
        // a multi-party grid (2-per-row, capped at 6) once more than
        // one other person is on the call.
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(top = 96.dp, start = 24.dp, end = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // In camera mode the header pill already shows name + duration,
            // so the centered status row would just clutter the top of the
            // video frame. Hide it.
            if (!inCameraMode) {
                Text(
                    text = statusText,
                    fontSize = 15.sp,
                    color = Color.White.copy(alpha = 0.82f),
                    fontWeight = FontWeight.Medium,
                    letterSpacing = (-0.1).sp
                )
                Spacer(Modifier.height(34.dp))
            }
            if (isMultiParty && state == CallState.ACTIVE) {
                ParticipantsGrid(
                    participants = allParticipants,
                    speakingUsers = speakingUsers,
                    videoTracks = participantVideoTracks,
                    camerasOn = participantCamerasOn,
                    eglBaseContext = eglBaseContext
                )
            } else if (inCameraMode) {
                // The fullscreen primary view above renders the avatar /
                // video — skip the duplicate body so the camera fills
                // the frame cleanly.
            } else {
                SpeakingAvatarFrame(
                    speaking = recipient.lowercase() in speakingUsers,
                    size = 150.dp
                ) {
                    LiquidAvatar(
                        name = recipient,
                        // The photo, not a letter: fetched at call start, or what
                        // the cache already knew while that fetch is in flight.
                        avatarUrl = recipientAvatarUrl ?: ProfileCache.avatar(recipient) ?: ContactStore.avatarOf(recipient),
                        modifier = Modifier
                            .size(150.dp)
                            .border(3.dp, Color.White.copy(alpha = 0.85f), CircleShape),
                        fontSize = 56.sp
                    )
                }
                Spacer(Modifier.height(20.dp))
                Text(
                    text = ContactStore.displayName(recipient),
                    fontSize = 30.sp,
                    color = Color.White,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = (-0.5).sp
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "@${recipient.lowercase()}",
                    fontSize = 14.sp,
                    color = Color.White.copy(alpha = 0.55f),
                    fontWeight = FontWeight.Medium
                )
            }
        }

        // ─── Bottom controls ───
        if (state == CallState.INCOMING) {
            Column(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 32.dp)
                    .padding(bottom = 56.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    AudioCallSmallButton(
                        backdrop = audioBackdrop,
                        icon = AppIcons.Message,
                        label = "Message",
                        onClick = { showQuickReplies = true }
                    )
                    AudioCallSmallButton(
                        backdrop = audioBackdrop,
                        icon = AppIcons.DoNotDisturbOn,
                        label = if (silenced) "Silenced" else "Silence",
                        active = silenced,
                        onClick = {
                            if (!silenced) {
                                silenced = true
                                onSilence()
                            }
                        }
                    )
                }

                Spacer(Modifier.height(56.dp))

                // Locked: slide to answer instead of a tap target. The phone is
                // in a pocket or on a table when it rings, and a pocket cannot
                // slide — which is the whole reason phones answer this way.
                if (rememberDeviceLocked()) {
                    // The slide is the whole control — see the note in
                    // CallScreen.IncomingControls. Pulling it the other way
                    // declines.
                    SlideToAnswer(
                        onAnswer = onAccept,
                        onDecline = onReject,
                        backdrop = audioBackdrop
                    )
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        AudioCallHangupButton(
                            backdrop = audioBackdrop,
                            color = Color(0xFFFF453A),
                            icon = AppIcons.CallEnd,
                            onClick = onReject
                        )
                        AudioCallHangupButton(
                            backdrop = audioBackdrop,
                            color = Color(0xFF34C759),
                            icon = AppIcons.Call,
                            onClick = onAccept
                        )
                    }
                }
            }
        } else if (((isMultiParty) || inCameraMode) && state == CallState.ACTIVE) {
            // Multi-party footer — bare icon buttons, no glass surface
            // box. Five actions across: Camera, Mic, Hang Up, Flip, More.
            // Everything else (Output, Keypad, Hold, Add, Send Message,
            // Report) lives inside the More menu.
            //
            // Also used for 1:1 calls once a camera is active: the
            // video-call-style footer reads cleaner than the audio dial
            // pad layout when the screen is filled with video.
            MultiPartyFooter(
                modifier = Modifier.align(Alignment.BottomCenter),
                backdrop = audioBackdrop,
                microphoneEnabled = microphoneEnabled,
                cameraOn = localCameraOn,
                onToggleMute = onToggleMute,
                onToggleCamera = onToggleCamera,
                onFlipCamera = onFlipCamera,
                onMore = { showMoreMenu = true },
                onHangUp = onHangUp
            )
        } else {
            Column(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 28.dp, vertical = 28.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                // Row 1: Add / Mute / Camera
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    AudioCallActionButton(
                        backdrop = audioBackdrop,
                        icon = AppIcons.Add,
                        label = "Add",
                        active = false,
                        onClick = { showAddPerson = true }
                    )
                    AudioCallActionButton(
                        backdrop = audioBackdrop,
                        icon = if (microphoneEnabled) AppIcons.Mic else AppIcons.MicOff,
                        label = "Mute",
                        active = !microphoneEnabled,
                        onClick = onToggleMute
                    )
                    AudioCallActionButton(
                        backdrop = audioBackdrop,
                        icon = AppIcons.Videocam,
                        label = "Camera",
                        active = localCameraOn,
                        onClick = onToggleCamera
                    )
                }
                Spacer(Modifier.height(22.dp))
                // Row 2: Output / Keypad / More
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    AudioCallActionButton(
                        backdrop = audioBackdrop,
                        icon = when (currentOutput) {
                            CallAudioOutput.Speaker -> AppIcons.VolumeUp
                            is CallAudioOutput.Bluetooth -> AppIcons.Bluetooth
                            CallAudioOutput.Earpiece -> AppIcons.VolumeOff
                        },
                        label = "Output",
                        active = currentOutput != CallAudioOutput.Earpiece,
                        onClick = { showOutput = true }
                    )
                    AudioCallActionButton(
                        backdrop = audioBackdrop,
                        icon = AppIcons.Dialpad,
                        label = "Keypad",
                        active = false,
                        onClick = { showKeypad = true }
                    )
                    AudioCallActionButton(
                        backdrop = audioBackdrop,
                        icon = AppIcons.MoreHoriz,
                        label = "More",
                        active = showMoreMenu,
                        onClick = { showMoreMenu = true }
                    )
                }
                Spacer(Modifier.height(30.dp))
                AudioCallHangupButton(
                    backdrop = audioBackdrop,
                    color = Color(0xFFFF453A),
                    icon = AppIcons.CallEnd,
                    onClick = onHangUp
                )
            }
        }

        // ─── Quick-reply popup (incoming only) ───
        AnimatedVisibility(
            visible = showQuickReplies,
            enter = fadeIn(animationSpec = tween(180)),
            exit = fadeOut(animationSpec = tween(160)),
            modifier = Modifier.fillMaxSize()
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.55f))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = { showQuickReplies = false }
                    )
            )
        }
        AnimatedVisibility(
            visible = showQuickReplies,
            enter = slideInVertically(
                animationSpec = tween(240),
                initialOffsetY = { it }
            ) + fadeIn(tween(220)),
            exit = slideOutVertically(
                animationSpec = tween(180),
                targetOffsetY = { it }
            ) + fadeOut(tween(140)),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(horizontal = 12.dp, vertical = 12.dp)
        ) {
            QuickReplySheet(
                onPick = { text ->
                    showQuickReplies = false
                    onQuickReply(text)
                },
                onCancel = { showQuickReplies = false }
            )
        }

        // ─── Add Person picker ───
        AnimatedVisibility(
            visible = showAddPerson,
            enter = fadeIn(animationSpec = tween(180)),
            exit = fadeOut(animationSpec = tween(160)),
            modifier = Modifier.fillMaxSize()
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.55f))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = { showAddPerson = false }
                    )
            )
        }
        AnimatedVisibility(
            visible = showAddPerson,
            enter = slideInVertically(
                animationSpec = tween(240),
                initialOffsetY = { it }
            ) + fadeIn(tween(220)),
            exit = slideOutVertically(
                animationSpec = tween(180),
                targetOffsetY = { it }
            ) + fadeOut(tween(140)),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(horizontal = 12.dp, vertical = 12.dp)
        ) {
            AddPersonSheet(
                loadContacts = loadInviteContacts,
                onPick = { name ->
                    showAddPerson = false
                    onInviteContact(name)
                },
                onCancel = { showAddPerson = false }
            )
        }

        // ─── Keypad overlay ───
        AnimatedVisibility(
            visible = showKeypad,
            enter = fadeIn(animationSpec = tween(180)),
            exit = fadeOut(animationSpec = tween(160)),
            modifier = Modifier.fillMaxSize()
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.55f))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = { showKeypad = false }
                    )
            )
        }
        AnimatedVisibility(
            visible = showKeypad,
            enter = slideInVertically(
                animationSpec = tween(240),
                initialOffsetY = { it }
            ) + fadeIn(tween(220)),
            exit = slideOutVertically(
                animationSpec = tween(180),
                targetOffsetY = { it }
            ) + fadeOut(tween(140)),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(horizontal = 12.dp, vertical = 12.dp)
        ) {
            KeypadOverlay(onClose = { showKeypad = false })
        }

        // ─── Audio output sheet ───
        AnimatedVisibility(
            visible = showOutput,
            enter = fadeIn(animationSpec = tween(180)),
            exit = fadeOut(animationSpec = tween(160)),
            modifier = Modifier.fillMaxSize()
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.55f))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = { showOutput = false }
                    )
            )
        }
        AnimatedVisibility(
            visible = showOutput,
            enter = slideInVertically(
                animationSpec = tween(240),
                initialOffsetY = { it }
            ) + fadeIn(tween(220)),
            exit = slideOutVertically(
                animationSpec = tween(180),
                targetOffsetY = { it }
            ) + fadeOut(tween(140)),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(horizontal = 12.dp, vertical = 12.dp)
        ) {
            OutputSheet(
                currentOutput = currentOutput,
                bluetoothDevices = availableBtDevices,
                onPick = { selection ->
                    showOutput = false
                    onSelectOutput(selection)
                },
                onCancel = { showOutput = false }
            )
        }

        // ─── More menu popup ───
        AnimatedVisibility(
            visible = showMoreMenu,
            enter = fadeIn(animationSpec = tween(180)),
            exit = fadeOut(animationSpec = tween(160)),
            modifier = Modifier.fillMaxSize()
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.55f))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = { showMoreMenu = false }
                    )
            )
        }
        AnimatedVisibility(
            visible = showMoreMenu,
            enter = slideInVertically(
                animationSpec = tween(240),
                initialOffsetY = { it }
            ) + fadeIn(tween(220)),
            exit = slideOutVertically(
                animationSpec = tween(180),
                targetOffsetY = { it }
            ) + fadeOut(tween(140)),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(horizontal = 12.dp, vertical = 12.dp)
        ) {
            MoreMenuSheet(
                // Pass the FULL hold state so the menu can hide the
                // Hold/Resume row from the peer side — only the user who
                // tapped Hold can take the call off hold.
                holdState = holdState,
                // In multi-party (and 1:1 camera mode) the bare footer
                // drops the Output and Keypad standalone buttons, so
                // they live inside More instead. Plain 1:1 audio keeps
                // them as top-level buttons and skips them in the menu.
                showKeypadOption = isMultiParty || inCameraMode,
                showOutputOption = isMultiParty || inCameraMode,
                // Add-person moved out of the footer; lives in More now.
                showAddOption = isMultiParty || inCameraMode,
                onToggleHold = {
                    onToggleHold()
                    showMoreMenu = false
                },
                onSendMessage = {
                    showMoreMenu = false
                    showSendMessage = true
                },
                onOpenKeypad = {
                    showMoreMenu = false
                    showKeypad = true
                },
                onOpenOutput = {
                    showMoreMenu = false
                    showOutput = true
                },
                onAddPerson = {
                    showMoreMenu = false
                    showAddPerson = true
                },
                onReport = {
                    showMoreMenu = false
                    onReportUser()
                },
                onCancel = { showMoreMenu = false }
            )
        }

        // ─── Send Message mini-chat panel (top of screen) ───
        AnimatedVisibility(
            visible = showSendMessage,
            enter = fadeIn(animationSpec = tween(160)),
            exit = fadeOut(animationSpec = tween(140)),
            modifier = Modifier.fillMaxSize()
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.45f))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = { showSendMessage = false }
                    )
            )
        }
        AnimatedVisibility(
            visible = showSendMessage,
            enter = slideInVertically(
                animationSpec = tween(240),
                initialOffsetY = { -it }
            ) + fadeIn(tween(220)),
            exit = slideOutVertically(
                animationSpec = tween(180),
                targetOffsetY = { -it }
            ) + fadeOut(tween(140)),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(horizontal = 12.dp, vertical = 12.dp)
                .imePadding()
        ) {
            SendMessagePanel(
                recipient = recipient,
                loadRecentMessages = loadRecentMessages,
                peerEvents = peerEvents,
                onPanelTyping = onPanelTyping,
                onSend = { text ->
                    onSendInCallMessage(text)
                },
                onClose = { showSendMessage = false }
            )
        }
    }
}

// ───────────────────────── Add Person picker ─────────────────────────

@Composable
private fun AddPersonSheet(
    loadContacts: suspend () -> List<String>,
    onPick: (String) -> Unit,
    onCancel: () -> Unit
) {
    val contacts = remember { mutableStateListOf<String>() }
    var loading by remember { mutableStateOf(true) }
    var query by remember { mutableStateOf("") }
    LaunchedEffect(Unit) {
        val list = loadContacts()
        contacts.clear()
        contacts.addAll(list)
        loading = false
    }
    val filtered = remember(query, contacts.size) {
        val q = query.trim()
        if (q.isEmpty()) contacts.toList()
        else contacts.filter { it.contains(q, ignoreCase = true) }
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(Color(0xFF1C1F25).copy(alpha = 0.96f))
            .border(0.5.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(20.dp))
            .padding(vertical = 4.dp)
    ) {
        Text(
            text = "Add to call",
            color = Color.White.copy(alpha = 0.65f),
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp)
        )
        // Search bar — filters the contact list as you type.
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 4.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(Color.White.copy(alpha = 0.08f))
                .padding(horizontal = 12.dp, vertical = 10.dp),
            contentAlignment = Alignment.CenterStart
        ) {
            if (query.isEmpty()) {
                Text(
                    text = "Search",
                    color = Color.White.copy(alpha = 0.45f),
                    fontSize = 14.sp
                )
            }
            BasicTextField(
                value = query,
                onValueChange = { query = it },
                textStyle = LocalTextStyle.current.copy(
                    color = Color.White,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium
                ),
                cursorBrush = SolidColor(Color(0xFF4DA3FF)),
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(0.5.dp)
                .background(Color.White.copy(alpha = 0.08f))
        )
        if (loading) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 24.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    "Loading…",
                    color = Color.White.copy(alpha = 0.55f),
                    fontSize = 14.sp
                )
            }
        } else if (filtered.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 24.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = if (query.isBlank()) "No contacts to add" else "No matches for \"$query\"",
                    color = Color.White.copy(alpha = 0.55f),
                    fontSize = 14.sp
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 280.dp)
            ) {
                items(filtered) { name ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onPick(name) }
                            .padding(horizontal = 20.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        LiquidAvatar(
                            name = name,
                            modifier = Modifier.size(36.dp),
                            fontSize = 14.sp
                        )
                        Spacer(Modifier.width(12.dp))
                        Text(
                            text = name,
                            color = Color.White.copy(alpha = 0.92f),
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(6.dp)
                .background(Color.White.copy(alpha = 0.04f))
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onCancel)
                .padding(horizontal = 20.dp, vertical = 16.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = "Cancel",
                color = Color(0xFF4DA3FF),
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold
            )
        }
    }
}

// ───────────────────────── Keypad ─────────────────────────

@Composable
private fun KeypadOverlay(onClose: () -> Unit) {
    // Route tones through the in-call voice stream so the system's
    // call-volume rocker (the one the user actually controls while in a
    // call) governs the keypad too. ToneGenerator's `volume` arg is a
    // percent of the chosen stream's current level — passing 100 means
    // "as loud as the stream is right now", so a user at half call
    // volume hears half-loud DTMF beeps. That matches the OS dialer's
    // behaviour and fixes the "always full blast" feedback.
    val toneGenerator = remember {
        runCatching { ToneGenerator(AudioManager.STREAM_VOICE_CALL, 100) }.getOrNull()
    }
    DisposableEffect(toneGenerator) {
        onDispose { runCatching { toneGenerator?.release() } }
    }
    var entered by remember { mutableStateOf("") }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(Color(0xFF1C1F25).copy(alpha = 0.96f))
            .border(0.5.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(20.dp))
            .padding(vertical = 12.dp)
    ) {
        // Header: dialed digits + close.
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = if (entered.isEmpty()) "Keypad" else entered,
                color = if (entered.isEmpty()) Color.White.copy(alpha = 0.55f) else Color.White,
                fontSize = if (entered.isEmpty()) 13.sp else 24.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.08f))
                    .clickable(onClick = onClose),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    AppIcons.Close,
                    contentDescription = "Close",
                    tint = Color.White,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        KEYPAD_ROWS.forEach { row ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceEvenly
            ) {
                row.forEach { digit ->
                    KeypadKey(
                        digit = digit,
                        // Show "+" beneath the 0 key so the long-press
                        // affordance is discoverable.
                        sub = if (digit == "0") "+" else KEYPAD_LETTERS[digit].orEmpty(),
                        onPress = {
                            entered += digit
                            val tone = dtmfToneForDigit(digit)
                            if (tone != null) {
                                runCatching { toneGenerator?.startTone(tone, 150) }
                            }
                        },
                        onLongPress = if (digit == "0") {
                            {
                                // International-call convention: long-press
                                // 0 emits "+". detectTapGestures fires
                                // either onLongPress OR onPress, never both,
                                // so this won't double-up with a "0" tap.
                                entered += "+"
                            }
                        } else null
                    )
                }
            }
        }
        Spacer(Modifier.height(6.dp))
    }
}

@Composable
private fun KeypadKey(
    digit: String,
    sub: String,
    onPress: () -> Unit,
    onLongPress: (() -> Unit)? = null
) {
    val gestureModifier = if (onLongPress != null) {
        Modifier.pointerInput(Unit) {
            detectTapGestures(
                onTap = { onPress() },
                onLongPress = { onLongPress() }
            )
        }
    } else {
        Modifier.clickable(onClick = onPress)
    }
    Column(
        modifier = Modifier
            .size(70.dp)
            .clip(CircleShape)
            .background(Color.White.copy(alpha = 0.10f))
            .then(gestureModifier),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = digit,
            color = Color.White,
            fontSize = 28.sp,
            fontWeight = FontWeight.Medium,
            letterSpacing = (-0.5).sp
        )
        if (sub.isNotEmpty()) {
            Text(
                text = sub,
                color = Color.White.copy(alpha = 0.55f),
                fontSize = 10.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 1.sp
            )
        }
    }
}

private fun dtmfToneForDigit(digit: String): Int? = when (digit) {
    "0" -> ToneGenerator.TONE_DTMF_0
    "1" -> ToneGenerator.TONE_DTMF_1
    "2" -> ToneGenerator.TONE_DTMF_2
    "3" -> ToneGenerator.TONE_DTMF_3
    "4" -> ToneGenerator.TONE_DTMF_4
    "5" -> ToneGenerator.TONE_DTMF_5
    "6" -> ToneGenerator.TONE_DTMF_6
    "7" -> ToneGenerator.TONE_DTMF_7
    "8" -> ToneGenerator.TONE_DTMF_8
    "9" -> ToneGenerator.TONE_DTMF_9
    "*" -> ToneGenerator.TONE_DTMF_S
    "#" -> ToneGenerator.TONE_DTMF_P
    else -> null
}

// ───────────────────────── Output sheet ─────────────────────────

@Composable
private fun OutputSheet(
    currentOutput: CallAudioOutput,
    bluetoothDevices: List<CallAudioOutput.Bluetooth>,
    onPick: (CallAudioOutput) -> Unit,
    onCancel: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(Color(0xFF1C1F25).copy(alpha = 0.96f))
            .border(0.5.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(20.dp))
            .padding(vertical = 4.dp)
    ) {
        // Bluetooth section. Empty list collapses to a single helper line
        // so the user sees the slot exists even when nothing's paired in.
        OutputSectionLabel("Bluetooth")
        if (bluetoothDevices.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 14.dp)
            ) {
                Text(
                    text = "No Bluetooth devices connected",
                    color = Color.White.copy(alpha = 0.50f),
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium
                )
            }
        } else {
            bluetoothDevices.forEach { dev ->
                OutputRow(
                    icon = AppIcons.Bluetooth,
                    label = dev.name,
                    selected = currentOutput is CallAudioOutput.Bluetooth &&
                        currentOutput.deviceId == dev.deviceId,
                    onClick = { onPick(dev) }
                )
            }
        }

        OutputDivider()

        // Phone section — the built-in speakers. Speaker = both speakers
        // firing as loudspeaker; Phone = top earpiece only.
        OutputSectionLabel("Phone")
        OutputRow(
            icon = AppIcons.VolumeUp,
            label = "Speaker",
            selected = currentOutput == CallAudioOutput.Speaker,
            onClick = { onPick(CallAudioOutput.Speaker) }
        )
        OutputRow(
            icon = AppIcons.VolumeOff,
            label = "Phone",
            selected = currentOutput == CallAudioOutput.Earpiece,
            onClick = { onPick(CallAudioOutput.Earpiece) }
        )

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(6.dp)
                .background(Color.White.copy(alpha = 0.04f))
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onCancel)
                .padding(horizontal = 20.dp, vertical = 16.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = "Cancel",
                color = Color(0xFF4DA3FF),
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold
            )
        }
    }
}

@Composable
private fun OutputSectionLabel(label: String) {
    Text(
        text = label,
        color = Color.White.copy(alpha = 0.55f),
        fontSize = 11.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = 0.5.sp,
        modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp)
    )
}

@Composable
private fun OutputRow(
    icon: ImageVector,
    label: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            icon,
            contentDescription = null,
            tint = Color.White.copy(alpha = 0.85f),
            modifier = Modifier.size(20.dp)
        )
        Spacer(Modifier.width(14.dp))
        Text(
            text = label,
            color = Color.White.copy(alpha = 0.92f),
            fontSize = 16.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.weight(1f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        if (selected) {
            Icon(
                AppIcons.Check,
                contentDescription = "Selected",
                tint = Color(0xFF4DA3FF),
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

@Composable
private fun OutputDivider() {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 20.dp)
            .height(0.5.dp)
            .background(Color.White.copy(alpha = 0.08f))
    )
}

// ───────────────────────── More menu ─────────────────────────

@Composable
private fun MoreMenuSheet(
    holdState: HoldState,
    showKeypadOption: Boolean = false,
    showOutputOption: Boolean = false,
    showAddOption: Boolean = false,
    onToggleHold: () -> Unit,
    onSendMessage: () -> Unit,
    onOpenKeypad: () -> Unit = {},
    onOpenOutput: () -> Unit = {},
    onAddPerson: () -> Unit = {},
    onReport: () -> Unit,
    onCancel: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(Color(0xFF1C1F25).copy(alpha = 0.96f))
            .border(0.5.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(20.dp))
            .padding(vertical = 4.dp)
    ) {
        // Add person (multi-party only). Sits above Send Message so
        // it reads as the primary action for "do something with another
        // person on the call".
        if (showAddOption) {
            MoreMenuRow(
                icon = AppIcons.PersonAdd,
                label = "Add person",
                onClick = onAddPerson
            )
            MoreMenuDivider()
        }
        // Order per spec: Send Message, Keypad, Report, Output, Hold.
        MoreMenuRow(
            icon = AppIcons.Message,
            label = "Send message",
            onClick = onSendMessage
        )
        if (showKeypadOption) {
            MoreMenuDivider()
            MoreMenuRow(
                icon = AppIcons.Dialpad,
                label = "Keypad",
                onClick = onOpenKeypad
            )
        }
        MoreMenuDivider()
        MoreMenuRow(
            icon = AppIcons.Flag,
            label = "Report user",
            destructive = true,
            onClick = onReport
        )
        if (showOutputOption) {
            MoreMenuDivider()
            MoreMenuRow(
                icon = AppIcons.VolumeUp,
                label = "Output",
                onClick = onOpenOutput
            )
        }
        // Hold / Resume row visibility rules:
        //  - None      → "Hold call"   (tap to put the call on hold)
        //  - SelfHeld  → "Resume call" (only the user who held can resume)
        //  - PeerHeld  → row hidden    (the peer is holding; the receiver
        //                               can't take the call off hold)
        if (holdState != HoldState.PeerHeld) {
            MoreMenuDivider()
            val isSelfHeld = holdState == HoldState.SelfHeld
            MoreMenuRow(
                icon = if (isSelfHeld) AppIcons.PlayArrow else AppIcons.Pause,
                label = if (isSelfHeld) "Resume call" else "Hold call",
                onClick = onToggleHold
            )
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(6.dp)
                .background(Color.White.copy(alpha = 0.04f))
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onCancel)
                .padding(horizontal = 20.dp, vertical = 16.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = "Cancel",
                color = Color(0xFF4DA3FF),
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold
            )
        }
    }
}

@Composable
private fun MoreMenuRow(
    icon: ImageVector,
    label: String,
    destructive: Boolean = false,
    onClick: () -> Unit
) {
    val tint = if (destructive) Color(0xFFFF453A) else Color.White.copy(alpha = 0.92f)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 16.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            color = tint,
            fontSize = 16.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.weight(1f)
        )
        Icon(
            icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(20.dp)
        )
    }
}

@Composable
private fun MoreMenuDivider() {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 20.dp)
            .height(0.5.dp)
            .background(Color.White.copy(alpha = 0.08f))
    )
}

// ───────────────────────── Send Message panel ─────────────────────────

@Composable
private fun SendMessagePanel(
    recipient: String,
    loadRecentMessages: suspend () -> List<InCallMessagePreview>,
    peerEvents: SharedFlow<InCallPanelEvent>?,
    onPanelTyping: (Boolean) -> Unit,
    onSend: (String) -> Unit,
    onClose: () -> Unit
) {
    val messages = remember { mutableStateListOf<InCallMessagePreview>() }
    var loading by remember { mutableStateOf(true) }
    var draft by remember { mutableStateOf("") }
    // Peer typing state + an optional "morph target" — when the peer
    // sends a message while they were typing, we keep the typing bubble
    // on screen briefly with the text fading in, mirroring the chat
    // screen's typing-to-message morph.
    var peerTyping by remember { mutableStateOf(false) }
    var morphingTypingTo by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(Unit) {
        val list = loadRecentMessages().takeLast(2)
        messages.clear()
        messages.addAll(list)
        loading = false
    }

    // Subscribe to live updates pushed by the parent. The same SharedFlow
    // backs all listeners, so reopening the panel mid-call resumes from
    // wherever the buffer left off (no replay — only events from now on).
    LaunchedEffect(peerEvents) {
        peerEvents?.collect { event ->
            when (event) {
                is InCallPanelEvent.IncomingMessage -> {
                    val msg = event.msg
                    if (peerTyping || morphingTypingTo != null) {
                        // Morph: typing bubble's content slides into the
                        // real text; ~420ms later we drop the typing
                        // bubble and commit the message into the list.
                        morphingTypingTo = msg.text
                        peerTyping = false
                        scope.launch {
                            delay(420)
                            // Cap at 2 — drop the oldest as the morphed
                            // message lands.
                            messages.add(msg)
                            while (messages.size > 2) messages.removeAt(0)
                            morphingTypingTo = null
                        }
                    } else {
                        messages.add(msg)
                        while (messages.size > 2) messages.removeAt(0)
                    }
                }
                is InCallPanelEvent.PeerTyping -> {
                    if (event.typing) {
                        peerTyping = true
                    } else if (morphingTypingTo == null) {
                        peerTyping = false
                    }
                }
            }
        }
    }

    // Throttle "typing" emissions: fire when the user types and again
    // every 1.5 s if they keep going; fire "stop typing" 2 s after the
    // input goes quiet. Clearing the draft cancels immediately.
    LaunchedEffect(draft) {
        if (draft.isBlank()) {
            onPanelTyping(false)
            return@LaunchedEffect
        }
        onPanelTyping(true)
        delay(2_000)
        onPanelTyping(false)
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(Color(0xFF1C1F25).copy(alpha = 0.96f))
            .border(0.5.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(20.dp))
    ) {
        // Header
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Message",
                    color = Color.White.copy(alpha = 0.55f),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 0.5.sp
                )
                Text(
                    text = ContactStore.displayName(recipient),
                    color = Color.White,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Box(
                modifier = Modifier
                    .size(30.dp)
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.10f))
                    .clickable(onClick = onClose),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    AppIcons.Close,
                    contentDescription = "Close",
                    tint = Color.White,
                    modifier = Modifier.size(16.dp)
                )
            }
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(0.5.dp)
                .background(Color.White.copy(alpha = 0.08f))
        )
        // Last 2 messages
        if (loading) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 20.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    "Loading…",
                    color = Color.White.copy(alpha = 0.55f),
                    fontSize = 13.sp
                )
            }
        } else if (messages.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 20.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    stringResource(R.string.chat_no_messages),
                    color = Color.White.copy(alpha = 0.55f),
                    fontSize = 13.sp
                )
            }
        } else {
            Column(modifier = Modifier.fillMaxWidth().padding(8.dp)) {
                messages.forEach { msg ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = if (msg.isFromMe) Arrangement.End else Arrangement.Start
                    ) {
                        Column(
                            modifier = Modifier
                                .padding(4.dp)
                                .widthIn(max = 240.dp),
                            horizontalAlignment = if (msg.isFromMe) Alignment.End else Alignment.Start
                        ) {
                            // Show sender name above the bubble when it's
                            // a group-chat-style message from someone else.
                            // Skipped for 1:1 (sender == null) and for own.
                            if (!msg.isFromMe && !msg.sender.isNullOrBlank()) {
                                Text(
                                    text = msg.sender,
                                    color = Color.White.copy(alpha = 0.55f),
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(start = 4.dp, bottom = 2.dp)
                                )
                            }
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(
                                        if (msg.isFromMe) AppTheme.accent.copy(alpha = 0.85f)
                                        else Color.White.copy(alpha = 0.12f)
                                    )
                                    .padding(horizontal = 12.dp, vertical = 8.dp)
                            ) {
                                Text(
                                    text = msg.text,
                                    color = Color.White,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 4,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
                // Typing bubble — visible while the peer is typing OR
                // while we're playing back the morph from typing to a
                // freshly received message.
                if (peerTyping || morphingTypingTo != null) {
                    CallPanelTypingBubble(
                        transformingTo = morphingTypingTo,
                        modifier = Modifier.padding(top = 2.dp)
                    )
                }
            }
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(0.5.dp)
                .background(Color.White.copy(alpha = 0.08f))
        )
        // Input bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 38.dp)
                    .clip(RoundedCornerShape(20.dp))
                    .background(Color.White.copy(alpha = 0.10f))
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                contentAlignment = Alignment.CenterStart
            ) {
                if (draft.isEmpty()) {
                    Text(
                        text = "Message",
                        color = Color.White.copy(alpha = 0.45f),
                        fontSize = 14.sp
                    )
                }
                BasicTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    textStyle = LocalTextStyle.current.copy(
                        color = Color.White,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium
                    ),
                    cursorBrush = SolidColor(Color(0xFF4DA3FF)),
                    singleLine = false,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = {
                        val text = draft.trim()
                        if (text.isNotEmpty()) {
                            scope.launch {
                                onSend(text)
                                messages.add(InCallMessagePreview(text = text, isFromMe = true))
                                if (messages.size > 2) {
                                    while (messages.size > 2) messages.removeAt(0)
                                }
                                draft = ""
                            }
                        }
                    }),
                    modifier = Modifier.fillMaxWidth()
                )
            }
            Spacer(Modifier.width(8.dp))
            val canSend = draft.trim().isNotEmpty()
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(
                        if (canSend) AppTheme.accent else Color.White.copy(alpha = 0.10f)
                    )
                    .clickable(enabled = canSend) {
                        val text = draft.trim()
                        if (text.isNotEmpty()) {
                            scope.launch {
                                onSend(text)
                                messages.add(InCallMessagePreview(text = text, isFromMe = true))
                                if (messages.size > 2) {
                                    while (messages.size > 2) messages.removeAt(0)
                                }
                                draft = ""
                            }
                        }
                    },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    AppIcons.Send,
                    contentDescription = "Send",
                    tint = if (canSend) Color.White else Color.White.copy(alpha = 0.45f),
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

// ───────────────────────── Multi-party grid + footer ─────────────────────────

/**
 * Grid of participant avatars. Two per row, capped at six total. If the
 * call has more than six participants, the last tile becomes a "+N"
 * badge showing the overflow count.
 */
@Composable
private fun ParticipantsGrid(
    participants: List<String>,
    speakingUsers: Set<String>,
    videoTracks: Map<String, org.webrtc.VideoTrack> = emptyMap(),
    camerasOn: Map<String, Boolean> = emptyMap(),
    eglBaseContext: org.webrtc.EglBase.Context? = null,
    modifier: Modifier = Modifier
) {
    val cap = 6
    val showOverflow = participants.size > cap
    // When overflow exists, reserve the last slot for the +N badge.
    val displayed = if (showOverflow) participants.take(cap - 1) else participants.take(cap)
    val extra = (participants.size - displayed.size).coerceAtLeast(0)
    val rows = if (showOverflow) {
        // Append a sentinel; the row renderer treats blank-name + extra>0
        // as the +N tile.
        (displayed + "").chunked(2)
    } else {
        displayed.chunked(2)
    }
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(22.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        rows.forEach { rowItems ->
            Row(
                horizontalArrangement = Arrangement.spacedBy(28.dp),
                verticalAlignment = Alignment.Top
            ) {
                rowItems.forEach { name ->
                    if (name.isBlank() && showOverflow) {
                        ParticipantOverflowTile(extra)
                    } else {
                        val key = name.lowercase()
                        val track = videoTracks[key]
                        val cameraOn = camerasOn[key] == true
                        ParticipantTile(
                            name = name,
                            speaking = key in speakingUsers,
                            videoTrack = if (cameraOn) track else null,
                            eglBaseContext = eglBaseContext
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ParticipantTile(
    name: String,
    speaking: Boolean,
    videoTrack: org.webrtc.VideoTrack? = null,
    eglBaseContext: org.webrtc.EglBase.Context? = null
) {
    val showVideo = videoTrack != null && eglBaseContext != null
    Column(
        modifier = Modifier.width(96.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        SpeakingAvatarFrame(speaking = speaking, size = 80.dp) {
            if (showVideo) {
                // Live camera replaces the avatar. Clipped to a circle
                // so the tile shape matches the avatar.
                Box(
                    modifier = Modifier
                        .size(80.dp)
                        .clip(CircleShape)
                        .background(Color.Black)
                ) {
                    WebRtcVideoRenderer(
                        track = videoTrack,
                        eglBaseContext = eglBaseContext,
                        mirror = false,
                        modifier = Modifier.fillMaxSize()
                    )
                }
            } else {
                LiquidAvatar(
                    name = name,
                    modifier = Modifier.size(80.dp),
                    fontSize = 30.sp
                )
            }
        }
        Text(
            text = name,
            color = Color.White,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/**
 * Wraps an avatar in a green ring whose alpha fades in (120 ms) when
 * `speaking` flips true and fades out (260 ms) when it flips false. The
 * inner content is drawn unchanged — only the ring animates — so the
 * avatar itself never jumps.
 */
@Composable
fun SpeakingAvatarFrame(
    speaking: Boolean,
    size: androidx.compose.ui.unit.Dp,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    val alpha by androidx.compose.animation.core.animateFloatAsState(
        targetValue = if (speaking) 1f else 0f,
        animationSpec = if (speaking) {
            androidx.compose.animation.core.tween(120)
        } else {
            androidx.compose.animation.core.tween(260)
        },
        label = "speakingRing"
    )
    Box(
        modifier = modifier.size(size),
        contentAlignment = Alignment.Center
    ) {
        content()
        // Green ring drawn on top, alpha-animated. Sits flush with the
        // avatar's bounds so it reads as the avatar lighting up rather
        // than an extra halo orbiting it.
        Box(
            modifier = Modifier
                .size(size)
                .border(
                    width = 3.dp,
                    color = Color(0xFF34C759).copy(alpha = alpha),
                    shape = CircleShape
                )
        )
    }
}

@Composable
private fun ParticipantOverflowTile(extra: Int) {
    Column(
        modifier = Modifier.width(96.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Box(
            modifier = Modifier
                .size(80.dp)
                .clip(CircleShape)
                .background(Color.White.copy(alpha = 0.15f))
                .border(2.dp, Color.White.copy(alpha = 0.5f), CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = "+$extra",
                color = Color.White,
                fontSize = 22.sp,
                fontWeight = FontWeight.SemiBold
            )
        }
        Text(
            text = "more",
            color = Color.White.copy(alpha = 0.55f),
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium
        )
    }
}

/**
 * Liquid-glass pill shown at the top-left during 1:1 camera mode. One
 * capsule containing: small avatar on the left, name on top, subtitle
 * (call duration or hold status) below. Glass refracts whatever sits
 * underneath (camera feed or avatar), so the pill reads as a piece of
 * UI floating over the call, not a flat chip.
 */
@Composable
private fun CallInfoPill(
    backdrop: GlassBackdrop,
    name: String,
    avatarUrl: String?,
    subtitle: String,
    modifier: Modifier = Modifier
) {
    GlassSurface(backdrop, modifier.widthIn(max = 240.dp)) {
        val ink = LocalGlassContentColor.current
        Row(
            Modifier.padding(start = 6.dp, end = 14.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            LiquidAvatar(
                name = name,
                avatarUrl = avatarUrl,
                modifier = Modifier.size(36.dp),
                fontSize = 14.sp
            )
            Spacer(Modifier.width(10.dp))
            Column {
                Text(
                    text = name,
                    color = ink,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    letterSpacing = (-0.1).sp
                )
                Text(
                    text = subtitle,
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

/**
 * Bare footer of icon buttons for the multi-party ACTIVE state. No
 * glass surface around the row — per spec it sits as a plain footer,
 * just the icons sitting on top of the gradient background.
 *
 * Order: Camera · Mic · Hang up · Add · More
 */
@Composable
private fun MultiPartyFooter(
    backdrop: GlassBackdrop,
    microphoneEnabled: Boolean,
    cameraOn: Boolean,
    onToggleMute: () -> Unit,
    onToggleCamera: () -> Unit,
    onFlipCamera: () -> Unit,
    onMore: () -> Unit,
    onHangUp: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 16.dp, vertical = 22.dp),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically
    ) {
        FooterIconButton(
            backdrop = backdrop,
            icon = AppIcons.Videocam,
            label = "Camera",
            active = cameraOn,
            onClick = onToggleCamera
        )
        FooterIconButton(
            backdrop = backdrop,
            icon = if (microphoneEnabled) AppIcons.Mic else AppIcons.MicOff,
            label = "Mic",
            active = !microphoneEnabled,
            onClick = onToggleMute
        )
        FooterIconButton(
            backdrop = backdrop,
            icon = AppIcons.CallEnd,
            label = "End",
            destructive = true,
            onClick = onHangUp
        )
        FooterIconButton(
            backdrop = backdrop,
            icon = AppIcons.FlipCameraIos,
            label = "Flip",
            onClick = onFlipCamera
        )
        FooterIconButton(
            backdrop = backdrop,
            icon = AppIcons.MoreHoriz,
            label = "More",
            onClick = onMore
        )
    }
}

@Composable
private fun FooterIconButton(
    backdrop: GlassBackdrop,
    icon: ImageVector,
    label: String,
    active: Boolean = false,
    destructive: Boolean = false,
    onClick: () -> Unit
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        GlassIconButton(
            onClick = onClick,
            backdrop = backdrop,
            icon = icon,
            contentDescription = label,
            style = when {
                destructive -> GlassStyles.tinted(Color(0xFFFF453A))
                active -> GlassStyles.tinted(Color.White, 0.9f)
                else -> GlassStyles.Regular
            },
            size = 54.dp,
            iconSize = 24.dp
        )
        Text(
            text = label,
            color = Color.White.copy(alpha = 0.85f),
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium
        )
    }
}

// ───────────────────────── Misc helpers ─────────────────────────

@Composable
private fun AudioCallSmallButton(
    backdrop: GlassBackdrop,
    icon: ImageVector,
    label: String,
    active: Boolean = false,
    onClick: () -> Unit
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        GlassIconButton(
            onClick = onClick,
            backdrop = backdrop,
            icon = icon,
            contentDescription = label,
            style = if (active) GlassStyles.tinted(Color.White, 0.9f) else GlassStyles.Regular,
            size = 56.dp,
            iconSize = 22.dp
        )
        Text(
            text = label,
            color = Color.White.copy(alpha = 0.82f),
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium
        )
    }
}

@Composable
private fun QuickReplySheet(
    onPick: (String) -> Unit,
    onCancel: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(Color(0xFF1C1F25).copy(alpha = 0.96f))
            .border(0.5.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(20.dp))
            .padding(vertical = 4.dp)
    ) {
        QUICK_REPLIES.forEachIndexed { index, message ->
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onPick(message) }
                    .padding(horizontal = 20.dp, vertical = 16.dp)
            ) {
                Text(
                    text = message,
                    color = Color.White.copy(alpha = 0.92f),
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Medium
                )
            }
            if (index < QUICK_REPLIES.size - 1) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 20.dp)
                        .height(0.5.dp)
                        .background(Color.White.copy(alpha = 0.08f))
                )
            }
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(6.dp)
                .background(Color.White.copy(alpha = 0.04f))
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onCancel)
                .padding(horizontal = 20.dp, vertical = 16.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = "Cancel",
                color = Color(0xFF4DA3FF),
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold
            )
        }
    }
}

@Composable
private fun AudioCallActionButton(
    backdrop: GlassBackdrop,
    icon: ImageVector,
    label: String,
    active: Boolean,
    onClick: () -> Unit
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        GlassIconButton(
            onClick = onClick,
            backdrop = backdrop,
            icon = icon,
            contentDescription = label,
            style = if (active) GlassStyles.tinted(Color.White, 0.9f) else GlassStyles.Regular,
            size = 70.dp,
            iconSize = 28.dp
        )
        Text(
            text = label,
            color = Color.White.copy(alpha = 0.85f),
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium
        )
    }
}

@Composable
private fun AudioCallHangupButton(
    backdrop: GlassBackdrop,
    color: Color,
    icon: ImageVector,
    onClick: () -> Unit
) {
    GlassIconButton(
        onClick = onClick,
        backdrop = backdrop,
        icon = icon,
        contentDescription = null,
        style = GlassStyles.tinted(color),
        size = 72.dp,
        iconSize = 32.dp
    )
}

private fun formatElapsed(totalSeconds: Long): String {
    val h = totalSeconds / 3600
    val m = (totalSeconds % 3600) / 60
    val s = totalSeconds % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s)
    else "%d:%02d".format(m, s)
}
