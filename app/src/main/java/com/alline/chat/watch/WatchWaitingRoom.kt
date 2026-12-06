package com.alline.chat.watch

import android.Manifest
import android.content.pm.PackageManager
import android.media.MediaPlayer
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.alline.chat.AppIcons
import com.alline.chat.ChatDoodleBackground
import com.alline.chat.NetworkModule
import com.alline.chat.R
import com.alline.chat.SFIcons
import com.alline.chat.UserInfo
import com.alline.liquidglass.GlassBackdrop
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Loudest the waiting room's ambient sound gets: a backdrop, never the point. */
private const val AMBIENT_VOLUME = 0.32f
private val PanelBg = Color(0xFF1C1C1E).copy(alpha = 0.78f)
private val Ink = Color.White
private val Sub = Color.White.copy(alpha = 0.55f)
private val Go = Color(0xFF34C759)

/**
 * The waiting room: the host while the friend is rung, and then EVERYONE who
 * has joined, until the host starts the video.
 *
 * Always the dark doodle wallpaper whatever the app's theme, a soft ambient
 * loop, who is here (and who is still being rung), what plays first, and on the
 * right the queue — added by the host from a YouTube link, a video on this
 * phone (uploaded so everyone can play it) or Clips. Voice is live: people can
 * talk while they wait. The host's one primary button starts the video.
 */
@Composable
internal fun WaitingRoom(ph: WatchManager.Phase.Outgoing, user: UserInfo, masterBackdrop: GlassBackdrop) {
    BackHandler { WatchManager.cancelOutgoing() }
    Room(
        user = user, masterBackdrop = masterBackdrop,
        ringing = ph.peer, ringStatus = ph.status, ringFailed = ph.failed, media = ph.media,
        isHost = true, joined = false, onExit = { WatchManager.cancelOutgoing() },
        exitLabel = if (ph.failed) "Close" else "Cancel",
    )
}

/** Accepted, not started yet: everyone waits here together. */
@Composable
internal fun JoinedWaitingRoom(user: UserInfo, masterBackdrop: GlassBackdrop) {
    val me = user.username.lowercase()
    val live = WatchManager.live.collectAsState().value ?: return
    val isHost = live.host == me
    var confirmEnd by remember { mutableStateOf(false) }
    BackHandler { if (isHost) confirmEnd = true else WatchManager.leave() }
    Room(
        user = user, masterBackdrop = masterBackdrop,
        ringing = live.invites.firstOrNull { it.state == "ringing" }?.user, ringStatus = "Ringing…", ringFailed = false,
        media = live.media, isHost = isHost, joined = true,
        onExit = { if (isHost) confirmEnd = true else WatchManager.leave() },
        exitLabel = if (isHost) "End" else "Leave",
    )
    if (confirmEnd) EndDialog(onCancel = { confirmEnd = false }, onEnd = { confirmEnd = false; WatchManager.endForEveryone() })
}

