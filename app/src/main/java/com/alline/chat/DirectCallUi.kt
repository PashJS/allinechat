package com.alline.chat

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.alline.liquidglass.GlassStyles
import com.alline.liquidglass.GlassSurface
import com.alline.liquidglass.components.GlassIconButton
import com.alline.liquidglass.glassSource
import com.alline.liquidglass.rememberGlassBackdrop
import org.webrtc.EglBase
import org.webrtc.VideoTrack

/**
 * The 1:1 call (voice or video), drawn the way group calls are (GroupCall.kt):
 * tiles on a dark stage, a glass header pill, a glass dock. Only the look is
 * here; WebRtcCallManager and the signalling stay in CallScreen.
 */
@Composable
internal fun DirectCallUi(
    state: CallState,
    isAudioCall: Boolean,
    me: UserInfo,
    peer: String,
    peerAvatarUrl: String?,
    /** Everyone on the call besides me. A plain 1:1 is just [peer]. */
    participants: List<String>,
    /** Lower-case usernames talking right now. */
    speaking: Set<String>,
    micOn: Boolean,
    camOn: Boolean,
    speakerOn: Boolean,
    mediaConnected: Boolean,
    isCaller: Boolean,
    elapsedSeconds: Long,
    localTrack: VideoTrack?,
    /** Lower-case username → their video track. */
    peerTracks: Map<String, VideoTrack>,
    /** "Both": my front camera, and each peer's, as second tracks (CallInset). */
    localInset: VideoTrack? = null,
    peerInsets: Map<String, VideoTrack> = emptyMap(),
    peerCamOn: (String) -> Boolean,
    eglContext: EglBase.Context?,
    inPipMode: Boolean,
    onToggleMic: () -> Unit,
    /** What the video button last picked; drives its icon and the self-view's mirror. */
    videoMode: CallVideoMode,
    onVideoMode: (CallVideoMode, android.content.Intent?) -> Unit,
    onToggleSpeaker: () -> Unit,
    onHangUp: () -> Unit,
    onAccept: () -> Unit,
    onReject: () -> Unit,
    onMinimize: () -> Unit,
    /** The quality slider (QualityControl): current choice, null = Settings' default. */
    quality: CallQuality? = null,
    onQuality: (CallQuality) -> Unit = {},
    /** What my video really goes out at (short side, from the call's stats); 0 = unknown. */
    sendingHeight: Int = 0,
) {
    val peerId = peer.lowercase()
    val myId = me.username.lowercase()
    val peerName = ProfileCache.name(peerId) ?: peer
    val others = participants.filter { it.isNotBlank() && !it.equals(me.username, ignoreCase = true) }
        .ifEmpty { listOf(peer) }

    fun videoOf(id: String): (@Composable (Modifier) -> Unit)? {
        val egl = eglContext ?: return null
        if (id == myId) {
            val t = localTrack ?: return null
            if (!camOn) return null
            return { mod -> key(t) { WebRtcVideoRenderer(t, egl, mirror = videoMode == CallVideoMode.Front, modifier = mod) } }
        }
        val t = peerTracks[id] ?: return null
        if (!peerCamOn(id)) return null
        return { mod -> key(t) { WebRtcVideoRenderer(t, egl, mirror = false, modifier = mod) } }
    }
    fun insetOf(id: String): (@Composable (Modifier) -> Unit)? {
        val egl = eglContext ?: return null
        val t = (if (id == myId) localInset else peerInsets[id]) ?: return null
        if (videoOf(id) == null) return null
        return { mod -> key(t) { WebRtcVideoRenderer(t, egl, mirror = id == myId, modifier = mod) } }
    }

    // ── ringing ──
    if (state == CallState.INCOMING) {
        val more = others.size - 1
        IncomingCallView(
            title = peerName,
            subtitle = when {
                more > 0 -> "$peerName and $more more are calling"
                isAudioCall -> "Incoming voice call"
                else -> "Incoming video call"
            },
            avatarName = peer, avatarUrl = peerAvatarUrl, video = !isAudioCall,
            acceptLabel = "Accept", onDecline = onReject, onAccept = onAccept,
        )
        return
    }

    // ── picture in picture: the other person and nothing else ──
    if (inPipMode) {
        Box(Modifier.fillMaxSize().background(CallStageBg), contentAlignment = Alignment.Center) {
            val v = videoOf(peerId)
            if (v != null) v(Modifier.fillMaxSize())
            else LiquidAvatar(name = peer, avatarUrl = peerAvatarUrl, fontSize = 26.sp, modifier = Modifier.size(64.dp))
        }
        return
    }

    val ended = state == CallState.ENDED || state == CallState.DECLINED
    val status = when {
        ended -> "Call ended"
        state == CallState.ACTIVE && mediaConnected -> clock(elapsedSeconds * 1000)
        state == CallState.ACTIVE && !isCaller -> "Connecting…"
        else -> "Calling…"
    }
    val title = if (others.size > 1) "$peerName and ${others.size - 1} more" else peerName

    val density = LocalDensity.current
    val backdrop = rememberGlassBackdrop()
    // A video call opens on the other person; a voice call on everyone side by side.
    var focus by remember(isAudioCall) { mutableStateOf<String?>(if (isAudioCall) null else peerId) }
    val ids = others.map { it.lowercase() } + myId
    if (focus != null && focus !in ids) focus = null

    Box(Modifier.fillMaxSize().background(CallStageBg)) {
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
            val ordered = if (focus != null) ids.sortedBy { if (it == focus) 0 else 1 } else ids
            for (id in ordered) key(id) {
                val (pos, size) = rects[id] ?: (IntOffset.Zero to IntSize(w, h))
                val mine = id == myId
                CallTile(
                    id = id,
                    name = if (mine) "You" else (ProfileCache.name(id) ?: if (id == peerId) peer else id),
                    avatarUrl = if (mine) me.avatar else if (id == peerId) peerAvatarUrl else ProfileCache.avatar(id),
                    micOn = if (mine) micOn else true,
                    pos = pos, size = size,
                    speaking = id in speaking && (!mine || micOn),
                    small = focus != null && id != focus,
                    onTap = { focus = if (focus == id) null else id },
                    video = if (ended) null else videoOf(id),
                    inset = if (ended) null else insetOf(id),
                )
            }
        }

        // ── header: who, and where the call is ──
        Row(
            Modifier.fillMaxWidth().statusBarsPadding().padding(start = 12.dp, end = 104.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AnimatedVisibility(!ended, enter = fadeIn() + scaleIn(), exit = fadeOut() + scaleOut()) {
                Row {
                    GlassIconButton(
                        onClick = onMinimize, backdrop = backdrop, icon = AppIcons.KeyboardArrowDown,
                        contentDescription = "Minimize call", size = 44.dp, iconSize = 18.dp,
                    )
                    Spacer(Modifier.width(10.dp))
                }
            }
            GlassSurface(backdrop, Modifier.height(44.dp).weight(1f, fill = false)) {
                Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        title, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
                        maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false),
                    )
                    Spacer(Modifier.width(8.dp))
                    AnimatedContent(
                        status, transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(120)) }, label = "callStatus",
                    ) {
                        Text(
                            it, maxLines = 1, fontSize = 13.sp,
                            color = if (it == "Call ended") CallDanger else Color.White.copy(0.7f),
                            fontWeight = if (it == "Call ended") FontWeight.SemiBold else FontWeight.Normal,
                        )
                    }
                }
            }
        }

        // ── quality (while my camera is on) ──
        AnimatedVisibility(
            visible = camOn && !ended && videoMode != CallVideoMode.Screen,
            enter = fadeIn() + scaleIn(initialScale = 0.8f), exit = fadeOut() + scaleOut(targetScale = 0.8f),
            modifier = Modifier.align(Alignment.TopEnd),
        ) { QualityControl(backdrop, quality, onQuality, sendingHeight) }

        // ── dock ──
        AnimatedVisibility(
            visible = !ended,
            enter = fadeIn() + slideInVertically { it / 2 },
            exit = fadeOut(tween(220)) + slideOutVertically(tween(260)) { it / 2 },
            modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 18.dp),
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                DockButton(backdrop, if (micOn) AppIcons.Mic else AppIcons.MicOff, if (micOn) "Mute" else "Unmute", lit = !micOn, onClick = onToggleMic)
                VideoModeButton(backdrop, videoMode, onVideoMode)
                DockButton(backdrop, AppIcons.VolumeUp, if (speakerOn) "Speaker off" else "Speaker on", lit = speakerOn, onClick = onToggleSpeaker)
                GlassIconButton(
                    onClick = onHangUp, backdrop = backdrop, icon = AppIcons.CallEnd, contentDescription = "End call",
                    style = GlassStyles.tinted(CallDanger), size = 58.dp, iconSize = 26.dp,
                )
            }
        }
    }
}
