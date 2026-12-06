package com.alline.chat.watch

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import coil.compose.AsyncImage
import com.alline.chat.AppIcons
import com.alline.chat.LiquidAvatar
import com.alline.chat.ProfileCache
import com.alline.chat.SFIcons
import com.alline.chat.UserInfo
import com.alline.liquidglass.GlassBackdrop
import io.socket.client.Socket
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

// ─── Palette (a video player is dark whatever the app theme is) ─────────────

private val Green = Color(0xFF34C759)
internal val Red = Color(0xFFFF453A)
private val Glass = Color(0x99141416)
private val GlassStrong = Color(0xF21C1C1E)
private val Hairline = Color(0x22FFFFFF)

private fun Context.activity(): Activity? {
    var c: Context? = this
    while (c is ContextWrapper) { if (c is Activity) return c; c = c.baseContext }
    return null
}

private fun Context.hasMic() =
    ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

// ═══ The host composable — mounted once, at the root of the app ═════════════

/**
 * Everything WatchTogether shows, over the whole app: the incoming ring, the
 * outgoing ring, and the landscape watch screen. Mounted once in MainApp.
 */
@Composable
fun WatchHost(user: UserInfo?, socket: Socket?, masterBackdrop: GlassBackdrop) {
    val context = LocalContext.current
    LaunchedEffect(Unit) { WatchManager.init(context) }
    LaunchedEffect(socket, user?.username) {
        if (user != null) WatchManager.bind(socket, user.username)
    }
    val notice by WatchManager.notice.collectAsState()
    LaunchedEffect(notice?.seq) {
        notice?.let { Toast.makeText(context, it.text, Toast.LENGTH_LONG).show() }
    }
    if (user == null) return
    val picker by WatchManager.picker.collectAsState()
    picker?.let { WatchPicker(it) }
    val ph = WatchManager.phase.collectAsState().value
    // Landscape and immersive from the waiting room through the video, held by
    // ONE effect, so moving from one to the other never turns the phone back.
    if (ph is WatchManager.Phase.Outgoing || ph is WatchManager.Phase.Active) LandscapeImmersive()
    when (ph) {
        is WatchManager.Phase.Incoming -> IncomingWatchScreen(ph)
        is WatchManager.Phase.Outgoing -> WaitingRoom(ph, user, masterBackdrop)
        is WatchManager.Phase.Active -> {
            // Accepted: everyone in the waiting room until the host starts the video.
            val started = WatchManager.live.collectAsState().value?.started ?: true
            if (started) WatchScreen(user, masterBackdrop) else JoinedWaitingRoom(user, masterBackdrop)
        }
        WatchManager.Phase.Idle -> Unit
    }
}

/** Landscape, edge to edge, screen kept on — and all of it undone on exit. */
@Composable
private fun LandscapeImmersive() {
    val context = LocalContext.current
    DisposableEffect(Unit) {
        val act = context.activity()
        val prevOrientation = act?.requestedOrientation ?: ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        act?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        act?.window?.let { w ->
            w.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            WindowCompat.getInsetsController(w, w.decorView).apply {
                systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                hide(WindowInsetsCompat.Type.systemBars())
            }
        }
        onDispose {
            act?.requestedOrientation = prevOrientation
            act?.window?.let { w ->
                w.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                WindowCompat.getInsetsController(w, w.decorView).show(WindowInsetsCompat.Type.systemBars())
            }
        }
    }

}

// ═══ Ringing ════════════════════════════════════════════════════════════════

@Composable
private fun RingBackdrop(poster: String?, content: @Composable () -> Unit) {
    Box(
        Modifier
            .fillMaxSize()
            .background(Color(0xFF0B0B0D))
            // Swallow touches: nothing under the ring screen may be tapped.
            .pointerInput(Unit) { detectTapGestures { } }
    ) {
        if (poster != null) {
            AsyncImage(
                model = poster, contentDescription = null, contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize().then(
                    if (android.os.Build.VERSION.SDK_INT >= 31) Modifier.blurCompat() else Modifier
                ),
                alpha = 0.45f,
            )
        }
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0x66000000), Color(0xE6000000)))))
        content()
    }
}