@Composable
private fun Room(
    user: UserInfo, masterBackdrop: GlassBackdrop,
    ringing: String?, ringStatus: String, ringFailed: Boolean, media: WatchMedia,
    isHost: Boolean, joined: Boolean, onExit: () -> Unit, exitLabel: String,
) {
    var showDms by remember { mutableStateOf(false) }
    var showInvite by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val live = WatchManager.live.collectAsState().value
    val me = WatchManager.me()
    val voice = WatchManager.voice
    val speaking = voice?.speaking?.collectAsState()?.value ?: emptySet()
    val micOn = voice?.micOn?.collectAsState()?.value ?: false
    var dots by remember { mutableStateOf(0) }
    LaunchedEffect(ringFailed) { while (!ringFailed) { delay(450); dots = (dots + 1) % 4 } }
    var starting by remember { mutableStateOf(false) }
    val micAsk = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) WatchManager.micPermissionGranted()
    }

    // The ambient loop belongs to the room, not to one screen of it: moving
    // from "ringing" to "joined" must not restart it.
    DisposableEffect(Unit) {
        WaitingAmbient.start(context)
        onDispose { WaitingAmbient.stop() }
    }

    val here = live?.members.orEmpty().filter { it.online }.map { it.user }
    val guestsHere = here.filter { it != live?.host }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        ChatDoodleBackground(forceDark = true)
        Box(
            Modifier.matchParentSize().background(
                Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.1f), Color.Black.copy(alpha = 0.5f)))
            )
        )
        BoxWithConstraints(Modifier.fillMaxSize().systemBarsPadding().padding(16.dp)) {
            val panelWidth = if (maxWidth > 600.dp) 340.dp else maxWidth * 0.46f
            Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                // The WatchTogether sidebar: messages, who's here, invite, mic, leave.
                if (live != null) {
                    ParticipantRail(
                        me = me, live = live,
                        onDms = { showDms = true }, onInvite = { showInvite = true },
                        modifier = Modifier.align(Alignment.CenterVertically),
                        onLeave = onExit,
                    )
                }
                Column(
                    Modifier.weight(1f).fillMaxHeight(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text("WAITING ROOM", color = Sub, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.5.sp)
                    Spacer(Modifier.weight(1f))
                    if (!joined || guestsHere.isEmpty()) {
                        // Nobody here yet: who we're ringing, breathing.
                        val who = ringing ?: live?.host ?: me
                        Breathing { BigAvatar(who) }
                        Spacer(Modifier.height(14.dp))
                        Text("Waiting for", color = Sub, fontSize = 14.sp)
                        Text("@$who", color = Ink, fontSize = 24.sp, fontWeight = FontWeight.SemiBold,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Spacer(Modifier.height(4.dp))
                        val status = if (ringFailed) ringStatus else ringStatus.trimEnd('…') + ".".repeat(dots)
                        Text(status, color = if (ringFailed) Red.copy(0.95f) else Sub, fontSize = 14.sp, textAlign = TextAlign.Center)
                    } else {
                        // Who's here: one face each, ringed while they talk (also in the sidebar).
                        Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.Top) {
                            here.take(6).forEach { u -> Person(u, u == me, u == live?.host, u in speaking) }
                            ringing?.let { Person(it, false, false, false, ringingNow = true) }
                        }
                        Spacer(Modifier.height(14.dp))
                        Text(
                            if (isHost) "Everyone’s here when you are" else "Waiting for @${live?.host} to start",
                            color = Sub, fontSize = 14.sp, textAlign = TextAlign.Center,
                        )
                    }
                    Spacer(Modifier.height(18.dp))
                    Text("Up first", color = Sub, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(6.dp))
                    VideoCard(media.title, media.poster, media.isYouTube)
                    Spacer(Modifier.weight(1f))
                    if (isHost && joined) {
                        Box(
                            Modifier.fillMaxWidth().widthIn(max = 360.dp).height(54.dp).clip(RoundedCornerShape(27.dp))
                                .background(if (starting) Go.copy(alpha = 0.6f) else Go)
                                .clickable(enabled = !starting) { starting = true; WatchManager.startWatching { starting = false } },
                            contentAlignment = Alignment.Center,
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(SFIcons.PlayFill, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(10.dp))
                                Text(if (starting) "Starting…" else "Start WatchTogether", color = Color.White,
                                    fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                        Spacer(Modifier.height(14.dp))
                    }
                    // Before the session exists there is no sidebar yet: keep a way out here.
                    if (live == null) RoomButton(AppIcons.Close, exitLabel, Red, Color.White, onExit)
                }
                QueuePanel(Modifier.width(panelWidth).fillMaxHeight(), live?.queue.orEmpty(), enabled = live != null, canEdit = isHost)
            }
        }
        // The sidebar's panels, the same ones as during the video.
        androidx.compose.animation.AnimatedVisibility(
            showDms,
            enter = androidx.compose.animation.slideInHorizontally { it } + androidx.compose.animation.fadeIn(),
            exit = androidx.compose.animation.slideOutHorizontally { it } + androidx.compose.animation.fadeOut(),
            modifier = Modifier.align(Alignment.CenterEnd),
        ) { WatchDmPanel(user = user, masterBackdrop = masterBackdrop, onClose = { showDms = false }) }
        if (live != null) androidx.compose.animation.AnimatedVisibility(
            showInvite,
            enter = androidx.compose.animation.slideInHorizontally { it } + androidx.compose.animation.fadeIn(),
            exit = androidx.compose.animation.slideOutHorizontally { it } + androidx.compose.animation.fadeOut(),
            modifier = Modifier.align(Alignment.CenterEnd),
        ) { WatchInvitePanel(user = user, live = live, onClose = { showInvite = false }) }
    }
}