private fun Modifier.blurCompat(): Modifier = this.blur(36.dp)

@Composable
internal fun VideoCard(title: String, poster: String?, youtube: Boolean) {
    Column(
        Modifier
            .widthIn(max = 320.dp)
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(Glass)
            .border(1.dp, Hairline, RoundedCornerShape(18.dp))
    ) {
        Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).background(Color.Black)) {
            if (poster != null) {
                AsyncImage(model = poster, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            } else {
                Icon(AppIcons.PlayArrow, null, tint = Color.White.copy(0.7f), modifier = Modifier.size(40.dp).align(Alignment.Center))
            }
            if (youtube) {
                Text("YouTube", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.align(Alignment.TopStart).padding(8.dp)
                        .clip(RoundedCornerShape(6.dp)).background(Color(0xCCFF0000)).padding(horizontal = 6.dp, vertical = 2.dp))
            }
        }
        Text(title, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 2,
            overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(12.dp))
    }
}

@Composable
internal fun RingButton(icon: ImageVector, label: String, color: Color, beckon: Boolean = false, onClick: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(contentAlignment = Alignment.Center) {
            if (beckon) {
                // A ring that swells out of the button and fades — "answer me".
                val t = rememberInfiniteTransition(label = "beckon")
                val p by t.animateFloat(
                    0f, 1f,
                    infiniteRepeatable(tween(1800), RepeatMode.Restart),
                    label = "beckon-p",
                )
                val grow = (p / 0.7f).coerceAtMost(1f)
                Box(
                    Modifier.size(72.dp + 32.dp * grow).clip(CircleShape)
                        .background(color.copy(alpha = 0.55f * (1f - grow)))
                )
            }
            Box(
                Modifier.size(72.dp).clip(CircleShape).background(color).clickable(onClick = onClick),
                contentAlignment = Alignment.Center
            ) { Icon(icon, label, tint = Color.White, modifier = Modifier.size(30.dp)) }
        }
        Spacer(Modifier.height(8.dp))
        Text(label, color = Color.White.copy(0.85f), fontSize = 13.sp)
    }
}

@Composable
internal fun BigAvatar(user: String) {
    LiquidAvatar(name = user, avatarUrl = ProfileCache.avatar(user), fontSize = 40.sp,
        modifier = Modifier.size(104.dp).border(2.dp, Color.White.copy(0.85f), CircleShape))
}

@Composable
private fun IncomingWatchScreen(ph: WatchManager.Phase.Incoming) {
    val context = LocalContext.current
    val micAsk = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        WatchManager.accept(ph.id, granted)
    }
    BackHandler { /* a ring is answered or declined, never swiped away by accident */ }
    RingBackdrop(ph.poster) {
        Column(
            Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 48.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(Modifier.height(24.dp))
            BigAvatar(ph.from)
            Spacer(Modifier.height(16.dp))
            Text("@${ph.from}", color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(4.dp))
            Text("wants to watch together", color = Color.White.copy(0.7f), fontSize = 15.sp)
            Spacer(Modifier.height(28.dp))
            VideoCard(ph.title, ph.poster, ph.youtube)
            Spacer(Modifier.weight(1f))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                RingButton(AppIcons.Close, "Decline", Red) { WatchManager.decline(ph.id) }
                RingButton(AppIcons.PlayArrow, "Join", Green, beckon = true) {
                    if (context.hasMic()) WatchManager.accept(ph.id, true)
                    else micAsk.launch(Manifest.permission.RECORD_AUDIO)
                }
            }
        }
    }
}

// ═══ Watching ═══════════════════════════════════════════════════════════════

@Composable
private fun WatchScreen(user: UserInfo, masterBackdrop: GlassBackdrop) {
    val context = LocalContext.current
    val live = WatchManager.live.collectAsState().value ?: return
    val player = WatchManager.player.collectAsState().value
    val me = user.username.lowercase()
    val isHost = live.host == me

    // The player is created here (it needs a window) and handed to the manager,
    // which owns it for the life of the session.
    LaunchedEffect(live.media.src) {
        if (WatchManager.player.value == null) WatchManager.attachPlayer(createWatchPlayer(context, live.media))
    }

    val st = player?.state?.collectAsState()?.value ?: PlayerState()
    var controls by remember { mutableStateOf(true) }
    var scrubbing by remember { mutableStateOf(false) }
    var showDms by remember { mutableStateOf(false) }
    var showInvite by remember { mutableStateOf(false) }
    var confirmLeave by remember { mutableStateOf(false) }
    var lastTouch by remember { mutableStateOf(System.currentTimeMillis()) }
    fun touched() { lastTouch = System.currentTimeMillis(); controls = true }

    // Controls fade out while playing; they stay while paused or scrubbing.
    LaunchedEffect(lastTouch, st.playing, scrubbing) {
        if (st.playing && !scrubbing) { delay(3500); controls = false }
    }

    BackHandler {
        when {
            showDms -> showDms = false
            showInvite -> showInvite = false
            else -> confirmLeave = true
        }
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        // ── The picture ────────────────────────────────────────────────────
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            player?.Render(Modifier.fillMaxHeight().aspectRatio(st.aspect.coerceIn(0.4f, 3f), matchHeightConstraintsFirst = true))
        }
        // YouTube draws suggestions over a paused or finished video; our own
        // poster covers the frame before it starts and after it ends.
        if (live.media.isYouTube && (!st.ready || st.ended) && live.media.poster != null) {
            AsyncImage(model = live.media.poster, contentDescription = null, contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize().background(Color.Black))
        }
        if ((st.buffering || !st.ready) && st.error == null) {
            CircularProgressIndicator(color = Color.White, strokeWidth = 2.5.dp, modifier = Modifier.size(36.dp).align(Alignment.Center))
        }
        st.error?.let { err ->
            Text(err, color = Color.White, fontSize = 15.sp, textAlign = TextAlign.Center,
                modifier = Modifier.align(Alignment.Center).padding(32.dp).clip(RoundedCornerShape(14.dp))
                    .background(GlassStrong).padding(horizontal = 18.dp, vertical = 14.dp))
        }

        // ── Gestures: tap toggles controls, double-tap a side skips ────────
        Box(
            Modifier.fillMaxSize().pointerInput(isHost) {
                detectTapGestures(
                    onTap = { if (controls && st.playing) controls = false else touched() },
                    onDoubleTap = { o ->
                        touched()
                        WatchManager.skip(if (o.x < size.width / 2f) -WatchManager.SKIP else WatchManager.SKIP)
                    },
                )
            }
        )

        // ── Controls ───────────────────────────────────────────────────────
        AnimatedVisibility(controls || !st.playing || scrubbing, enter = fadeIn(tween(160)), exit = fadeOut(tween(260))) {
            ControlsLayer(
                title = live.media.title,
                isHost = isHost,
                st = st,
                onClose = { confirmLeave = true },
                onTouched = { touched() },
                onScrubbing = { scrubbing = it },
            )
        }

        // ── The participant rail ───────────────────────────────────────────
        ParticipantRail(
            me = me,
            live = live,
            onDms = { showDms = true },
            onInvite = { showInvite = true },
            modifier = Modifier.align(Alignment.CenterEnd).padding(end = 10.dp),
        )

        // ── "Host paused" ──────────────────────────────────────────────────
        PillLayer(Modifier.align(Alignment.TopCenter).padding(top = 14.dp))

        // ── Direct messages ────────────────────────────────────────────────
        AnimatedVisibility(
            showDms,
            enter = slideInHorizontally { it } + fadeIn(),
            exit = slideOutHorizontally { it } + fadeOut(),
            modifier = Modifier.align(Alignment.CenterEnd),
        ) {
            WatchDmPanel(user = user, masterBackdrop = masterBackdrop, onClose = { showDms = false })
        }

        // ── Inviting more people (host) ────────────────────────────────────
        AnimatedVisibility(
            showInvite,
            enter = slideInHorizontally { it } + fadeIn(),
            exit = slideOutHorizontally { it } + fadeOut(),
            modifier = Modifier.align(Alignment.CenterEnd),
        ) {
            WatchInvitePanel(user = user, live = live, onClose = { showInvite = false })
        }

        if (confirmLeave) {
            LeaveDialog(isHost = isHost, onDismiss = { confirmLeave = false })
        }
    }
}