@Composable
private fun Person(user: String, isMe: Boolean, isHost: Boolean, talking: Boolean, ringingNow: Boolean = false) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.width(72.dp)) {
        Box(
            Modifier.size(64.dp).clip(CircleShape)
                .then(if (talking) Modifier.border(3.dp, Go, CircleShape) else Modifier)
                .padding(if (talking) 4.dp else 0.dp),
        ) {
            com.alline.chat.LiquidAvatar(name = user, avatarUrl = com.alline.chat.ProfileCache.avatar(user),
                modifier = Modifier.fillMaxSize(), fontSize = 24.sp)
            if (ringingNow) Box(Modifier.matchParentSize().clip(CircleShape).background(Color.Black.copy(alpha = 0.45f)))
        }
        Spacer(Modifier.height(6.dp))
        Text(if (isMe) "You" else "@$user", color = Ink, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(if (ringingNow) "Ringing…" else if (isHost) "Host" else "Joined", color = Sub, fontSize = 11.sp)
    }
}

@Composable
private fun RoomButton(icon: ImageVector, label: String, background: Color, tint: Color, onClick: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(56.dp).clip(CircleShape).background(background).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = label, tint = tint, modifier = Modifier.size(22.dp))
        }
        Spacer(Modifier.height(6.dp))
        Text(label, color = Color.White.copy(alpha = 0.75f), fontSize = 12.sp)
    }
}

@Composable
private fun EndDialog(onCancel: () -> Unit, onEnd: () -> Unit) {
    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.55f)).clickable(onClick = onCancel), contentAlignment = Alignment.Center) {
        Column(
            Modifier.padding(32.dp).clip(RoundedCornerShape(24.dp)).background(Color(0xFF1C1C21)).padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text("End WatchTogether?", color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(6.dp))
            Text("It ends for everyone in the waiting room.", color = Sub, fontSize = 14.sp, textAlign = TextAlign.Center)
            Spacer(Modifier.height(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Cancel", color = Color.White, fontSize = 15.sp,
                    modifier = Modifier.clip(RoundedCornerShape(14.dp)).background(Color.White.copy(alpha = 0.12f))
                        .clickable(onClick = onCancel).padding(horizontal = 20.dp, vertical = 10.dp))
                Text("End", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.clip(RoundedCornerShape(14.dp)).background(Red)
                        .clickable(onClick = onEnd).padding(horizontal = 24.dp, vertical = 10.dp))
            }
        }
    }
}

/**
 * The ambient loop, shared by every screen of the waiting room. A stop is
 * delayed a moment and cancelled by the next start, so moving between them
 * (ringing → joined) never restarts or cuts the sound.
 */
private object WaitingAmbient {
    private var mp: MediaPlayer? = null
    private val handler = android.os.Handler(android.os.Looper.getMainLooper())
    private val release = Runnable {
        runCatching { mp?.stop() }; runCatching { mp?.release() }; mp = null
    }
    private var fade: Runnable? = null

    fun start(context: android.content.Context) {
        handler.removeCallbacks(release)
        if (mp != null) return
        mp = runCatching {
            MediaPlayer.create(context.applicationContext, R.raw.watch_waiting_ambient)?.apply {
                isLooping = true; setVolume(0f, 0f); start()
            }
        }.getOrNull()
        var v = 0f
        val step = object : Runnable {
            override fun run() {
                val p = mp ?: return
                v = (v + 0.015f).coerceAtMost(AMBIENT_VOLUME)
                runCatching { p.setVolume(v, v) }
                if (v < AMBIENT_VOLUME) handler.postDelayed(this, 60)
            }
        }
        fade = step
        handler.post(step)
    }

    fun stop() {
        fade?.let { handler.removeCallbacks(it) }
        handler.postDelayed(release, 400)
    }
}