// ─── Controls ───────────────────────────────────────────────────────────────

@Composable
private fun ControlsLayer(
    title: String,
    isHost: Boolean,
    st: PlayerState,
    onClose: () -> Unit,
    onTouched: () -> Unit,
    onScrubbing: (Boolean) -> Unit,
) {
    val mode by WatchManager.mode.collectAsState()
    val live by WatchManager.live.collectAsState()
    Box(Modifier.fillMaxSize()) {
        // Scrims: legibility, and they cover YouTube's title bar and its
        // "more videos" shelf whenever our controls are up.
        Box(Modifier.fillMaxWidth().height(96.dp).align(Alignment.TopCenter)
            .background(Brush.verticalGradient(listOf(Color(0xCC000000), Color.Transparent))))
        Box(Modifier.fillMaxWidth().height(120.dp).align(Alignment.BottomCenter)
            .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xE6000000)))))

        // Top: close + title.
        Row(
            Modifier.align(Alignment.TopStart).padding(start = 18.dp, top = 14.dp, end = 90.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ChromeButton(AppIcons.Close, "Leave", 36.dp, onClose)
            Spacer(Modifier.width(12.dp))
            Column {
                Text(title, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    if (isHost) "You’re the host — your controls play for everyone"
                    else if (mode == WatchSync.Mode.INDEPENDENT) "Watching on your own · tap Sync to rejoin the host"
                    else "In sync with @${live?.host.orEmpty()}",
                    color = Color.White.copy(0.65f), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
        }

        // Centre: −10 · play/pause · +10.
        Row(
            Modifier.align(Alignment.Center),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(36.dp),
        ) {
            SkipButton(forward = false) { onTouched(); WatchManager.skip(-WatchManager.SKIP) }
            Box(
                Modifier.size(68.dp).clip(CircleShape).background(Glass).border(1.dp, Hairline, CircleShape)
                    .clickable { onTouched(); WatchManager.togglePlay() },
                contentAlignment = Alignment.Center,
            ) {
                Icon(if (st.playing) AppIcons.Pause else AppIcons.PlayArrow, if (st.playing) "Pause" else "Play",
                    tint = Color.White, modifier = Modifier.size(30.dp))
            }
            SkipButton(forward = true) { onTouched(); WatchManager.skip(WatchManager.SKIP) }
        }

        // Bottom: the scrubber, with the host riding along it.
        WatchScrubber(
            st = st,
            isHost = isHost,
            onTouched = onTouched,
            onScrubbing = onScrubbing,
            modifier = Modifier.align(Alignment.BottomCenter).padding(start = 22.dp, end = 86.dp, bottom = 14.dp),
        )
    }
}

@Composable
private fun ChromeButton(icon: ImageVector, label: String, size: androidx.compose.ui.unit.Dp, onClick: () -> Unit) {
    Box(
        Modifier.size(size).clip(CircleShape).background(Glass).border(1.dp, Hairline, CircleShape).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, label, tint = Color.White, modifier = Modifier.size(size * 0.45f)) }
}

@Composable
private fun SkipButton(forward: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.size(52.dp).clip(CircleShape).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(if (forward) SFIcons.ArrowClockwise else SFIcons.ArrowCounterclockwise,
            if (forward) "Forward 10 seconds" else "Back 10 seconds",
            tint = Color.White, modifier = Modifier.size(38.dp))
        Text("10", color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold, modifier = Modifier.offset(y = 1.dp))
    }
}

// ─── The scrubber and the "sync with host" marker ───────────────────────────

/**
 * The track. For a guest, a marker rides it at the HOST's position — the
 * scrollbar's endpoint moving with the host, exactly as specified. Tapping it
 * snaps you onto the host's frame. In sync, it shrinks to a dot under your
 * own thumb; drift away and it grows into a "Sync" button.
 */
@Composable
private fun WatchScrubber(
    st: PlayerState,
    isHost: Boolean,
    onTouched: () -> Unit,
    onScrubbing: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val live by WatchManager.live.collectAsState()
    val mode by WatchManager.mode.collectAsState()
    val dur = (st.durationSec.takeIf { it > 0 } ?: live?.media?.duration ?: 0.0)
    var dragging by remember { mutableStateOf(false) }
    var dragPos by remember { mutableDoubleStateOf(0.0) }
    // The host marker must move every frame-ish, not only when a tick lands.
    var hostPos by remember { mutableDoubleStateOf(WatchManager.hostPosition()) }
    LaunchedEffect(isHost) { while (!isHost) { hostPos = WatchManager.hostPosition(); delay(250) } }

    val shown = if (dragging) dragPos else st.positionSec
    val inSync = !isHost && mode == WatchSync.Mode.FOLLOWING &&
        WatchSync.inSync(st.positionSec, hostPos, live?.media?.isYouTube == true)

    Column(modifier.fillMaxWidth()) {
        BoxWithConstraints(Modifier.fillMaxWidth().height(44.dp)) {
            val density = LocalDensity.current
            val widthPx = with(density) { maxWidth.toPx() }
            fun posAt(x: Float) = if (dur > 0) (x / widthPx).coerceIn(0f, 1f) * dur else 0.0

            // Track + touch.
            Canvas(
                Modifier.fillMaxSize()
                    .pointerInput(dur) {
                        detectTapGestures { o -> onTouched(); if (dur > 0) WatchManager.seekTo(posAt(o.x)) }
                    }
                    .pointerInput(dur) {
                        detectHorizontalDragGestures(
                            onDragStart = { o -> dragging = true; onScrubbing(true); dragPos = posAt(o.x); onTouched() },
                            onDragEnd = { dragging = false; onScrubbing(false); if (dur > 0) WatchManager.seekTo(dragPos) },
                            onDragCancel = { dragging = false; onScrubbing(false) },
                            onHorizontalDrag = { c, _ -> dragPos = posAt(c.position.x); onTouched() },
                        )
                    }
            ) {
                val y = size.height / 2f
                val h = if (dragging) 6.dp.toPx() else 4.dp.toPx()
                val r = CornerRadius(h / 2, h / 2)
                drawRoundRect(Color.White.copy(0.28f), Offset(0f, y - h / 2), Size(size.width, h), r)
                val frac = if (dur > 0) (shown / dur).toFloat().coerceIn(0f, 1f) else 0f
                drawRoundRect(Color.White, Offset(0f, y - h / 2), Size(size.width * frac, h), r)
                drawCircle(Color.White, radius = if (dragging) 9.dp.toPx() else 7.dp.toPx(), center = Offset(size.width * frac, y))
            }

            // The host, riding the track.
            if (!isHost && dur > 0) {
                val frac = (hostPos / dur).toFloat().coerceIn(0f, 1f)
                val xPx = widthPx * frac
                val markerW = if (inSync) 10.dp else 58.dp
                val markerWPx = with(density) { markerW.toPx() }
                val left = (xPx - markerWPx / 2).coerceIn(0f, (widthPx - markerWPx).coerceAtLeast(0f))
                val alpha by animateFloatAsState(if (inSync) 0.9f else 1f, label = "marker")
                Box(
                    Modifier
                        .offset { IntOffset(left.roundToInt(), if (inSync) 17.dp.roundToPx() else 0) }
                        .size(width = markerW, height = if (inSync) 10.dp else 26.dp)
                        .clip(RoundedCornerShape(13.dp))
                        .background(Green.copy(alpha = alpha))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() }, indication = null,
                        ) { onTouched(); WatchManager.syncToHost() },
                    contentAlignment = Alignment.Center,
                ) {
                    if (!inSync) Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(SFIcons.ArrowClockwise, null, tint = Color.White, modifier = Modifier.size(12.dp))
                        Spacer(Modifier.width(3.dp))
                        Text("Sync", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth()) {
            Text("${formatClock(shown)} / ${formatClock(dur)}", color = Color.White.copy(0.8f), fontSize = 12.sp)
            Spacer(Modifier.weight(1f))
            if (!isHost && !inSync && dur > 0) {
                Text("Host at ${formatClock(hostPos)}", color = Green, fontSize = 12.sp, fontWeight = FontWeight.Medium)
            }
        }
    }
}

// ─── The participant rail ───────────────────────────────────────────────────

@Composable
internal fun ParticipantRail(
    me: String,
    live: WatchManager.Live,
    onDms: () -> Unit,
    onInvite: () -> Unit,
    modifier: Modifier = Modifier,
    /** The waiting room puts Leave / End at the foot of the rail. */
    onLeave: (() -> Unit)? = null,
) {
    val voice = WatchManager.voice
    val speaking = voice?.speaking?.collectAsState()?.value ?: emptySet()
    val micOn = voice?.micOn?.collectAsState()?.value ?: false
    val voiceUp = voice?.connected?.collectAsState()?.value ?: false
    val voiceFail = voice?.failure?.collectAsState()?.value
    val context = LocalContext.current
    val micAsk = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) WatchManager.micPermissionGranted()
        else Toast.makeText(context, "Allow the microphone to talk while you watch", Toast.LENGTH_SHORT).show()
    }
    val isHost = live.host == me
    var menuFor by remember { mutableStateOf<String?>(null) }

    Column(
        modifier
            .width(52.dp)
            .clip(RoundedCornerShape(26.dp))
            .background(Glass)
            .border(1.dp, Hairline, RoundedCornerShape(26.dp))
            .padding(vertical = 10.dp)
            .verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // Messages — on top of the participants, as asked.
        RailIcon(AppIcons.ChatsTab, "Messages", onDms)
        Box(Modifier.width(24.dp).height(1.dp).background(Hairline))

        // Host first, then everyone else in the order they joined.
        val ordered = live.members.sortedBy { if (it.isHost) 0 else 1 }
        for (m in ordered) {
            Box {
                RailAvatar(
                    user = m.user,
                    speaking = m.user in speaking,
                    online = m.online,
                    host = m.isHost,
                    muted = m.hostMuted || (m.user == me && !micOn),
                    onClick = { menuFor = m.user },
                )
                if (menuFor == m.user) {
                    MemberMenu(
                        member = m, me = me, iAmHost = isHost, micOn = micOn,
                        onDismiss = { menuFor = null },
                        onMicToggle = {
                            if (!micOn && !context.hasMic()) micAsk.launch(Manifest.permission.RECORD_AUDIO)
                            else WatchManager.setMic(!micOn)
                        },
                    )
                }
            }
        }
        // Still ringing: shown faintly so the host sees who is on the way.
        for (inv in live.invites.filter { it.state == "ringing" && live.members.none { m -> m.user == it.user } }) {
            Box(Modifier.size(34.dp), contentAlignment = Alignment.Center) {
                LiquidAvatar(name = inv.user, avatarUrl = ProfileCache.avatar(inv.user), fontSize = 13.sp,
                    modifier = Modifier.size(34.dp).clip(CircleShape))
                Box(Modifier.size(34.dp).clip(CircleShape).background(Color(0x99000000)))
                CircularProgressIndicator(color = Color.White, strokeWidth = 1.5.dp, modifier = Modifier.size(16.dp))
            }
        }

        if (isHost) RailIcon(AppIcons.PersonAdd, "Invite", onInvite)
        Box(Modifier.width(24.dp).height(1.dp).background(Hairline))

        // Your microphone.
        Box(
            Modifier.size(36.dp).clip(CircleShape)
                .background(if (micOn) Color.White.copy(0.14f) else Red.copy(0.85f))
                .clickable {
                    if (!micOn && !context.hasMic()) micAsk.launch(Manifest.permission.RECORD_AUDIO)
                    else WatchManager.setMic(!micOn)
                },
            contentAlignment = Alignment.Center,
        ) {
            Icon(if (micOn) AppIcons.Mic else AppIcons.MicOff, if (micOn) "Mute" else "Unmute",
                tint = Color.White, modifier = Modifier.size(17.dp))
        }
        if (!voiceUp && voiceFail != null) {
            Text("No\nvoice", color = Color.White.copy(0.6f), fontSize = 9.sp, textAlign = TextAlign.Center, lineHeight = 10.sp)
        }
        if (onLeave != null) {
            Box(
                Modifier.size(36.dp).clip(CircleShape).background(Red).clickable(onClick = onLeave),
                contentAlignment = Alignment.Center,
            ) { Icon(AppIcons.CallEnd, if (isHost) "End WatchTogether" else "Leave WatchTogether", tint = Color.White, modifier = Modifier.size(17.dp)) }
        }
    }
}