/** A slow breath on the avatar while we wait (Android's animator scale setting applies). */
@Composable
private fun Breathing(content: @Composable () -> Unit) {
    val t = rememberInfiniteTransition(label = "waiting")
    val s by t.animateFloat(1f, 1.05f, infiniteRepeatable(tween(2400), RepeatMode.Reverse), label = "breath")
    Box(Modifier.scale(s)) { content() }
}

@Composable
private fun QueuePanel(modifier: Modifier, queue: List<WatchMedia>, enabled: Boolean, canEdit: Boolean = true) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var adding by remember { mutableStateOf<String?>(null) }   // "link" | "clips"
    var busy by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }

    fun add(media: WatchMedia) {
        error = null
        WatchManager.queueAdd(media) { err -> error = err }
    }
    fun resolve(url: String) {
        if (url.isBlank()) return
        busy = "Checking the link…"; error = null
        scope.launch {
            val r = withContext(Dispatchers.IO) { NetworkModule.watchResolve(url.trim()) }
            busy = null
            when {
                r == null -> error = "Couldn’t reach Alline — check your connection"
                !r.optBoolean("ok") -> error = r.optString("reason").ifBlank { "That link can’t be played" }
                else -> WatchMedia.from(r.optJSONObject("media"))?.let { add(it); adding = null }
                    ?: run { error = "That link can’t be played" }
            }
        }
    }
    val pickFile = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        busy = "Uploading your video…"; error = null
        scope.launch {
            val (name, url) = withContext(Dispatchers.IO) {
                val cr = context.contentResolver
                val title = runCatching {
                    cr.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                        if (c.moveToFirst()) c.getString(0) else null
                    }
                }.getOrNull()?.substringBeforeLast('.')?.ifBlank { null } ?: "Video"
                val mime = cr.getType(uri) ?: "video/mp4"
                val bytes = runCatching { cr.openInputStream(uri)?.use { it.readBytes() } }.getOrNull()
                title to (if (bytes == null || bytes.size > NetworkModule.MAX_UPLOAD_BYTES) null
                    else NetworkModule.uploadWatchVideo(bytes, mime))
            }
            busy = null
            if (url == null) error = "That video couldn’t be uploaded (100 MB at most)"
            else add(WatchMedia(type = "native", src = url, title = name))
        }
    }

    Column(
        modifier
            .clip(RoundedCornerShape(24.dp))
            .background(PanelBg)
            .border(1.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(24.dp))
            .padding(14.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Up next", color = Ink, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.weight(1f))
            if (queue.isNotEmpty()) Text("${queue.size}", color = Sub, fontSize = 14.sp)
        }
        Spacer(Modifier.height(10.dp))
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (queue.isEmpty()) {
                Text(if (canEdit) "Nothing queued yet. Add what you’ll watch after the first video." else "Nothing queued yet. The host picks what comes next.",
                    color = Sub, fontSize = 13.sp)
            }
            queue.forEachIndexed { i, m -> QueueRow(i, m, if (canEdit) ({ WatchManager.queueRemove(i) }) else null) }
            when (adding) {
                "link" -> LinkField(onSubmit = { resolve(it) }, onCancel = { adding = null })
                "clips" -> ClipsList(onPick = { resolve(it); adding = null }, onCancel = { adding = null })
            }
        }
        busy?.let {
            Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(14.dp), color = Ink, strokeWidth = 2.dp)
                Spacer(Modifier.width(8.dp))
                Text(it, color = Sub, fontSize = 12.sp)
            }
        }
        error?.let { Text(it, color = Red, fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp)) }
        if (canEdit) Spacer(Modifier.height(10.dp))
        if (canEdit) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SourceButton(SFIcons.Link, "Link", enabled && busy == null, Modifier.weight(1f)) { adding = if (adding == "link") null else "link" }
            SourceButton(SFIcons.FolderFill, "File", enabled && busy == null, Modifier.weight(1f)) { pickFile.launch("video/*") }
            SourceButton(SFIcons.Film, "Clips", enabled && busy == null, Modifier.weight(1f)) { adding = if (adding == "clips") null else "clips" }
        }
    }
}