@Composable
private fun RailIcon(icon: ImageVector, label: String, onClick: () -> Unit) {
    Box(Modifier.size(36.dp).clip(CircleShape).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
        Icon(icon, label, tint = Color.White, modifier = Modifier.size(19.dp))
    }
}

@Composable
private fun RailAvatar(user: String, speaking: Boolean, online: Boolean, host: Boolean, muted: Boolean, onClick: () -> Unit) {
    val ring by animateFloatAsState(if (speaking) 1f else 0f, tween(if (speaking) 120 else 280), label = "speaking")
    Box(Modifier.size(38.dp).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
        LiquidAvatar(name = user, avatarUrl = ProfileCache.avatar(user), fontSize = 14.sp,
            modifier = Modifier.size(34.dp).clip(CircleShape))
        if (!online) Box(Modifier.size(34.dp).clip(CircleShape).background(Color(0xAA000000)))
        // Talking: a green ring, exactly flush with the avatar.
        Box(Modifier.size(38.dp).border(2.5.dp, Green.copy(alpha = ring), CircleShape))
        if (host) Box(
            Modifier.align(Alignment.TopEnd).size(11.dp).clip(CircleShape).background(Color(0xFFFFCC00))
                .border(1.5.dp, Color.Black, CircleShape)
        )
        if (muted) Box(
            Modifier.align(Alignment.BottomEnd).size(15.dp).clip(CircleShape).background(Red)
                .border(1.5.dp, Color.Black, CircleShape),
            contentAlignment = Alignment.Center,
        ) { Icon(AppIcons.MicOff, "Muted", tint = Color.White, modifier = Modifier.size(8.dp)) }
    }
}