@Composable
private fun QueueRow(index: Int, m: WatchMedia, onRemove: (() -> Unit)?) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Color.White.copy(alpha = 0.06f))
            .padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("${index + 1}", color = Sub, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.width(18.dp))
        Column(Modifier.weight(1f)) {
            Text(m.title, color = Ink, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(if (m.isYouTube) "YouTube" else "Video", color = Sub, fontSize = 11.sp)
        }
        if (onRemove != null) Box(
            Modifier.size(32.dp).clip(CircleShape).clickable(onClick = onRemove),
            contentAlignment = Alignment.Center,
        ) { Icon(SFIcons.Xmark, contentDescription = "Remove from queue", tint = Sub, modifier = Modifier.size(13.dp)) }
    }
}

@Composable
private fun SourceButton(icon: ImageVector, label: String, enabled: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Column(
        modifier.clip(RoundedCornerShape(14.dp)).background(Color.White.copy(alpha = if (enabled) 0.1f else 0.04f))
            .clickable(enabled = enabled, onClick = onClick).padding(vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(icon, contentDescription = null, tint = Ink.copy(alpha = if (enabled) 1f else 0.4f), modifier = Modifier.size(18.dp))
        Spacer(Modifier.height(4.dp))
        Text(label, color = Ink.copy(alpha = if (enabled) 0.9f else 0.4f), fontSize = 12.sp)
    }
}

@Composable
private fun LinkField(onSubmit: (String) -> Unit, onCancel: () -> Unit) {
    var text by remember { mutableStateOf("") }
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Color.White.copy(alpha = 0.1f))
            .padding(start = 12.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.weight(1f).padding(vertical = 12.dp)) {
            if (text.isEmpty()) Text("Paste a YouTube or video link", color = Sub, fontSize = 13.sp)
            BasicTextField(
                value = text, onValueChange = { text = it }, singleLine = true,
                textStyle = TextStyle(color = Ink, fontSize = 13.sp), cursorBrush = SolidColor(Ink),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                keyboardActions = KeyboardActions(onGo = { onSubmit(text) }),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        Text("Add", color = if (text.isBlank()) Sub else Ink, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
            modifier = Modifier.clip(RoundedCornerShape(10.dp)).clickable(enabled = text.isNotBlank()) { onSubmit(text) }
                .padding(horizontal = 10.dp, vertical = 8.dp))
        Box(Modifier.size(32.dp).clip(CircleShape).clickable(onClick = onCancel), contentAlignment = Alignment.Center) {
            Icon(SFIcons.Xmark, contentDescription = "Cancel", tint = Sub, modifier = Modifier.size(12.dp))
        }
    }
}

@Composable
private fun ClipsList(onPick: (String) -> Unit, onCancel: () -> Unit) {
    var clips by remember { mutableStateOf<List<Pair<String, String>>?>(null) }   // title to url
    LaunchedEffect(Unit) {
        val items = withContext(Dispatchers.IO) { NetworkModule.clipsFeed() }
        clips = buildList {
            if (items != null) for (i in 0 until items.length()) {
                val v = items.optJSONObject(i)?.optJSONObject("value") ?: continue
                val url = v.optString("url").takeIf { it.startsWith("http") } ?: continue
                add(v.optString("title").ifBlank { "Clip" } to url)
            }
        }
    }
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Color.White.copy(alpha = 0.06f)).padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("From Clips", color = Ink, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f).padding(start = 4.dp))
            Box(Modifier.size(28.dp).clip(CircleShape).clickable(onClick = onCancel), contentAlignment = Alignment.Center) {
                Icon(SFIcons.Xmark, contentDescription = "Close", tint = Sub, modifier = Modifier.size(12.dp))
            }
        }
        val list = clips
        when {
            list == null -> Text("Loading…", color = Sub, fontSize = 12.sp, modifier = Modifier.padding(4.dp))
            list.isEmpty() -> Text("No clips yet.", color = Sub, fontSize = 12.sp, modifier = Modifier.padding(4.dp))
            else -> list.take(30).forEach { (title, url) ->
                Text(title, color = Ink, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { onPick(url) }
                        .padding(horizontal = 6.dp, vertical = 8.dp))
            }
        }
    }
}