/** The tiny dropdown under a participant: just the actions that make sense for you. */
@Composable
private fun MemberMenu(
    member: WatchMember, me: String, iAmHost: Boolean, micOn: Boolean,
    onDismiss: () -> Unit, onMicToggle: () -> Unit,
) {
    Popup(
        alignment = Alignment.TopEnd,
        offset = IntOffset(with(LocalDensity.current) { -46.dp.roundToPx() }, 0),
        onDismissRequest = onDismiss,
        properties = PopupProperties(focusable = true),
    ) {
        Column(
            Modifier
                .widthIn(min = 150.dp, max = 200.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(GlassStrong)
                .border(1.dp, Hairline, RoundedCornerShape(14.dp))
                .padding(vertical = 6.dp)
        ) {
            Row(Modifier.padding(horizontal = 14.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("@${member.user}", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                if (member.isHost) {
                    Spacer(Modifier.width(6.dp))
                    Text("HOST", color = Color(0xFFFFCC00), fontSize = 9.sp, fontWeight = FontWeight.Bold)
                }
            }
            Box(Modifier.fillMaxWidth().height(1.dp).background(Hairline))
            when {
                member.user == me -> MenuItem(if (micOn) "Mute my mic" else "Unmute my mic") { onMicToggle(); onDismiss() }
                iAmHost -> {
                    MenuItem(if (member.hostMuted) "Unmute" else "Mute") {
                        WatchManager.hostMute(member.user, !member.hostMuted); onDismiss()
                    }
                    MenuItem("Remove", danger = true) { WatchManager.kick(member.user); onDismiss() }
                }
                else -> Text(
                    if (member.isHost) "Controls the video for everyone" else "Watching with you",
                    color = Color.White.copy(0.6f), fontSize = 12.sp,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                )
            }
        }
    }
}

@Composable
private fun MenuItem(label: String, danger: Boolean = false, onClick: () -> Unit) {
    Text(
        label, color = if (danger) Red else Color.White, fontSize = 14.sp,
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 10.dp),
    )
}

// ─── The pill ───────────────────────────────────────────────────────────────

@Composable
private fun PillLayer(modifier: Modifier) {
    val pill by WatchManager.pill.collectAsState()
    var visible by remember { mutableStateOf<WatchManager.Pill?>(null) }
    LaunchedEffect(pill?.seq) {
        val p = pill ?: return@LaunchedEffect
        visible = p
        delay(2200)
        if (visible?.seq == p.seq) visible = null
    }
    AnimatedVisibility(
        visible != null, modifier = modifier,
        enter = slideInVertically { -it } + fadeIn(tween(160)),
        exit = slideOutVertically { -it } + fadeOut(tween(240)),
    ) {
        Text(
            visible?.text.orEmpty(), color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium,
            modifier = Modifier.clip(RoundedCornerShape(20.dp)).background(GlassStrong)
                .border(1.dp, Hairline, RoundedCornerShape(20.dp)).padding(horizontal = 14.dp, vertical = 7.dp),
        )
    }
}

// ─── Leaving ────────────────────────────────────────────────────────────────

@Composable
private fun LeaveDialog(isHost: Boolean, onDismiss: () -> Unit) {
    Box(
        Modifier.fillMaxSize().background(Color(0x99000000)).pointerInput(Unit) { detectTapGestures { onDismiss() } },
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier.widthIn(max = 340.dp).clip(RoundedCornerShape(20.dp)).background(GlassStrong)
                .border(1.dp, Hairline, RoundedCornerShape(20.dp)).pointerInput(Unit) { detectTapGestures { } }
                .padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(if (isHost) "End WatchTogether?" else "Leave WatchTogether?", color = Color.White,
                fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(6.dp))
            Text(
                if (isHost) "You’re the host — ending it stops the video and voice for everyone."
                else "The others keep watching. You can rejoin if the host invites you again.",
                color = Color.White.copy(0.7f), fontSize = 13.sp, textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(18.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                DialogButton("Cancel", Color.White.copy(0.14f), Modifier.weight(1f), onDismiss)
                DialogButton(if (isHost) "End for all" else "Leave", Red, Modifier.weight(1f)) {
                    onDismiss()
                    if (isHost) WatchManager.endForEveryone() else WatchManager.leave()
                }
            }
        }
    }
}

@Composable
private fun DialogButton(label: String, bg: Color, modifier: Modifier, onClick: () -> Unit) {
    Box(
        modifier.height(44.dp).clip(RoundedCornerShape(12.dp)).background(bg).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Text(label, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold) }
}
