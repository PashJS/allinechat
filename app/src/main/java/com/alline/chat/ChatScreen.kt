package com.alline.chat

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import android.content.Context
import androidx.compose.animation.*
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.awaitFirstDown
import kotlin.math.roundToInt
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.zIndex
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.paint
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.EmojiSupportMatch
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import androidx.compose.ui.unit.sp
import com.alline.liquidglass.GlassBackdrop
import com.alline.liquidglass.glassSource
import com.alline.liquidglass.rememberGlassBackdrop
import com.kyant.shapes.Capsule
import androidx.compose.ui.input.nestedscroll.nestedScroll
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import org.json.JSONObject
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.vectorResource
import com.alline.liquidglass.GlassStyles
import com.alline.liquidglass.components.GlassBackButton
import com.alline.liquidglass.components.GlassIconButton
import com.alline.liquidglass.LocalGlassContentColor
import com.alline.liquidglass.components.GlassButton
import com.alline.liquidglass.GlassShape
import com.alline.liquidglass.glass
import com.alline.liquidglass.rememberGlassState
import com.alline.liquidglass.GlassSurface
import com.alline.liquidglass.glassPressable
import com.alline.liquidglass.rememberGlassPress


/**
 * Per-sender typing state. While [transformingTo] is null we're in the
 * "they're typing right now" phase (animated dots). The moment their
 * message arrives, the receiver sets [transformingTo] to the message
 * text — the typing bubble morphs in place (dots → text, tail circles
 * fade out, pill resizes) and is removed once the animation lands.
 */
data class ChatTypingState(
    val text: String,
    val transformingTo: String? = null,
    // Set when the typing peer's stop_typing arrives and the bubble
    // should fade out. The parent leaves the entry in `typingUsers`
    // for ~250 ms after flipping this so the bubble's alpha animation
    // has time to play, then removes it.
    val isStopping: Boolean = false
)

/**
 * Wire call record → the model the bubble renders.
 *
 * A function rather than a copied block: this mapping existed in exactly one of
 * the three message loaders, so a call record (and a system notice beside it)
 * reloaded from history or from cache came back as a plain message and drew
 * itself as somebody's bubble.
 */
private fun CallEventDto?.toCallEvent(): CallEvent? = this?.let {
    CallEvent(
        outcome = when (it.outcome) {
            "declined" -> CallEvent.Outcome.DECLINED
            "ended" -> CallEvent.Outcome.ENDED
            else -> CallEvent.Outcome.NO_ANSWER
        },
        isVideo = it.video,
        durationSec = it.duration,
        caller = it.caller
    )
}

@Serializable
data class ChatMessage(
    val id: String,
    val sender: String,
    val text: String,
    val timestamp: String,
    val isFromMe: Boolean = false,
    val replyToId: String? = null,
    val replyToSender: String? = null,
    val replyToText: String? = null,
    val isEdited: Boolean = false,
    val isDeleted: Boolean = false,
    val readAt: String? = null,
    // ── Channel-post extras (only meaningful when the chat isChannel) ──
    val reactions: Map<String, List<String>> = emptyMap(),
    val poll: PollData? = null,
    val views: Int = 0,
    val commentCount: Int = 0,
    val commenters: List<String> = emptyList(),
    // Set by the SERVER on the system message written when a call ends.
    // Non-null means "render this as a call record, not a text bubble".
    val callEvent: CallEvent? = null,
    /**
     * Server-written notice rather than someone's message — currently only
     * "disappearing". Renders centred, and never as a bubble.
     */
    val system: String? = null,
    /** Sent phone-to-phone in offline mode; drawn in the offline bubble style. */
    val offline: Boolean = false,
    /** A bot message's buttons (see BotChat.kt). */
    val buttons: List<BotButtonDto> = emptyList()
)

/**
 * One tappable segment of the header's call capsule.
 *
 * Not a [com.alline.liquidglass.components.GlassIconButton]: that draws its own glass disc, and two of
 * them inside a shared capsule would stack material on material. This is the
 * glyph and the hit target only — the capsule behind it supplies the surface.
 */
@Composable
private fun HeaderPillAction(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    glyphSize: Dp,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .size(width = 44.dp, height = 42.dp)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            icon,
            contentDescription = label,
            tint = LocalGlassContentColor.current,
            modifier = Modifier.size(if (com.alline.liquidglass.GlassMaterial.flat) glyphSize * 1.18f else glyphSize)
        )
    }
}

/** A round liquid-glass icon button used by the channel subscriber bar. */
@Composable
private fun ChannelBarIconButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    contentDescription: String,
    backdrop: com.alline.liquidglass.GlassBackdrop,
    onClick: () -> Unit
) {
    GlassIconButton(
        onClick = onClick,
        backdrop = backdrop,
        icon = icon,
        contentDescription = contentDescription,
        size = 52.dp,
        iconSize = 20.dp
    )
}

/**
 * The fading delivery-status label under my last message. Owns its own 1s
 * tick (so it can cross the 3s "Queued" threshold and keep the read time
 * fresh) and a Crossfade for the smooth text-fade transition. Kept as its
 * own composable so only this tiny label recomposes each second, not the
 * whole bubble.
 */
@Composable
private fun MessageStatusLabel(msg: ChatMessage) {
    var nowMs by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(msg.id) {
        while (true) { delay(1000); nowMs = System.currentTimeMillis() }
    }
    val computed = deliveryStatusText(LocalContext.current, msg, nowMs)
    // Seed from null and only set the real value AFTER first composition, so
    // the label fades IN even on a brand-new row (a just-delivered message
    // arrives as a fresh row when its optimistic local copy is swapped out).
    // Keyed on the value, so it only re-fires when the text actually changes.
    var shown by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(computed) { shown = computed }
    Crossfade(
        targetState = shown,
        animationSpec = tween(durationMillis = 420, easing = FastOutSlowInEasing),
        label = "msgStatus"
    ) { txt ->
        if (txt != null) {
            Text(
                text = txt,
                color = Color.Black.copy(alpha = 0.55f),
                fontSize = 10.sp,
                fontWeight = FontWeight.SemiBold,
                // Extra bottom margin so a "Read" line under an earlier message
                // clears the next ("Delivered") bubble.
                modifier = Modifier.padding(top = 4.dp, end = 4.dp, bottom = 7.dp)
            )
        }
    }
}

/**
 * Delivery-status label shown under my last message. Returns null when
 * nothing should show (the first 3 seconds of a still-unacked send), so the
 * caller's Crossfade fades it away. States:
 *   • read by the peer  → "Read • <when>"
 *   • acked (real id)    → "Delivered"
 *   • pending ≥ 3s       → "Queued"
 *   • pending < 3s       → null
 */
private fun deliveryStatusText(context: Context, msg: ChatMessage, nowMs: Long): String? {
    val readAt = msg.readAt
    if (!readAt.isNullOrEmpty()) {
        val readMs = parseIsoMs(readAt)
        val whenRead = if (readMs != null) relativeReadTime(context, readMs, nowMs)
        else context.getString(R.string.chat_just_now)
        return context.getString(R.string.chat_read, whenRead)
    }
    if (!msg.id.startsWith("local-")) return context.getString(R.string.chat_delivered)
    val sentMs = parseIsoMs(msg.timestamp)
    if (sentMs != null && nowMs - sentMs >= 3000L) return context.getString(R.string.chat_queued)
    return null
}

/**
 * A timer notice as THIS reader should see it. The server writes one text for
 * both sides, led by the actor's profile name ("mia enabled disappearing…"):
 * the actor reads "You", the other side reads the name they saved.
 */
private fun systemNoticeText(msg: ChatMessage): String {
    if (msg.system != "disappearing") return msg.text
    val at = listOf(" enabled disappearing", " turned off disappearing")
        .map { msg.text.indexOf(it) }.filter { it > 0 }.minOrNull() ?: return msg.text
    val who = if (msg.isFromMe) "You" else ContactStore.displayName(msg.sender)
    return who + msg.text.substring(at)
}

/** "Just now" (<1 min) → "6:33 PM" (today) → "Sunday" (this week) → "Jun 12". */
private fun relativeReadTime(context: Context, timeMs: Long, nowMs: Long): String {
    if (nowMs - timeMs < 60_000L) return context.getString(R.string.chat_just_now)
    val cal = java.util.Calendar.getInstance()
    cal.timeInMillis = nowMs
    val nowYear = cal.get(java.util.Calendar.YEAR)
    val nowDoy = cal.get(java.util.Calendar.DAY_OF_YEAR)
    cal.timeInMillis = timeMs
    val sameDay = nowYear == cal.get(java.util.Calendar.YEAR) &&
        nowDoy == cal.get(java.util.Calendar.DAY_OF_YEAR)
    val pattern = when {
        sameDay -> "h:mm a" // the clock the day separators and the chat list use
        nowMs - timeMs < 7L * 24 * 60 * 60 * 1000 -> "EEEE"
        else -> "MMM d"
    }
    return java.text.SimpleDateFormat(pattern, java.util.Locale.getDefault())
        .format(java.util.Date(timeMs))
}

/** Parse the app's ISO-8601 UTC timestamp shape into epoch millis, or null. */
private fun parseIsoMs(iso: String): Long? = try {
    java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", java.util.Locale.US)
        .apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }
        .parse(iso)?.time
} catch (e: Exception) {
    null
}

/**
 * Full-width liquid-glass countdown banner shown under the chat header pill
 * for the group's next event. Self-ticks once a second; X dismisses it for
 * this visit.
 */
@Composable
private fun GroupEventBanner(
    title: String,
    targetMs: Long?,
    backdrop: GlassBackdrop,
    onClose: () -> Unit
) {
    var now by remember(targetMs) { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(targetMs) {
        while (true) { now = System.currentTimeMillis(); delay(1000) }
    }
    val diff = (targetMs ?: now) - now
    val totalSec = (if (diff > 0) diff else 0L) / 1000
    val cd = totalSec / 86400
    val ch = (totalSec % 86400) / 3600
    val cm = (totalSec % 3600) / 60
    val cs = totalSec % 60
    val countdown = "%d:%02d:%02d:%02d".format(cd, ch, cm, cs)

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 8.dp)
            .glass(backdrop, rememberGlassState(backdrop), GlassShape.rounded(30.dp))
            .clip(RoundedCornerShape(30.dp))
            .padding(horizontal = 16.dp, vertical = 11.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(Color(0xFFFF9F0A).copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(AppIcons.AutoAwesome, null, tint = Color(0xFFFF9F0A), modifier = Modifier.size(19.dp))
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    title,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.Black.copy(0.55f),
                    maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                )
                Text(
                    countdown,
                    fontSize = 21.sp,
                    fontWeight = FontWeight.Black,
                    color = AppTheme.accent,
                    letterSpacing = (-0.5).sp
                )
            }
            Spacer(Modifier.width(10.dp))
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.06f))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onClose
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(AppIcons.Close, contentDescription = "Dismiss", tint = Color.Black.copy(0.5f), modifier = Modifier.size(13.dp))
            }
        }
    }
}

/**
 * Download an image at `url` and write it into MediaStore so it shows up in
 * the system Photos / Gallery app. Returns true on success.
 *
 * Uses MediaStore.Images on the IO dispatcher — the network fetch and disk
 * write both block, so we never run this on the main thread. Auth header is
 * attached if the URL is on our own server.
 */
private suspend fun saveImageToGallery(
    context: android.content.Context,
    url: String
): Boolean = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
    runCatching {
        val client = okhttp3.OkHttpClient.Builder().addInterceptor(NetworkModule.userAgentInterceptor).build()
        val reqBuilder = okhttp3.Request.Builder().url(url)
        val ours = url.toHttpUrlOrNull()?.host?.let(NetworkModule::isAllineHost) == true
        if (ours) NetworkModule.getAuthToken()?.let { token ->
            reqBuilder.header("Authorization", "Bearer $token")
        }
        val response = client.newCall(reqBuilder.build()).execute()
        if (!response.isSuccessful) return@runCatching false
        val bytes = response.body?.bytes() ?: return@runCatching false

        val name = "alline_${System.currentTimeMillis()}.jpg"
        val resolver = context.contentResolver
        val collection = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
            android.provider.MediaStore.Images.Media.getContentUri(android.provider.MediaStore.VOLUME_EXTERNAL_PRIMARY)
        } else {
            android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        }
        val values = android.content.ContentValues().apply {
            put(android.provider.MediaStore.Images.Media.DISPLAY_NAME, name)
            put(android.provider.MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                put(android.provider.MediaStore.Images.Media.RELATIVE_PATH, "Pictures/Alline")
            }
        }
        val uri = resolver.insert(collection, values) ?: return@runCatching false
        resolver.openOutputStream(uri)?.use { it.write(bytes) } ?: return@runCatching false
        true
    }.getOrDefault(false)
}

/**
 * Same flow as [saveImageToGallery] but for `[VIDEO]` payloads — writes the
 * mp4 into `Movies/Alline/` via MediaStore.Video so it shows up in the
 * Photos / Gallery app alongside other clips.
 */
private suspend fun saveVideoToGallery(
    context: android.content.Context,
    url: String
): Boolean = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
    runCatching {
        val client = okhttp3.OkHttpClient.Builder().addInterceptor(NetworkModule.userAgentInterceptor).build()
        val reqBuilder = okhttp3.Request.Builder().url(url)
        val ours = url.toHttpUrlOrNull()?.host?.let(NetworkModule::isAllineHost) == true
        if (ours) NetworkModule.getAuthToken()?.let { token ->
            reqBuilder.header("Authorization", "Bearer $token")
        }
        val response = client.newCall(reqBuilder.build()).execute()
        if (!response.isSuccessful) return@runCatching false
        val bytes = response.body?.bytes() ?: return@runCatching false

        val name = "alline_${System.currentTimeMillis()}.mp4"
        val resolver = context.contentResolver
        val collection = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
            android.provider.MediaStore.Video.Media.getContentUri(android.provider.MediaStore.VOLUME_EXTERNAL_PRIMARY)
        } else {
            android.provider.MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        }
        val values = android.content.ContentValues().apply {
            put(android.provider.MediaStore.Video.Media.DISPLAY_NAME, name)
            put(android.provider.MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                put(android.provider.MediaStore.Video.Media.RELATIVE_PATH, "Movies/Alline")
            }
        }
        val uri = resolver.insert(collection, values) ?: return@runCatching false
        resolver.openOutputStream(uri)?.use { it.write(bytes) } ?: return@runCatching false
        true
    }.getOrDefault(false)
}

@Composable
fun ChatScreen(
    user: UserInfo,
    recipient: String = "Global Chat",
    chatId: String? = null,
    // Group mode: when groupId != null this thread is a group — addressed by
    // chatId, fanned out to `groupMembers`, with a group header + per-sender
    // names. E2EE wraps to the union of all members' device keys.
    groupId: String? = null,
    groupName: String? = null,
    groupAvatar: String? = null,
    groupMembers: List<String> = emptyList(),
    // Secret mode: this screen IS the secret chat with `recipient` — a separate
    // conversation sitting alongside the ordinary one, with its own id and its
    // own history. Null means the ordinary chat.
    secretChatId: String? = null,
    masterBackdrop: GlassBackdrop,
    onBack: () -> Unit,
    onStartCall: () -> Unit = {},
    onStartVoiceCall: () -> Unit = {},
    // Fires after the user successfully emits a `send_message`. The string
    // is the actual recipient — usually `recipient` (the current chat) but
    // for forwarded messages it's whichever contact was chosen in the
    // forward sheet. HomeScreen uses it to bump that peer to the top of
    // the inbox. Default no-op so older call sites still compile.
    onMessageSent: (String) -> Unit = {},
    // Fired by the channel bar's "Chat" button — opens a private 1:1 with the
    // channel owner (the username is passed). No-op for non-channel chats.
    onMessageOwner: (String) -> Unit = {},
    // ── COMMENTS MODE ── When set, this ChatScreen instance IS the comments
    // thread of that channel post (mirrors the web's synthetic conversation):
    // history comes from GET /comments, sends route through add_comment, and
    // live updates ride new_comment/comment_deleted. Everything else — the
    // wallpaper, bubbles, composer, pickers — is the regular chat frontend.
    commentsFor: ChatMessage? = null,
    /**
     * Land on the info page instead of the conversation.
     *
     * The inbox's long-press Edit action for a GROUP routes here: a group's
     * name and photo are edited on [GroupInfoScreen] and nowhere else, so
     * "Edit" has to arrive with that page already open rather than dropping
     * the user into the thread to go find it.
     */
    openInfoOnEntry: Boolean = false,
    /**
     * Disappearing-message timer for this thread as the inbox last saw it, 0
     * when off. Seeded rather than fetched so the info menu and the notice are
     * right in frame one instead of after a round trip.
     */
    initialDisappearingTtlMs: Long = 0L
) {
    // A song played from a card (SongShare) stops when you leave the chat —
    // outside Alline Music there is no mini player to stop it from. A Mini App
    // listening (opened from the card, on top of this chat) keeps it going.
    DisposableEffect(Unit) {
        onDispose {
            if (com.alline.chat.miniapp.MiniAppMusic.onState == null) com.alline.chat.miniapp.MiniAppMusic.stop()
        }
    }
    val density = LocalDensity.current
    val context = LocalContext.current
    val isGroup = groupId != null
    val isComments = commentsFor != null

    /**
     * Identity of the thread on screen.
     *
     * `recipient` is only the peer's DISPLAY NAME, and two different threads can
     * share one: a secret chat and the ordinary chat with the same person, or
     * two groups the user named the same thing. Every piece of per-chat state
     * below was keyed on `recipient` alone, so moving between two such threads
     * kept the previous thread's message list and never refetched — the chat
     * simply came up empty, or showing the wrong conversation.
     *
     * Keying on the thread instead fixes that at the root, rather than adding a
     * reload to whichever screen happened to report it.
     */
    val threadKey = remember(recipient, groupId, secretChatId, commentsFor?.id) {
        ChatCache.threadKey(recipient, groupId, secretChatId, commentsFor?.id)
    }

    // Seeded from memory at FIRST composition, not after an effect runs. This is
    // what removes the blank second on opening a chat: there is something to
    // draw in frame one, so the list never has to be hidden while it waits.
    // Decryption happens here exactly as it does for a live message.
    val seededMessages = remember(threadKey) {
        val seedDeviceId = CryptoKeyStore.ownDeviceId(context)
        val seedKey = CryptoKeyStore.ownPrivateKey(context)
        ChatCache.peekMessages(user.username, threadKey)
            ?.sortedBy { it.timestamp }
            ?.takeLast(20)
            ?.map { m ->
                val isMe = m.sender.lowercase() == user.username.lowercase()
                ChatMessage(
                    id = m.id,
                    sender = m.sender,
                    text = if (E2EEncrypt.isEncrypted(m.text))
                        E2EEncrypt.decrypt(m.text, seedDeviceId, seedKey, isMe)
                            ?: E2EEncrypt.unreadable(m.text, seedDeviceId)
                    else m.text,
                    timestamp = m.timestamp,
                    isFromMe = isMe,
                    replyToId = m.replyToId,
                    replyToSender = m.replyToSender,
                    isEdited = m.isEdited,
                    isDeleted = m.isDeleted,
                    readAt = m.readAt,
                    reactions = m.reactions,
                    poll = m.poll,
                    views = m.views,
                    commentCount = m.commentCount,
                    commenters = m.commenters,
                    system = m.system,
                    // The seed is the FIRST thing drawn, before any network or
                    // even the async cache read. Without this a call record was
                    // painted as a plain text bubble for a frame or two and then
                    // swapped to the call card once a fuller load arrived — the
                    // visible flicker on opening a chat that ends in a call.
                    callEvent = m.callEvent.toCallEvent(),
                    buttons = m.buttons
                )
            }.orEmpty()
    }
    var messages by remember(threadKey) { mutableStateOf(seededMessages) }

    // Media Controlling → "Continuous playback" needs to know which voice note
    // follows which. Thread order lives here, not in the bubble, so publish it
    // whenever the list changes and let VoicePlaybackBus do the advancing.
    LaunchedEffect(messages) {
        VoicePlaybackBus.publishOrder(
            messages.filter { !it.isDeleted && it.text.startsWith("[VOICE]") }.map { it.id }
        )
    }

    // typingUsers: sender → typing state. `transformingTo` is non-null
    // while the typing bubble is animating into the just-received message
    // bubble. After the morph it gets removed.
    var typingUsers by remember(threadKey) {
        mutableStateOf(mapOf<String, ChatTypingState>())
    }
    var textInput by remember(threadKey) { mutableStateOf("") }
    // Richer text field (Chat Settings). textInput stays the draft's one source
    // of truth; these add where the caret is and how each character is styled.
    var richSelection by remember(threadKey) { mutableStateOf(androidx.compose.ui.text.TextRange.Zero) }
    var richComposition by remember(threadKey) { mutableStateOf<androidx.compose.ui.text.TextRange?>(null) }
    var richStyles by remember(threadKey) { mutableStateOf<List<RichText.Style>>(emptyList()) }
    var richTyping by remember(threadKey) { mutableStateOf(RichText.Plain) }
    var richColorsOpen by remember(threadKey) { mutableStateOf(false) }
    var richBarHeight by remember { mutableStateOf(0) }
    // What sits above the composer must clear the Richer text field's real height.
    val richDensity = androidx.compose.ui.platform.LocalDensity.current
    val richBarClearance: (androidx.compose.ui.unit.Dp) -> androidx.compose.ui.unit.Dp = { normal ->
        if (ChatSettings.richerTextField && !isComments && richBarHeight > 0)
            maxOf(normal, with(richDensity) { richBarHeight.toDp() } + 46.dp)
        else normal
    }
    LaunchedEffect(textInput) {
        if (textInput.isEmpty()) { richStyles = emptyList(); richTyping = RichText.Plain; richSelection = androidx.compose.ui.text.TextRange.Zero }
    }
    var isChatAccepted by remember(threadKey) { mutableStateOf(true) }
    var isCurrentUserSender by remember(threadKey) { mutableStateOf(false) }
    var actualChatId by remember(threadKey) { mutableStateOf<String?>(null) }
    var hasExistingChatRecord by remember(threadKey) { mutableStateOf(false) }
    var isSending by remember { mutableStateOf(false) }

    // ═══════════════ E2E MULTI-DEVICE ENCRYPTION ═══════════════
    // This device's own keys are cheap to materialise (cached singleton in
    // [CryptoKeyStore]) so we hold them directly. The trusted-device sets
    // for both the peer AND ourselves arrive async via
    // [TrustedDeviceKeysCache] — we kick fetches on chat open and refresh
    // whenever `device:list-updated` / `peer:device-list-updated` bumps
    // `DeviceTrustState.devicesListVersion`. Any send that fires before the
    // key sets land just falls back to plaintext so the chat keeps working
    // through the transitional moment.
    val ownPrivateKey = remember(user.id) { CryptoKeyStore.ownPrivateKey(context) }
    val ownDeviceId = remember(user.id) { CryptoKeyStore.ownDeviceId(context) }
    var peerDevices by remember(threadKey) { mutableStateOf<List<TrustedDevice>>(emptyList()) }
    var ownDevices by remember(user.id) { mutableStateOf<List<TrustedDevice>>(emptyList()) }
    LaunchedEffect(threadKey, isGroup, DeviceTrustState.devicesListVersion) {
        if (isGroup) {
            // Wrap to the UNION of every member's trusted devices (minus self;
            // own devices are added separately by encryptForSend).
            val union = mutableListOf<TrustedDevice>()
            val seen = HashSet<String>()
            for (m in groupMembers) {
                if (m.equals(user.username, ignoreCase = true)) continue
                for (d in NetworkModule.getTrustedDevices(m)) {
                    if (seen.add(d.deviceId)) union.add(d)
                }
            }
            peerDevices = union
        } else {
            // Fresh fetch on chat open so a device added since we last cached
            // (e.g. the peer's new web login) becomes a wrap target — a stale
            // disk cache here is exactly why Android→web stopped decrypting.
            peerDevices = TrustedDeviceKeysCache.getAllFresh(context, recipient)
        }
    }
    LaunchedEffect(user.id, DeviceTrustState.devicesListVersion) {
        // Our OWN device set must be current too, so messages we send sync to
        // our newest device (e.g. our own web login) instead of being wrapped
        // only for the devices we knew about last time.
        ownDevices = TrustedDeviceKeysCache.getAllFresh(context, user.username)
    }
    // E2E3: set up ratchet sessions with every device in this 1:1 chat, so the
    // (synchronous) send path can use them. Until they exist — or for any
    // device that can't take E2E3 — sends stay on E2E2.
    LaunchedEffect(peerDevices, ownDevices) {
        if (isGroup || isComments || secretChatId != null) return@LaunchedEffect
        if (peerDevices.isEmpty()) return@LaunchedEffect
        withContext(kotlinx.coroutines.Dispatchers.IO) {
            // Keys may still be coming up right after launch.
            var waited = 0
            while (!E2E3Android.ready && waited < 30_000) { kotlinx.coroutines.delay(500); waited += 500 }
            E2E3Android.prepare(
                peerDevices.map { recipient to it.deviceId } + ownDevices.map { user.username to it.deviceId }
            )
        }
    }

    // Decrypt one wire-format message body for display. Plaintext (pre-E2E
    // legacy, or a peer that hasn't uploaded a key) passes through
    // untouched. [E2E2] is unwrapped via this device's slot in the wrap
    // map; legacy [E2E] is unwrapped via the from-me / from-peer blob
    // selected by [isFromMe]. On any failure we render "[unable to
    // decrypt]" instead of crashing or showing base64 — or, for a message
    // never encrypted for this device, say so.
    val decryptForView: (String, Boolean) -> String = remember(ownPrivateKey, ownDeviceId) {
        { text, isFromMe ->
            if (E2EEncrypt.isEncrypted(text)) {
                E2EEncrypt.decrypt(text, ownDeviceId, ownPrivateKey, isFromMe) ?: E2EEncrypt.unreadable(text, ownDeviceId)
            } else text
        }
    }

    // What was drawn unreadable before this device's E2E3 keys came off its
    // storage (the first moments after launch) is read again once they have.
    LaunchedEffect(threadKey, E2E3Android.opened) {
        if (!E2E3Android.opened) return@LaunchedEffect
        val unreadable = E2EEncrypt.UNREADABLE
        if (messages.none { it.text == unreadable || it.replyToText == unreadable }) return@LaunchedEffect
        val raw = ChatCache.loadMessages(context, user.username, threadKey)?.associateBy { it.id } ?: return@LaunchedEffect
        messages = messages.map { msg ->
            val r = raw[msg.id] ?: return@map msg
            var m = msg
            if (m.text == unreadable) m = m.copy(text = decryptForView(r.text, m.isFromMe))
            if (m.replyToText == unreadable) r.replyToText?.let { m = m.copy(replyToText = decryptForView(it, m.isFromMe)) }
            m
        }
    }

    // Encrypt a plaintext body before pushing it through `send_message`.
    // Wraps the AES key once per trusted recipient device AND once per
    // trusted own device so every approved install on either end can
    // decrypt. With no trusted devices on file (empty list, e.g. a peer
    // running an old APK that never published a key) we fall back to
    // plaintext so the chat keeps flowing through the transition. The
    // whole [text] field is enveloped, including [IMAGE]/[VIDEO]/[VOICE]
    // markers — so the server, sockets, and FCM only ever see ciphertext.
    // Returns the wire text, or NULL when this message can't be sent securely —
    // no device keys loaded yet, or encryption failed. It used to fall back to
    // plaintext in both cases, which let an empty device list (a flaky first
    // second after opening a chat, or a server that returns nothing) turn a
    // message into cleartext without a word. A send that fails loudly is
    // recoverable; one that goes out readable is not.
    val encryptForSend: (String) -> String? = remember(peerDevices, ownDevices, isComments) {
        { plaintext ->
            // Channel-post comments are plaintext by design (the server stores
            // and fans them out readable, like the web client sends them).
            if (isComments) plaintext
            else if (plaintext.isEmpty()) plaintext
            else if (peerDevices.isEmpty() && ownDevices.isEmpty()) null
            else runCatching {
                E2EEncrypt.encryptForDevices(
                    plaintext = plaintext,
                    recipientDevices = peerDevices.map { it.deviceId to it.publicKey },
                    ownDevices = ownDevices.map { it.deviceId to it.publicKey },
                    forceMax = secretChatId != null
                )
            }.getOrNull()
        }
    }

    // IDs of messages the local user just sent — only these get the entry animation.
    // Received messages, history loads, and re-mounts on scroll appear instantly.
    // We keep this as a plain set inside `remember` because membership is only read at
    // first composition of each bubble; we don't need recomposition on changes.
    val animateOnEntry = remember(threadKey) { mutableSetOf<String>() }
    // server-id → original local-id. Lets the LazyColumn keep a STABLE
    // composition key across the optimistic-id swap so the bubble's animation
    // continues uninterrupted instead of restarting at progress 0 the moment
    // the server echo arrives.
    val localIdMap = remember(threadKey) { mutableMapOf<String, String>() }
    // Ids that arrived through history pagination get a small fade-in on
    // first mount so the new chunk reads as "loaded" instead of just popping
    // into existence above the previous top message.
    val paginationFadeIds = remember(threadKey) { mutableSetOf<String>() }
    // Ids of incoming messages that handed off from a fading typing bubble.
    // The bubble enters with alpha 0 and animates to 1 over 250 ms — just
    // alpha, no scale, no slide. The typing-bubble fade-out and this
    // fade-in run back-to-back (250 ms + 250 ms) so the result reads as
    // "typing bubble fades out → real bubble fades in".
    val fadeInOnEntry = remember(threadKey) { mutableSetOf<String>() }

    // Reply / edit / long-press menu state.
    var replyingTo by remember(threadKey) { mutableStateOf<ChatMessage?>(null) }
    var editingMessage by remember(threadKey) { mutableStateOf<ChatMessage?>(null) }
    var contextMenuMessage by remember(threadKey) { mutableStateOf<ChatMessage?>(null) }
    // Window-relative bounds of the focused bubble at long-press time. Used by the
    // context-menu overlay to render a re-positioned, scaled-up copy of the bubble at
    // the same on-screen location, animating up from a small circle.
    var menuAnchorRect by remember(threadKey) { mutableStateOf<Rect?>(null) }
    val dismissMenu: () -> Unit = { contextMenuMessage = null; menuAnchorRect = null }

    // Fullscreen image viewer state. Set when an image bubble is tapped.
    // Unified attachment viewer state. Both [IMAGE] and [VIDEO] taps now route into
    // the same `FullscreenMediaViewer`, which wraps a `HorizontalPager` over every
    // media item in the chat so the user can swipe left/right between attachments
    // without backing out to the bubble list.
    var fullscreenMedia: MediaViewerState? by remember(threadKey) { mutableStateOf<MediaViewerState?>(null) }

    // Message currently queued for forwarding. Set when the user taps
    // `Forward` in the message context menu; cleared by the ForwardSheet's
    // dismiss callback or after the forward is sent.
    var forwardingMessage by remember(threadKey) { mutableStateOf<ChatMessage?>(null) }
    // Message queued for the "Save to Notes" full-screen sheet. The sheet
    // shows the user's existing notes with checkboxes and a "Create new
    // note" option so a single message can be appended to any number of
    // notes in one go.
    var sendToNotesMessage by remember(threadKey) { mutableStateOf<ChatMessage?>(null) }

    // Recipient profile page — slides in from the right when the user
    // taps the avatar or username pill in the header.
    var showUserInfo by remember(threadKey) { mutableStateOf(openInfoOnEntry) }
    // Header → profile morph (ProfileMorph.kt).
    val profileMorph = rememberProfileMorph(showUserInfo)
    // In-chat message search — slides in from the group info "Search" action.
    var showChatSearch by remember(threadKey) { mutableStateOf(false) }
    // Leave-group confirmation dialog.
    var showLeaveConfirm by remember(threadKey) { mutableStateOf(false) }
    // Mute state for this group (drives the Mute ⇄ Unmute tile). Seeded from
    // the on-device MuteStore; the server call makes the suppression real.
    var groupMuted by remember(groupId) {
        mutableStateOf(MuteStore.isMuted(context, groupId))
    }
    // Live group photo for the header — updated the instant the user changes
    // it in GroupInfoScreen, so the header doesn't fall back to the letter
    // avatar until the page is reopened.
    var groupAvatarState by remember(groupId) { mutableStateOf(groupAvatar) }

    // Channel broadcast state: channels are owner-only posting. A non-owner
    // subscriber gets the channel bar (Chat owner / Mute / Share) instead of a
    // composer — mirroring the web.
    var chatIsChannel by remember(groupId) { mutableStateOf(false) }

    // ═══════════════ SECURITY CODE ═══════════════
    // The 30-digit code covering every device on both accounts (SecurityCode.kt).
    // Checked on every open and whenever a device list changes: if the
    // contact's devices changed since we last looked, a notice sits at the
    // bottom of the chat until it's verified or dismissed.
    var showSecurityCode by remember(threadKey) { mutableStateOf(false) }
    var securityInfo by remember(threadKey) { mutableStateOf<SecurityCode.Info?>(null) }
    var securityNotice by remember(threadKey) { mutableStateOf<SafetyStore.Notice?>(null) }
    var securityCheck by remember(threadKey) { mutableStateOf(0) }
    LaunchedEffect(threadKey, DeviceTrustState.devicesListVersion, securityCheck) {
        if (isGroup || isComments || secretChatId != null || chatIsChannel) return@LaunchedEffect
        if (recipient.equals(user.username, ignoreCase = true)) return@LaunchedEffect
        val info = SecurityCode.load(user.username, recipient, context) ?: return@LaunchedEffect
        securityInfo = info
        SafetyStore.observe(context, user.username, recipient, info.peerFp)
        securityNotice = SafetyStore.notice(context, user.username, recipient)
    }
    var isChannelOwner by remember(groupId) { mutableStateOf(false) }
    var channelCreator by remember(groupId) { mutableStateOf("") }
    var channelInviteCode by remember(groupId) { mutableStateOf<String?>(null) }
    // The channel's REAL display name — the comments instance is titled
    // "Comments", so the feed/pinned-post chrome reads this instead.
    var channelTitle by remember(groupId) { mutableStateOf("") }
    var channelCreatedTime by remember(groupId) { mutableStateOf("") }
    // Channel post-interaction settings (owner-controlled). Drive whether the
    // reaction/comment affordances show on each post.
    var channelReactionsOn by remember(groupId) { mutableStateOf(true) }
    var channelCommentsOn by remember(groupId) { mutableStateOf(true) }
    var channelCommentsMedia by remember(groupId) { mutableStateOf(true) }
    // Which post's comments page is open (null = closed).
    var commentsForPost by remember(groupId) { mutableStateOf<ChatMessage?>(null) }

    // Nearest upcoming group event → shown as a liquid-glass countdown banner
    // under the header pill. Re-fetched each time the chat opens, so dismissing
    // it (the X) only hides it for this visit.
    var groupEventBanner by remember(groupId) { mutableStateOf<GroupEvent?>(null) }
    var eventBannerDismissed by remember(threadKey) { mutableStateOf(false) }
    // Every event in this group, keyed by id. The cards in the thread render
    // from HERE rather than from the message they arrived on, so an RSVP or an
    // edit updates the card in place without re-fetching the conversation.
    var groupEvents by remember(groupId) { mutableStateOf<List<GroupEvent>>(emptyList()) }
    // Which event's screen is open, and whether we are editing it. Null = none.
    var openEventId by remember(groupId) { mutableStateOf<String?>(null) }
    var editingEvent by remember(groupId) { mutableStateOf<GroupEvent?>(null) }
    var creatingEvent by remember(groupId) { mutableStateOf(false) }
    // "You'll get an alarm for this event" (by event id), and whether the
    // details page should open straight on its alarm page (its Manage button).
    var eventNotice by remember(groupId) { mutableStateOf<String?>(null) }
    var openEventAlarm by remember(groupId) { mutableStateOf(false) }
    // The last answer still on its way: turning the alarm off waits for it,
    // or the server would switch the alarm back on as it applies the answer.
    val eventAnswerJob = remember(groupId) { arrayOfNulls<kotlinx.coroutines.Job>(1) }
    // Who may manage events here mirrors the server: creator, owner, or anyone
    // in a group that isn't admin-only.
    var groupAdminOnly by remember(groupId) { mutableStateOf(false) }
    // False until the group's full event list has arrived: until then an event
    // card that can't find its event is "loading", not "removed".
    var groupEventsLoaded by remember(groupId) { mutableStateOf(false) }
    // Arrived from an event notification or alarm → open that event once the
    // group's events are loaded.
    LaunchedEffect(EventNav.pending, groupEvents) {
        val p = EventNav.pending ?: return@LaunchedEffect
        if (groupId == null || p.first != groupId) return@LaunchedEffect
        if (p.second.isBlank()) { EventNav.pending = null; return@LaunchedEffect }
        if (groupEvents.any { it.id == p.second }) {
            openEventId = p.second
            EventNav.pending = null
        }
    }
    var groupOwner by remember(groupId) { mutableStateOf("") }
    // Words that block a send in this group. Checked on this device before
    // encrypting (the server can't read group messages); kept current by the
    // group info page whenever the owner edits the list.
    var groupBannedKeywords by remember(groupId) { mutableStateOf<List<String>>(emptyList()) }
    // People asking to join through the invite link while approval is on.
    // Owner-only: the server refuses the list to anyone else, so for other
    // members this simply stays empty. Kept live by `group_join_requests`.
    var joinRequests by remember(groupId) { mutableStateOf<List<NetworkModule.MemberRequest>>(emptyList()) }
    // Permissions page state the chat itself has to honour. Seeded from the
    // group detail and kept live by `group_updated`.
    var groupSendPermission by remember(groupId) { mutableStateOf("all") }
    var groupSlowModeSeconds by remember(groupId) { mutableIntStateOf(0) }
    var groupOnlyOwnerPins by remember(groupId) { mutableStateOf(false) }
    var groupPinnedMessageId by remember(groupId) { mutableStateOf<String?>(null) }
    // When this device last sent here, for slow mode's countdown.
    var lastGroupSendAt by remember(groupId) { mutableLongStateOf(0L) }
    val viewerOwnsGroup = isGroup && groupOwner.isNotBlank() && groupOwner.equals(user.username, ignoreCase = true)
    val applyGroupDetail: (GroupDetails) -> Unit = { d ->
        groupBannedKeywords = d.bannedKeywords
        groupSendPermission = d.sendPermission
        groupSlowModeSeconds = d.slowModeSeconds
        groupOnlyOwnerPins = d.onlyOwnerPins
        groupPinnedMessageId = d.pinnedMessageId
    }
    var showJoinRequestsManager by remember(groupId) { mutableStateOf(false) }
    LaunchedEffect(groupId, groupOwner) {
        val gid = groupId ?: return@LaunchedEffect
        if (!isComments && groupOwner.equals(user.username, ignoreCase = true)) {
            joinRequests = NetworkModule.getPendingRequests(gid)
        }
    }
    LaunchedEffect(groupId) {
        if (isGroup) {
            val d = NetworkModule.getGroupDetails(groupId)
            val nowMs = System.currentTimeMillis()
            groupEvents = d?.events ?: emptyList()
            groupOwner = d?.creator ?: ""
            groupAdminOnly = d?.adminOnly == true
            if (d != null) groupEventsLoaded = true
            groupBannedKeywords = d?.bannedKeywords ?: emptyList()
            if (d != null) applyGroupDetail(d)
            // Comments thread: no event countdown banner — it belongs to the feed.
            // A cancelled event is not something to count down to either.
            groupEventBanner = if (isComments) null else d?.events
                ?.filter { !it.cancelled && (it.at.toLongOrNull() ?: 0L) > nowMs }
                ?.minByOrNull { it.at.toLongOrNull() ?: Long.MAX_VALUE }
            chatIsChannel = d?.isChannel == true
            isChannelOwner = d?.creator?.equals(user.username, ignoreCase = true) == true
            channelCreator = d?.creator ?: ""
            channelInviteCode = d?.inviteCode
            channelTitle = d?.name ?: ""
            channelCreatedTime = d?.createdAt?.let { serviceTimeLabel(it) } ?: ""
            if (d != null) {
                channelReactionsOn = d.reactionsOn
                channelCommentsOn = d.commentsOn
                channelCommentsMedia = d.commentsMedia
            }
        }
    }
    // When the nearest event's time arrives while the chat is open, pop the
    // in-app alert. (Backgrounded devices get the FCM push instead.)
    var firedEvent by remember(groupId) { mutableStateOf<GroupEvent?>(null) }
    LaunchedEffect(groupEventBanner) {
        val ev = groupEventBanner ?: return@LaunchedEffect
        val at = ev.at.toLongOrNull() ?: return@LaunchedEffect
        val wait = at - System.currentTimeMillis()
        if (wait > 0) delay(wait)
        firedEvent = ev
    }

    // ─── Selection mode ──────────────────────────────────────────────────
    // Multi-select state: long-press a bubble to enter selection mode +
    // pick the touched bubble; drag the finger up/down while still holding
    // to extend the selection across other bubbles the finger crosses.
    // `rowBoundsInRoot` is each bubble row's bounds in compose-root coords,
    // updated via onGloballyPositioned — used to map the drag pointer's
    // y-position to the row it's currently over.
    var selectedIds by remember(threadKey) { mutableStateOf<Set<String>>(emptySet()) }
    val rowBoundsInRoot = remember(threadKey) { mutableStateMapOf<String, Rect>() }
    val selectionMode = selectedIds.isNotEmpty()
    var selectionMenuMessage by remember(threadKey) { mutableStateOf<ChatMessage?>(null) }
    // While the user is mid-drag, the pointer's compose-root y is tracked
    // here. Used both for hit-testing rows and for the auto-scroll loop
    // below — null whenever there's no active long-press drag.
    var dragPointerY by remember(threadKey) { mutableStateOf<Float?>(null) }
    val clearSelection: () -> Unit = {
        selectedIds = emptySet()
        selectionMenuMessage = null
        dragPointerY = null
    }
    val extendSelection: (Float) -> Unit = { pointerYInRoot ->
        dragPointerY = pointerYInRoot
        val hit = rowBoundsInRoot.entries.firstOrNull { (_, r) ->
            pointerYInRoot in r.top..r.bottom
        }
        if (hit != null && hit.key !in selectedIds) {
            selectedIds = selectedIds + hit.key
        }
    }
    val endDrag: () -> Unit = { dragPointerY = null }

    // ─── Hardware back button ────────────────────────────────────────────
    // Each dismissible overlay gets its own BackHandler so the system
    // back press unwinds them in most-specific-first order: send-to-notes
    // sheet → forward sheet → fullscreen media viewer → context menu →
    // selection menu → selection mode → back to inbox. The last one
    // (onBack) is always enabled so even on a bare chat (no overlays
    // open) the press still pops the screen.
    // The Save-to-Notes sheet registers its OWN BackHandler so the
    // back press can call its internal closeSheet() helper — that's
    // what plays the slide-out animation. Setting sendToNotesMessage
    // = null directly from up here would just yank it from
    // composition with no exit animation.
    androidx.activity.compose.BackHandler(enabled = forwardingMessage != null) {
        forwardingMessage = null
    }
    androidx.activity.compose.BackHandler(enabled = fullscreenMedia != null) {
        fullscreenMedia = null
    }
    androidx.activity.compose.BackHandler(enabled = contextMenuMessage != null) {
        dismissMenu()
    }
    androidx.activity.compose.BackHandler(enabled = selectionMenuMessage != null) {
        selectionMenuMessage = null
    }
    androidx.activity.compose.BackHandler(enabled = selectionMode) {
        clearSelection()
    }
    androidx.activity.compose.BackHandler(enabled = showUserInfo) {
        showUserInfo = false
    }
    androidx.activity.compose.BackHandler(enabled = commentsForPost != null) {
        commentsForPost = null
    }
    androidx.activity.compose.BackHandler(enabled = showChatSearch) {
        showChatSearch = false
    }
    androidx.activity.compose.BackHandler {
        onBack()
    }
    // Chat list used to populate the forward picker. Fetched once when the
    // sheet opens so the user sees a fresh inbox; cached at chat level so we
    // don't re-hit the network on every dialog reopen.
    var forwardChats by remember(threadKey) { mutableStateOf<List<ChatPreview>>(emptyList()) }

    val openMediaAt: (String) -> Unit = openMediaAt@ { tappedUrl ->
        val items = buildChatMediaList(messages)
        val idx = items.indexOfFirst { it.url == tappedUrl }
        if (idx >= 0) fullscreenMedia = MediaViewerState(items, idx)
    }

    // Voice-message recording state. `voiceRecorder` is created lazily on first tap; we
    // keep it across recompositions so the cached MediaRecorder isn't reallocated. The UI
    // morphs between text-input and recording modes via AnimatedContent below.
    val voiceRecorder = remember { VoiceRecorder(context) }
    var isRecording by remember { mutableStateOf(false) }
    var isRecordingPaused by remember { mutableStateOf(false) }
    var recordingMillis by remember { mutableLongStateOf(0L) }
    var isUploadingVoice by remember { mutableStateOf(false) }
    DisposableEffect(Unit) {
        onDispose { if (isRecording) voiceRecorder.cancel() }
    }
    LaunchedEffect(isRecording) {
        if (isRecording) {
            recordingMillis = 0L
            while (isRecording) {
                recordingMillis = voiceRecorder.durationMs()
                voiceRecorder.sampleAmplitude()
                delay(100)
            }
        }
    }
    // Image picker / preview / send state. The picker slides up over the input bar
    // when the + button is tapped; selecting an image swaps the picker for a small
    // preview with an optional caption and a send button.
    var imagePickerOpen by remember { mutableStateOf(false) }
    // Emoji picker (keyboard-style): when open, the IME is dismissed
    // and a fixed-height panel takes its place at the bottom of the
    // screen. The animated `emojiSheetHeight` below is used by both
    // the messages layer and the footer composer to make room.
    var emojiPickerOpen by remember { mutableStateOf(false) }
    // True when the BasicTextField inside the emoji picker's search
    // bar has focus. While that's the case the picker box gets
    // imePadding (so it lifts above the system keyboard) and the
    // input bar is hidden — the IME is for searching emoji, not for
    // typing messages.
    var emojiSearchFocused by remember { mutableStateOf(false) }
    // True when the chat composer's own BasicTextField has focus.
    // The footer only follows the IME when this is true — otherwise
    // an IME insert / dismissal triggered by something ELSE (e.g.
    // scrolling the chat unfocusing a stray field) shouldn't jerk
    // the input bar up and down. Default state for a freshly-opened
    // chat is "not focused → stay parked at the bottom".
    var inputBarFocused by remember { mutableStateOf(false) }
    val emojiSheetHeight by androidx.compose.animation.core.animateDpAsState(
        targetValue = if (emojiPickerOpen) 320.dp else 0.dp,
        animationSpec = androidx.compose.animation.core.tween(durationMillis = 220),
        label = "emojiSheetHeight"
    )
    val focusManager = androidx.compose.ui.platform.LocalFocusManager.current
    val keyboardController = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    var inAppCameraOpen by remember { mutableStateOf(false) }
    var pendingImageUri by remember { mutableStateOf<android.net.Uri?>(null) }
    var pendingImageCaption by remember { mutableStateOf("") }
    var isUploadingImage by remember { mutableStateOf(false) }

    // Attachment menu (+ button) + file-send flow.
    var attachMenuOpen by remember { mutableStateOf(false) }
    // Offline mode: private phone-to-phone messages with this person, in this
    // very chat (state kept out of this function: it is at the JVM size limit).
    val offlineChat = rememberOfflineChat(user.username, recipient)
    // Offline messages become ordinary messages of this thread, so they get
    // the same bubbles, grouping and send animation as everything else.
    if (!isGroup && !isComments) {
        SyncOfflineIntoThread(
            session = offlineChat.session,
            me = user.username,
            peer = recipient,
            messages = { messages },
            setMessages = { messages = it },
            animateOnEntry = { animateOnEntry }
        )
    }

    var showPollComposer by remember { mutableStateOf(false) }
    var pendingFileUri by remember(threadKey) { mutableStateOf<android.net.Uri?>(null) }
    var pendingFileName by remember(threadKey) { mutableStateOf("") }
    var pendingFileSize by remember(threadKey) { mutableStateOf(0L) }
    var pendingFileSkin by remember(threadKey) { mutableStateOf<android.net.Uri?>(null) }

    val micPermissionLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            val file = voiceRecorder.start()
            if (file != null) isRecording = true
        } else {
            android.widget.Toast.makeText(
                context,
                "Microphone permission needed for voice messages",
                android.widget.Toast.LENGTH_SHORT
            ).show()
        }
    }

    // File picker — any type. On pick, read the display name + size and open the
    // send-preview dialog (pendingFileUri != null drives it).
    val filePickerLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri != null) {
            val cr = context.contentResolver
            var name = "file"
            var size = 0L
            runCatching {
                cr.query(uri, null, null, null, null)?.use { c ->
                    val nameIdx = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                    val sizeIdx = c.getColumnIndex(android.provider.OpenableColumns.SIZE)
                    if (c.moveToFirst()) {
                        if (nameIdx >= 0) c.getString(nameIdx)?.let { name = it }
                        if (sizeIdx >= 0 && !c.isNull(sizeIdx)) size = c.getLong(sizeIdx)
                    }
                }
            }
            pendingFileName = name
            pendingFileSize = size
            pendingFileSkin = null
            pendingFileUri = uri
        }
    }
    // Custom file "skin" picture picker.
    val fileSkinPickerLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.GetContent()
    ) { uri -> if (uri != null) pendingFileSkin = uri }

    // Recipient presence — initial state from REST, live updates via socket presence_update.
    var recipientOnline by remember(threadKey) { mutableStateOf(false) }
    // Server returns the Unix epoch in `lastSeenAt` when the recipient
    // has blocked the current user. UserInfoScreen reads it and shows
    // "Last seen a long time ago" instead of the "recently" fallback,
    // matching the shadow-ban spec.
    var recipientLastSeenAt by remember(threadKey) { mutableStateOf<String?>(null) }
    // The peer's profile photo for the header. Seeded from the contact store
    // so it is there in frame one, then refreshed from the server.
    var recipientAvatar by remember(threadKey) {
        mutableStateOf(ProfileCache.avatar(recipient) ?: ContactStore.avatarOf(recipient))
    }
    // Their profile banner, painted behind the header pill (1:1 only: it is
    // the other person's, never yours). Cached, then refreshed with the profile.
    var recipientBanner by remember(threadKey) { mutableStateOf(ProfileCache.banner(recipient)) }
    // Whether the current user has blocked `recipient`. Drives the
    // Block / Unblock label on the UserInfoScreen tile. Refreshed on
    // chat open and after every successful block / unblock action.
    var recipientBlockedByMe by remember(threadKey) { mutableStateOf(false) }
    // Two-step block confirmation — the dialog flips visible when the
    // user taps the Block tile, hidden again on cancel or after the
    // network call resolves. Unblock is a single-tap action with no
    // dialog.
    var showBlockConfirm by remember { mutableStateOf(false) }
    // "Edit" in the profile's ⋯ menu: saves this person into the user's own
    // address book. Null while closed; otherwise the contact the sheet opens
    // on — the saved one if they're already in the book, else a draft seeded
    // from their Alline profile.
    var editingContact by remember(threadKey) { mutableStateOf<Contact?>(null) }
    // "For how long?" sheet, opened from the profile's ⋯ menu.
    var showMuteSheet by remember(threadKey) { mutableStateOf(false) }
    // Disappearing messages. Seeded from the server's /chats payload via the
    // caller, then kept live by the `disappearing_changed` socket event so both
    // sides agree the moment either one changes it.
    var disappearingTtlMs by remember(threadKey) { mutableStateOf(initialDisappearingTtlMs) }
    var showDisappearingSheet by remember { mutableStateOf(false) }

    // ─── Secret chat ───
    // `secretOn` is the settled state both sides share; `secretRequestFrom` is
    // whoever is currently waiting on an answer (either of us).
    // `secretUnlocked` gates the content behind biometrics — a secret chat opens
    // blurred until the face/fingerprint check passes, and PIN is deliberately
    // NOT an accepted factor here (DEVICE_CREDENTIAL is never requested).
    var secretUnlocked by remember(threadKey) { mutableStateOf(false) }
    var showSecretConfirm by remember(threadKey) { mutableStateOf(false) }
    // This screen either IS the secret chat or it isn't — there's no toggling,
    // because the secret conversation is a separate chat with its own id.
    val secretOn = secretChatId != null
    var secretRequestFrom by remember(threadKey) { mutableStateOf<String?>(null) }
    // Seed the pending-request state from the secret chat row, if one exists.
    //
    // This runs for the secret thread too, not just the ordinary chat. The
    // person being ASKED opens the request by tapping the secret row in their
    // inbox — that lands here with secretOn = true, and bailing out meant the
    // one screen they'd naturally go to was the one screen that couldn't show
    // them Approve/Decline.
    LaunchedEffect(threadKey) {
        if (isGroup) return@LaunchedEffect
        val rows = runCatching { NetworkModule.getChats(user.username) }.getOrNull() ?: return@LaunchedEffect
        secretRequestFrom = if (secretOn) {
            // Match the thread we're actually in: its own row carries the
            // request, and the ordinary chat with the same person doesn't.
            rows.firstOrNull { it.id == secretChatId }?.secretRequestFrom
        } else {
            rows.firstOrNull {
                it.name.equals(recipient, ignoreCase = true) && it.secretRequestFrom != null
            }?.secretRequestFrom
        }
    }

    // Secret chat defaults #1: block screenshots and screen recording for as
    // long as this chat is on screen. Cleared on the way out unless the user's
    // own Privacy setting wants it on anyway.
    DisposableEffect(secretOn) {
        val window = (context as? android.app.Activity)?.window
        if (secretOn && window != null) {
            window.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
        }
        onDispose {
            if (secretOn && window != null && !PrivacySettings.blockScreenshots) {
                window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
            }
        }
    }

    // Secret chat defaults #2: biometrics before the messages are readable.
    // Fires once per open; declining leaves the veil up and the only way on is
    // the back button.
    LaunchedEffect(secretOn) {
        if (!secretOn || secretUnlocked) return@LaunchedEffect
        val activity = context as? androidx.fragment.app.FragmentActivity
        if (activity == null || !AppLock.available(context)) {
            // No biometric hardware/enrolment: refusing to open the chat at all
            // would strand the user with no way back in, so let it through.
            secretUnlocked = true
            return@LaunchedEffect
        }
        AppLock.promptBiometricOnly(
            activity,
            "Secret chat",
            "Verify it's you to read this conversation"
        ) { ok -> secretUnlocked = ok }
    }

    val socket = remember { NetworkModule.getSocket(user.id, user.username) }
    val scope = rememberCoroutineScope()

    /**
     * Change the timer. Optimistic: the row and the composer hint update at
     * once and the socket echo confirms, because the round trip is long enough
     * that waiting for it makes the gesture feel like it did not register.
     */
    val applyDisappearing: (Long) -> Unit = { ttl ->
        val previous = disappearingTtlMs
        disappearingTtlMs = ttl
        scope.launch {
            val ok = NetworkModule.setDisappearing(
                peer = if (isGroup || secretChatId != null) null else recipient,
                chatId = groupId ?: secretChatId,
                ttlMs = ttl
            )
            if (!ok) {
                disappearingTtlMs = previous
                android.widget.Toast.makeText(
                    context,
                    "Couldn't change disappearing messages",
                    android.widget.Toast.LENGTH_SHORT
                ).show()
            }
        }
    }

    /**
     * Approve or decline join requests. On success they leave the list (the
     * socket echo would do the same a moment later); [done] reports the result
     * so the UI can bring rows back if the server refused.
     */
    val settleJoinRequests: (List<String>, Boolean, (Boolean) -> Unit) -> Unit = { names, approve, done ->
        val gid = groupId
        if (gid == null || names.isEmpty()) done(false)
        else scope.launch {
            val ok = if (approve) NetworkModule.approveMemberRequests(gid, names)
            else NetworkModule.denyMemberRequests(gid, names)
            if (ok) {
                joinRequests = joinRequests.filterNot { it.username in names }
                if (approve) android.widget.Toast.makeText(
                    context,
                    if (names.size == 1) "Added to the group" else "Added ${names.size} people",
                    android.widget.Toast.LENGTH_SHORT
                ).show()
            } else {
                android.widget.Toast.makeText(
                    context, "Couldn't update the request — try again", android.widget.Toast.LENGTH_SHORT
                ).show()
            }
            done(ok)
        }
    }

    // ─── Pull past the bottom to arm the timer ──────────────────────────
    // At the end of the thread, keep dragging UP: the messages come up with
    // your finger and the affordance is revealed in the gap underneath. Pull
    // far enough and a ring fills over one second; release a full ring to turn
    // disappearing messages on. Easing back down abandons it.
    var pullPx by remember(threadKey) { mutableFloatStateOf(0f) }
    var pullHoldStart by remember(threadKey) { mutableStateOf<Long?>(null) }
    var pullProgress by remember(threadKey) { mutableFloatStateOf(0f) }
    val pullDensity = LocalDensity.current
    val pullHaptics = androidx.compose.ui.platform.LocalHapticFeedback.current
    val pullArmPx = with(pullDensity) { 64.dp.toPx() }     // ring starts filling
    val pullMaxPx = with(pullDensity) { 112.dp.toPx() }
    // Rubber band: half of every pixel dragged, so the pull gets heavier the
    // further it goes rather than tracking the finger one-to-one.
    val pullDamping = 0.5f

    // The ring only charges while the finger is held past the arm point.
    LaunchedEffect(pullHoldStart) {
        val started = pullHoldStart
        if (started == null) { pullProgress = 0f; return@LaunchedEffect }
        while (pullProgress < 1f) {
            pullProgress = ((System.currentTimeMillis() - started) / 1000f).coerceIn(0f, 1f)
            if (pullProgress >= 1f) {
                // Landed. Say so with the same haptic a long-press uses.
                pullHaptics.performHapticFeedback(
                    androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress
                )
                break
            }
            kotlinx.coroutines.delay(16)
        }
    }

    val disappearingPull = remember(threadKey, disappearingTtlMs) {
        object : androidx.compose.ui.input.nestedscroll.NestedScrollConnection {
            /**
             * Unwind an open pull BEFORE the list gets to scroll again.
             *
             * This has to be pre-scroll, not post-scroll. Once the thread is
             * pulled up there is content to scroll back into, so the list would
             * happily consume the downward drag and the pull would never
             * release — the first version could be opened and never cancelled.
             */
            override fun onPreScroll(
                available: androidx.compose.ui.geometry.Offset,
                source: androidx.compose.ui.input.nestedscroll.NestedScrollSource
            ): androidx.compose.ui.geometry.Offset {
                if (available.y > 0f && pullPx > 0f) {
                    val used = minOf(available.y * pullDamping, pullPx)
                    pullPx -= used
                    if (pullPx < pullArmPx) pullHoldStart = null
                    return androidx.compose.ui.geometry.Offset(0f, used / pullDamping)
                }
                return androidx.compose.ui.geometry.Offset.Zero
            }

            /** Leftover UPWARD drag once the list has hit its end. */
            override fun onPostScroll(
                consumed: androidx.compose.ui.geometry.Offset,
                available: androidx.compose.ui.geometry.Offset,
                source: androidx.compose.ui.input.nestedscroll.NestedScrollSource
            ): androidx.compose.ui.geometry.Offset {
                if (disappearingTtlMs > 0L) return androidx.compose.ui.geometry.Offset.Zero
                // Drag only. A fling that overshoots the end should not arm
                // something that deletes messages.
                if (source != androidx.compose.ui.input.nestedscroll.NestedScrollSource.UserInput) {
                    return androidx.compose.ui.geometry.Offset.Zero
                }
                if (available.y < 0f) {
                    pullPx = (pullPx - available.y * pullDamping).coerceAtMost(pullMaxPx)
                    if (pullPx >= pullArmPx && pullHoldStart == null) {
                        pullHoldStart = System.currentTimeMillis()
                    }
                    return androidx.compose.ui.geometry.Offset(0f, available.y)
                }
                return androidx.compose.ui.geometry.Offset.Zero
            }

            /** Finger lifted. Only a fully-charged ring commits. */
            override suspend fun onPreFling(
                available: androidx.compose.ui.unit.Velocity
            ): androidx.compose.ui.unit.Velocity {
                if (pullPx <= 0f) return androidx.compose.ui.unit.Velocity.Zero
                val armed = pullProgress >= 1f
                pullHoldStart = null
                // Spring the thread back down rather than snapping it, so the
                // release reads as the messages settling instead of a jump cut.
                val from = pullPx
                androidx.compose.animation.core.Animatable(from).animateTo(
                    targetValue = 0f,
                    animationSpec = androidx.compose.animation.core.spring(
                        dampingRatio = androidx.compose.animation.core.Spring.DampingRatioMediumBouncy,
                        stiffness = androidx.compose.animation.core.Spring.StiffnessMedium
                    )
                ) { pullPx = value }
                pullPx = 0f
                if (armed) applyDisappearing(Disappearing.DEFAULT_TTL_MS)
                // Swallow the fling: the list must not keep coasting after a
                // gesture the user made to reach past its end.
                return available
            }
        }
    }
    // Born at the last message. Scrolling there afterwards is what forced the
    // list to stay invisible until the scroll landed; starting there means the
    // first frame is already correct.
    val listState = rememberLazyListState(
        initialFirstVisibleItemIndex = (seededMessages.size - 1).coerceAtLeast(0)
    )

    // ─── Auto-scroll during drag-select ──────────────────────────────────
    // While a long-press drag is active, push the chat list up or down
    // when the finger nears the top/bottom edge. Speed ramps with how
    // close the pointer is to the edge so a fingertip parked at the very
    // edge scrolls fast and one near the threshold scrolls slowly. The
    // effect keeps running on a 16ms loop until the drag ends (parent
    // clears `dragPointerY` via `endDrag`).
    val configForScroll = LocalConfiguration.current
    val densityForScroll = LocalDensity.current
    LaunchedEffect(dragPointerY != null) {
        if (dragPointerY == null) return@LaunchedEffect
        val screenPx = with(densityForScroll) { configForScroll.screenHeightDp.dp.toPx() }
        val edgeZonePx = with(densityForScroll) { 140.dp.toPx() }
        val maxSpeed = with(densityForScroll) { 28.dp.toPx() }
        while (dragPointerY != null) {
            val y = dragPointerY ?: break
            val scrollDelta = when {
                y < edgeZonePx -> -((edgeZonePx - y) / edgeZonePx) * maxSpeed
                y > screenPx - edgeZonePx -> ((y - (screenPx - edgeZonePx)) / edgeZonePx) * maxSpeed
                else -> 0f
            }
            if (kotlin.math.abs(scrollDelta) > 0.5f) {
                listState.scrollBy(scrollDelta)
                // Re-hit-test at the same pointer y so any new row that
                // scrolled under the finger gets added to the selection.
                val hit = rowBoundsInRoot.entries.firstOrNull { (_, r) ->
                    y in r.top..r.bottom
                }
                if (hit != null && hit.key !in selectedIds) {
                    selectedIds = selectedIds + hit.key
                }
            }
            delay(16)
        }
    }

    fun mergeMessage(msg: ChatMessage) {
        // Dedupe by id.
        if (msg.id.isNotBlank() && messages.any { it.id == msg.id }) return
        // If this is a server echo of a recent optimistic local message (same sender + text),
        // replace the optimistic entry's id instead of inserting a duplicate bubble.
        if (!msg.id.startsWith("local-")) {
            val match = messages.indexOfLast { existing ->
                existing.id.startsWith("local-") &&
                    existing.sender.lowercase() == msg.sender.lowercase() &&
                    existing.text == msg.text
            }
            if (match >= 0) {
                // Map the new server id back to the original local id so the
                // LazyColumn's `key = { ... }` returns the same value before
                // and after this swap. With a stable key the bubble's
                // composable isn't torn down, the Animatable keeps its
                // running animation, and the user sees a single smooth
                // transition instead of "lands → snaps back → animates again."
                val oldId = messages[match].id
                if (oldId != msg.id) {
                    localIdMap[msg.id] = oldId
                }
                // Membership transfer is still needed for the rare case where
                // the bubble IS recycled (e.g. scrolled off and back) and has
                // to look itself up by the new server id.
                if (animateOnEntry.remove(oldId)) {
                    animateOnEntry.add(msg.id)
                }
                messages = messages.toMutableList().also { it[match] = msg }
                return
            }
        }
        // Insert by timestamp so out-of-order arrival doesn't render in the wrong place.
        // Exception: a just-sent optimistic local-* message is by definition the newest —
        // append it. Otherwise the server's slightly-later timestamp on a previously-echoed
        // message would push every new local send in front of it, reversing visible order.
        val list = messages
        if (msg.id.startsWith("local-")) {
            messages = list + msg
            return
        }
        val idx = list.indexOfFirst { it.timestamp > msg.timestamp }
        messages = if (idx < 0) list + msg else list.subList(0, idx) + msg + list.subList(idx, list.size)
    }

    // Routes an outgoing payload for THIS thread. Normal chats emit
    // send_message; comments mode re-shapes the same payload into add_comment
    // (channelId + postId), so every send path — text, media, files, voice —
    // works in a comments thread without knowing about it.
    // ── Paid messages ──
    // The fee (in Sparks) this person charges to start a conversation with
    // them; 0 once a chat exists, or when they don't charge. The server is the
    // authority — this only lets the price be shown BEFORE anything is sent.
    var requestFee by remember(recipient, secretChatId) { mutableIntStateOf(0) }
    // ── Bots (BotChat.kt; server: bots.ts) ──
    // A bot's chat is plaintext — the bot has to read it — and the composer
    // trades the + for the bot's command menu. State lives in BotChatState:
    // this function is at the JVM's 64 KB method limit.
    val botChat = rememberBotChat(recipient, !isGroup && !isComments && secretChatId == null) { cmd ->
        val s = socket
        if (s != null && s.connected()) {
            s.emit("send_message", JSONObject().apply {
                put("sender", user.username)
                put("recipient", recipient)
                put("text", cmd)
            })
            onMessageSent(recipient)
        } else {
            android.widget.Toast.makeText(context, "Not connected", android.widget.Toast.LENGTH_SHORT).show()
        }
    }
    var heldOutgoing by remember { mutableStateOf<JSONObject?>(null) }
    var paidNotice by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(recipient, isGroup, secretChatId, isComments) {
        if (isGroup || isComments || secretChatId != null) return@LaunchedEffect
        NetworkModule.messageFee(recipient)?.let { requestFee = it.fee; SparksState.apply(it.balance) }
    }
    // A paid request that was never sent (cancelled, or refused by the
    // server): take its bubble back, give its text back to the input, and
    // undo the "Message request sent" state the optimistic send switched on —
    // no chat exists yet, so the thread returns to a fresh, writable one.
    val dropLastLocal: () -> Unit = {
        val i = messages.indexOfLast { it.id.startsWith("local-") }
        if (i >= 0) {
            val unsent = messages[i]
            messages = messages.toMutableList().also { it.removeAt(i) }
            if (textInput.isBlank() && !unsent.text.startsWith("[")) {
                val back = RichText.decode(unsent.text)
                textInput = back.text
                richStyles = back.styles
                richSelection = androidx.compose.ui.text.TextRange(back.text.length)
            }
        }
        if (messages.none { it.isFromMe }) {
            hasExistingChatRecord = false
            isChatAccepted = true
            isCurrentUserSender = false
        }
    }
    /** Not enough Sparks to pay this person's request fee. */
    val cantAffordRequest: () -> Boolean = { requestFee > 0 && SparksState.balance < requestFee }
    val insufficientText: () -> String = {
        "@$recipient charges ${formatSparks(requestFee)} Sparks to receive message requests, and you have " +
            "${formatSparks(SparksState.balance)}. Get more in Settings → Alline Sparks."
    }

    val emitOutgoing: (JSONObject) -> Unit = { data ->
        // Every sent message nudges the doodle wallpaper's gradient one step.
        ChatDoodle.nudge()
        if (isComments) {
            socket?.emit("add_comment", JSONObject().apply {
                put("channelId", groupId)
                put("postId", commentsFor!!.id)
                put("text", data.optString("text"))
                data.optString("replyToId").takeIf { it.isNotEmpty() }?.let { put("replyToId", it) }
                data.optString("replyToSender").takeIf { it.isNotEmpty() }?.let { put("replyToSender", it) }
                data.optString("replyToText").takeIf { it.isNotEmpty() }?.let { put("replyToText", it) }
            })
        } else {
            // A secret chat is its own conversation with the same person, so
            // its messages are addressed by chatId — that's what keeps them out
            // of the ordinary thread.
            if (secretChatId != null) data.put("chatId", secretChatId)
            if (requestFee > 0 && secretChatId == null && !isGroup) {
                // A paid message request: hold the (already sealed) message
                // until the sender agrees to the price.
                heldOutgoing = data
            } else {
                socket?.emit("send_message", data)
            }
        }
    }

    // Seal and send, or — if it can't be sealed — take the optimistic bubble back
    // and say so. The only way a message reaches emitOutgoing from here.
    // Sealing a 1:1 message goes through SecureSend: E2E3 whenever every device
    // can take it (sessions set up right there — "not ready" is never a reason
    // to use anything older), E2E2 only for a device that genuinely can't, and
    // never plaintext. Groups keep their E2E2 path until MLS.
    val sealForSend: suspend (String) -> SecureSend.Result = { text ->
        // A failure while sealing must come back as "not sent", never vanish:
        // an exception here used to leave the bubble on "Queued" forever.
        try {
            when {
                isComments || text.isEmpty() -> SecureSend.Result.Ok(text)
                botChat.info != null -> SecureSend.Result.Ok(text)
                isGroup -> encryptForSend(text)?.let { SecureSend.Result.Ok(it) } ?: SecureSend.Result.Refused("keys")
                else -> SecureSend.sealDirect(context, user.username, recipient, text, forceMax = secretChatId != null)
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Throwable) {
            DebugState.log("Send", "sealing failed: ${e.javaClass.simpleName}: ${e.message}")
            SecureSend.Result.Refused("error")
        }
    }
    // Sends go out one at a time, in order: sealing can take a moment (it may
    // set up a session), and a quick second message must not overtake the first.
    val sendMutex = remember { kotlinx.coroutines.sync.Mutex() }
    val refuse: (String?, SecureSend.Result.Refused) -> Unit = { localId, r ->
        if (localId != null) messages = messages.filterNot { it.id == localId }
        android.widget.Toast.makeText(context, SecureSend.message(r.reason), android.widget.Toast.LENGTH_LONG).show()
    }
    // Seal and send, or — if it can't be sealed — take the optimistic bubble back
    // and say why.
    val sendSealed: (String?, String, JSONObject.(String) -> Unit) -> Unit = { localId, text, build ->
        scope.launch {
            sendMutex.withLock {
                when (val r = sealForSend(text)) {
                    is SecureSend.Result.Ok -> emitOutgoing(JSONObject().apply { build(r.wire) })
                    is SecureSend.Result.Refused -> refuse(localId, r)
                }
            }
        }
    }

    // Send-image helper at function scope so both the input footer (via the picker) and
    // any preview/share-sheet entry point can call it. Reads bytes off the IO
    // dispatcher, decodes dimensions cheaply, uploads, then dispatches an
    // [IMAGE]url|wxh|caption message.
    val sendImage: (android.net.Uri, String) -> Unit = sendImage@ { uri, caption ->
        if (offlineChat.mode) { offlineChat.session.sendImage(uri); return@sendImage }
        val s = socket
        if (s == null || !s.connected()) {
            android.widget.Toast.makeText(context, "Not connected", android.widget.Toast.LENGTH_SHORT).show()
            return@sendImage
        }
        // Reject anything over the 100MB cap up front so the user gets a clear
        // Toast instead of a silent "upload failed" after we've read megabytes
        // into memory. AssetFileDescriptor.length returns UNKNOWN_LENGTH for
        // streaming providers; we treat that as "size unknown, proceed" so we
        // don't block legitimate uploads — the NetworkModule's byte-level
        // backstop catches anything that slips through.
        val cr = context.contentResolver
        val fileSize = runCatching {
            cr.openAssetFileDescriptor(uri, "r")?.use { fd ->
                if (fd.length != android.content.res.AssetFileDescriptor.UNKNOWN_LENGTH) fd.length else -1L
            } ?: -1L
        }.getOrDefault(-1L)
        if (fileSize > NetworkModule.MAX_UPLOAD_BYTES) {
            android.widget.Toast.makeText(
                context,

                "File too large (max 100 MB)",
                android.widget.Toast.LENGTH_LONG
            ).show()
            return@sendImage
        }
        // Each call launches its own coroutine so multi-select can fan out without a
        // single in-flight flag blocking the second image.
        isUploadingImage = true
        scope.launch {
            // Image branch returns Triple<url, w, h> — fits an `[IMAGE]` payload.
            // Video branch returns the same shape PLUS a separate `videoUrl`; both
            // fields together encode an `[VIDEO]videoUrl|thumbUrl|wxh|caption` payload
            // so receivers can play the mp4 from a thumbnail tap. If the mp4 upload
            // fails (e.g. backend rejects video bytes) we degrade to the still-image
            // path so the recipient at least sees the first frame.
            data class UploadResult(val thumbUrl: String, val w: Int, val h: Int, val videoUrl: String?)
            val payload: UploadResult? = withContext(kotlinx.coroutines.Dispatchers.IO) {
                runCatching {
                    val cr = context.contentResolver
                    val mime = cr.getType(uri) ?: "image/jpeg"
                    if (mime.startsWith("video/")) {
                        val retriever = android.media.MediaMetadataRetriever()
                        val (thumbBytes, w, h) = try {
                            retriever.setDataSource(context, uri)
                            val frame = retriever.getFrameAtTime(0L)
                                ?: return@runCatching null
                            val fw = frame.width.coerceAtLeast(1)
                            val fh = frame.height.coerceAtLeast(1)
                            val baos = java.io.ByteArrayOutputStream()
                            frame.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, baos)
                            frame.recycle()
                            Triple(baos.toByteArray(), fw, fh)
                        } finally {
                            try { retriever.release() } catch (_: Throwable) {}
                        }
                        val thumbUrl = NetworkModule.uploadImage(thumbBytes, "image/png")
                            ?: return@runCatching null
                        // Retry-with-backoff: when the user records and immediately
                        // sends, the MediaStore entry can return a partial-or-empty
                        // stream for a moment while the file is still being flushed,
                        // and the server replies with 400 on the truncated body.
                        // Re-reading from MediaStore + retrying the upload handles
                        // both that race and a transient server-side reject.
                        var videoUrl: String? = null
                        var lastSize = -1
                        val maxRounds = 4
                        repeat(maxRounds) { round ->
                            if (videoUrl != null) return@repeat
                            if (round > 0) {
                                DebugState.log("Video", "retry round $round/${maxRounds - 1}")
                                kotlinx.coroutines.delay(700L * round)
                            }
                            val videoBytes = runCatching {
                                cr.openInputStream(uri)?.use { it.readBytes() }
                            }.getOrNull()
                            if (videoBytes == null || videoBytes.isEmpty()) {
                                DebugState.log("Video", "round $round: empty bytes from MediaStore")
                                return@repeat
                            }
                            // Bytes smaller than the previous read = file still being
                            // written; wait for the size to stabilise before trying.
                            if (videoBytes.size < lastSize) {
                                DebugState.log(
                                    "Video",
                                    "round $round: bytes shrunk ${lastSize}→${videoBytes.size}, waiting"
                                )
                                lastSize = videoBytes.size
                                return@repeat
                            }
                            lastSize = videoBytes.size
                            videoUrl = NetworkModule.uploadVideo(videoBytes, mime)
                        }
                        UploadResult(thumbUrl, w, h, videoUrl)
                    } else if (ChatSettings.hdPhotoUpload) {
                        // HD: upload the original file untouched, full resolution.
                        val bytes = cr.openInputStream(uri)?.use { it.readBytes() }
                            ?: return@runCatching null
                        val bounds = android.graphics.BitmapFactory.Options().apply {
                            inJustDecodeBounds = true
                        }
                        cr.openInputStream(uri)?.use {
                            android.graphics.BitmapFactory.decodeStream(it, null, bounds)
                        }
                        val w = bounds.outWidth.coerceAtLeast(1)
                        val h = bounds.outHeight.coerceAtLeast(1)
                        val url = NetworkModule.uploadImage(bytes, mime)
                            ?: return@runCatching null
                        UploadResult(url, w, h, null)
                    } else {
                        // Standard: downscale to ≤1600 px and re-encode JPEG@85
                        // to save bandwidth (Chat Settings → HD photo upload off).
                        val bmp = decodeSampledBitmap(context, uri, 1600)
                            ?: return@runCatching null
                        val baos = java.io.ByteArrayOutputStream()
                        bmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, 85, baos)
                        val url = NetworkModule.uploadImage(baos.toByteArray(), "image/jpeg")
                            ?: return@runCatching null
                        UploadResult(url, bmp.width, bmp.height, null)
                    }
                }.getOrNull()
            }
            if (payload == null) {
                android.widget.Toast.makeText(context, "Image upload failed", android.widget.Toast.LENGTH_SHORT).show()
            } else {
                val (url, w, h, videoUrl) = payload
                val nowIso = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", java.util.Locale.US).apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }.format(java.util.Date())
                val localId = "local-${System.nanoTime()}"
                val trimmedCaption = caption.trim().take(500)
                // When the source was a video but the mp4 upload failed (backend most
                // commonly rejects large bodies or non-image MIME), tell the user so
                // they know the bubble will fall back to a still image rather than a
                // playable video.
                val sourceIsVideo = withContext(kotlinx.coroutines.Dispatchers.IO) {
                    context.contentResolver.getType(uri)?.startsWith("video/") == true
                }
                if (sourceIsVideo && videoUrl == null) {
                    android.widget.Toast.makeText(
                        context,
                        "Video upload failed — sent as still image",
                        android.widget.Toast.LENGTH_LONG
                    ).show()
                    DebugState.log("Video", "mp4 upload returned null; degraded to [IMAGE] for $uri")
                }
                // [VIDEO]videoUrl|thumbUrl|wxh|caption when we have an mp4 to play;
                // otherwise the existing image payload (also used when video upload fails).
                val text = if (videoUrl != null) {
                    "[VIDEO]$videoUrl|$url|${w}x${h}|$trimmedCaption"
                } else {
                    "[IMAGE]$url|${w}x${h}|$trimmedCaption"
                }
                animateOnEntry.add(localId)
                mergeMessage(
                    ChatMessage(
                        id = localId,
                        sender = user.username,
                        text = text,
                        timestamp = nowIso,
                        isFromMe = true
                    )
                )
                if (!hasExistingChatRecord && !isGroup) {
                    isChatAccepted = false
                    isCurrentUserSender = true
                    hasExistingChatRecord = true
                }
                sendSealed(localId, text) { wire ->
                    put("sender", user.username)
                    if (isGroup) put("chatId", groupId) else put("recipient", recipient)
                    put("text", wire)
                }
                onMessageSent(recipient)
            }
            isUploadingImage = false
            pendingImageUri = null
            pendingImageCaption = ""
            imagePickerOpen = false
        }
    }

    // Upload + send a [FILE] message (optionally with a custom "skin" picture).
    val sendFile: (android.net.Uri, String, Long, String, android.net.Uri?) -> Unit = sendFile@ { uri, displayName, sizeBytes, caption, skinUri ->
        if (offlineChat.mode) { offlineChat.session.sendFile(uri, displayName); return@sendFile }
        val s = socket
        if (s == null || !s.connected()) {
            android.widget.Toast.makeText(context, "Not connected", android.widget.Toast.LENGTH_SHORT).show()
            return@sendFile
        }
        scope.launch {
            val bytes = withContext(kotlinx.coroutines.Dispatchers.IO) {
                runCatching { context.contentResolver.openInputStream(uri)?.use { it.readBytes() } }.getOrNull()
            }
            if (bytes == null || bytes.isEmpty()) {
                android.widget.Toast.makeText(context, "Couldn't read file", android.widget.Toast.LENGTH_SHORT).show()
                return@launch
            }
            if (bytes.size > NetworkModule.MAX_UPLOAD_BYTES) {
                android.widget.Toast.makeText(context, "File too large (max 100 MB)", android.widget.Toast.LENGTH_LONG).show()
                return@launch
            }
            val ext = displayName.substringAfterLast('.', "")
            val url = NetworkModule.uploadFile(bytes, ext)
            if (url == null) {
                android.widget.Toast.makeText(context, "File upload failed", android.widget.Toast.LENGTH_SHORT).show()
                return@launch
            }
            var skinUrl = ""
            if (skinUri != null) {
                val sb = withContext(kotlinx.coroutines.Dispatchers.IO) {
                    runCatching { context.contentResolver.openInputStream(skinUri)?.use { it.readBytes() } }.getOrNull()
                }
                if (sb != null) skinUrl = NetworkModule.uploadImage(sb, "image/jpeg") ?: ""
            }
            val nowIso = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", java.util.Locale.US).apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }.format(java.util.Date())
            val localId = "local-${System.nanoTime()}"
            val safeName = displayName.replace('|', '/').take(120)
            val payload = "[FILE]$url|$safeName|$sizeBytes|$skinUrl|${caption.take(500)}"
            animateOnEntry.add(localId)
            mergeMessage(
                ChatMessage(id = localId, sender = user.username, text = payload, timestamp = nowIso, isFromMe = true)
            )
            if (!hasExistingChatRecord && !isGroup) {
                isChatAccepted = false
                isCurrentUserSender = true
                hasExistingChatRecord = true
            }
            sendSealed(localId, payload) { wire ->
                put("sender", user.username)
                if (isGroup) put("chatId", groupId) else put("recipient", recipient)
                put("text", wire)
            }
            onMessageSent(recipient)
        }
    }

    // Send a tagged payload ([LOCATION], [CONTACT], …) down exactly the same
    // pipe as text and media: optimistic bubble, E2E envelope, comments-aware
    // routing. Anything added here inherits reply/forward/delete and the
    // secret-chat addressing for free.
    val sendTagged: (String) -> Unit = sendTagged@ { payload ->
        val s = socket
        if (s == null || !s.connected()) {
            android.widget.Toast.makeText(context, "Not connected", android.widget.Toast.LENGTH_SHORT).show()
            return@sendTagged
        }
        val nowIso = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", java.util.Locale.US)
            .apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }.format(java.util.Date())
        val localId = "local-${System.nanoTime()}"
        animateOnEntry.add(localId)
        mergeMessage(
            ChatMessage(id = localId, sender = user.username, text = payload, timestamp = nowIso, isFromMe = true)
        )
        if (!hasExistingChatRecord && !isGroup) {
            isChatAccepted = false
            isCurrentUserSender = true
            hasExistingChatRecord = true
        }
        sendSealed(localId, payload) { wire ->
            put("sender", user.username)
            if (isGroup) put("chatId", groupId) else put("recipient", recipient)
            put("text", wire)
        }
        onMessageSent(recipient)
    }

    // ── Location & contact sharing ───────────────────────────────────────
    var locationSending by remember { mutableStateOf(false) }

    // Which sheet is open: pick between a pin and a live share.
    var locationChooserOpen by remember { mutableStateOf(false) }

    /**
     * "Erebuni Mall · 3 minutes ago" while the other person is sharing live,
     * or null when nobody is.
     *
     * Ticks on its own clock so the age stays honest without the message list
     * having to recompose, and reads the newest fix for whichever session this
     * chat announced.
     */
    var liveClock by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(threadKey) {
        while (true) {
            liveClock = System.currentTimeMillis()
            // 15s, not 1s: the header shows a place, not a countdown. It only
            // needs to notice a session ending, and waking composition every
            // second to re-render identical text is wasted battery.
            kotlinx.coroutines.delay(15_000L)
        }
    }
    val liveLocationLine: String? = remember(messages, liveClock) {
        // The most recent live-location announcement from the OTHER person that
        // has not expired. Ours is not presence — we know where we are.
        messages.asReversed().firstNotNullOfOrNull { m ->
            if (m.isFromMe) return@firstNotNullOfOrNull null
            val ann = LiveLocation.parse(m.text) ?: return@firstNotNullOfOrNull null
            if (!LiveLocation.isLive(ann)) return@firstNotNullOfOrNull null
            val fix = LiveLocation.fixFor(ann.sessionId)
            val place = fix?.label?.takeIf { it.isNotBlank() }
                ?: ann.label.takeIf { it.isNotBlank() }
            // The place only. A presence line answers "where are they", and
            // bolting an age onto it made the header tick like a stopwatch —
            // the freshness belongs on the bubble, where the map is.
            when {
                place != null -> place
                fix != null -> "Sharing live location"
                else -> "Sharing live location"
            }
        }
    }

    val shareLocation: () -> Unit = shareLocation@ {
        if (locationSending) return@shareLocation
        locationSending = true
        scope.launch {
            val loc = LocationShare.current(context)
            if (loc == null) {
                locationSending = false
                android.widget.Toast.makeText(
                    context,
                    "Couldn't get your location — check that location is turned on, then try again",
                    android.widget.Toast.LENGTH_LONG
                ).show()
            } else {
                // The name is what makes a pin readable — "Erebuni Mall" rather
                // than two decimals. Geocoding is blocking and can fail, so it
                // runs off the main thread and an empty result is fine: the
                // bubble falls back to coordinates.
                val label = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    PlaceNames.describe(context, loc.latitude, loc.longitude)
                }
                locationSending = false
                sendTagged(LocationShare.encode(loc.latitude, loc.longitude, label))
            }
        }
    }

    /** Begin a live share, and announce it in the chat as a normal message. */
    val startLiveLocation: (Long) -> Unit = { durationMs ->
        val peer = recipient
        if (peer.isNotBlank()) {
            val session = LiveLocation.start(context, peer, durationMs)
            scope.launch {
                val label = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    LocationShare.current(context)?.let {
                        PlaceNames.describe(context, it.latitude, it.longitude)
                    }.orEmpty()
                }
                sendTagged(LiveLocation.encode(session.id, session.endsAt, label))
            }
        }
    }

    val locationPermLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions()
    ) { granted ->
        if (granted.values.any { it }) locationChooserOpen = true
        else android.widget.Toast.makeText(
            context, "Location permission is needed to share where you are",
            android.widget.Toast.LENGTH_LONG
        ).show()
    }

    val contactPickerLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.PickContact()
    ) { uri ->
        if (uri != null) {
            val info = ContactShare.read(context, uri)
            if (info == null) {
                android.widget.Toast.makeText(
                    context, "That contact has no name or number to share",
                    android.widget.Toast.LENGTH_SHORT
                ).show()
            } else {
                sendTagged(ContactShare.encode(info.name, info.phone, info.username))
            }
        }
    }

    // First scroll on chat open lands us at the newest message *without* an animation —
    // and without a visible frame at the top first. The LazyColumn is alpha-gated
    // (see the `Modifier.alpha(...)` below) so it's invisible until we've snapped
    // to the bottom, which kills the "fast scroll" flash users saw on open. After
    // that we animate, but only when the user is already near the bottom, so we
    // don't yank them while they're reading older messages.
    // Already true when the thread opened with cached content: the fade exists
    // to hide the "scrolled to the top of 20 messages" frame, and there is no
    // such frame when the list starts in the right place.
    var initialScrollDone by remember(threadKey) { mutableStateOf(seededMessages.isNotEmpty()) }
    // Tracks the newest message id we've already auto-scrolled to. A history
    // prepend doesn't change this — it changes `messages.size` but leaves the
    // last id alone, so we can use the discrepancy to tell "pagination just
    // loaded older messages" apart from "a new message arrived" and skip the
    // auto-scroll in the prepend case (otherwise loading 50 older messages
    // would yank the user back to the bottom of the conversation).
    var lastSeenTailId by remember(threadKey) { mutableStateOf("") }
    LaunchedEffect(messages.size) {
        if (messages.isEmpty()) return@LaunchedEffect
        val lastIdx = messages.size - 1
        val tailId = messages.last().id
        if (!initialScrollDone) {
            try { listState.scrollToItem(lastIdx) } catch (_: Throwable) {}
            initialScrollDone = true
            lastSeenTailId = tailId
            return@LaunchedEffect
        }
        if (tailId == lastSeenTailId) {
            // Prepend (older messages loaded via pagination). User is reading
            // history — leave the scroll position alone.
            return@LaunchedEffect
        }
        lastSeenTailId = tailId
        // Own sends always scroll: the user is physically at the input bar,
        // so they expect the conversation to follow them down. Received
        // messages only scroll when the user is already within a few rows of
        // the bottom — otherwise we'd yank them off the history they were
        // reading just because the other side replied.
        val ownSend = messages.last().isFromMe
        val nearBottom = listState.layoutInfo.visibleItemsInfo.lastOrNull()
            ?.let { it.index >= lastIdx - 3 } ?: true
        if (ownSend || nearBottom) {
            try { listState.animateScrollToItem(lastIdx) } catch (_: Throwable) {}
        }
    }

    // Auto-scroll to the typing bubble when the peer starts typing.
    // Keyed on `typingUsers.isNotEmpty()` so it fires on the empty→non-empty
    // edge (typing starts) but not on every dot update. Same near-bottom
    // guard as message auto-scroll — if the user is reading old history we
    // leave them alone instead of yanking them down to the typing UI.
    LaunchedEffect(typingUsers.isNotEmpty(), messages.size) {
        if (typingUsers.isEmpty()) return@LaunchedEffect
        val typingIdx = messages.size + typingUsers.size - 1
        val msgsLastIdx = messages.size - 1
        val nearBottom = listState.layoutInfo.visibleItemsInfo.lastOrNull()
            ?.let { it.index >= msgsLastIdx - 3 } ?: true
        if (nearBottom && typingIdx >= 0) {
            try { listState.animateScrollToItem(typingIdx) } catch (_: Throwable) {}
        }
    }

    // Infinite history. We start with the last 20 messages; once the user
    // scrolls all the way back to the oldest visible message, the next 50 are
    // pulled in and prepended. The fetch itself re-asks the server for the full
    // history and we slice client-side — the API doesn't expose offset/limit,
    // and the dedupe-by-id merge below handles any overlap.
    var historyLimit by remember(threadKey) { mutableIntStateOf(20) }
    var isLoadingMore by remember(threadKey) { mutableStateOf(false) }
    var hasMoreHistory by remember(threadKey) { mutableStateOf(true) }
    LaunchedEffect(threadKey, initialScrollDone) {
        if (!initialScrollDone) return@LaunchedEffect
        snapshotFlow { listState.firstVisibleItemIndex }
            .collect { idx ->
                if (idx == 0 && !isLoadingMore && hasMoreHistory && messages.isNotEmpty()) {
                    isLoadingMore = true
                    val prevTopId = messages.firstOrNull()?.id
                    val newLimit = historyLimit + 50
                    val all = if (isGroup) NetworkModule.getGroupMessages(groupId!!) else NetworkModule.getMessages(user.username, recipient)
                        .sortedBy { it.timestamp }
                    val sliced = all.takeLast(newLimit)
                    if (sliced.size <= messages.size) {
                        // Server has no older messages left for this peer.
                        hasMoreHistory = false
                    } else {
                        // Decrypted off the main thread: a page of history is dozens of
                        // RSA / ratchet operations, and on the main thread that was a
                        // visible freeze with every scroll to the top.
                        val historyMessages = withContext(kotlinx.coroutines.Dispatchers.Default) { sliced.map { m ->
                            val isMe = m.sender.lowercase() == user.username.lowercase()
                            ChatMessage(
                                id = m.id,
                                sender = m.sender,
                                text = decryptForView(m.text, isMe),
                                timestamp = m.timestamp,
                                isFromMe = isMe,
                                replyToId = m.replyToId,
                                replyToSender = m.replyToSender,
                                replyToText = m.replyToText?.let { decryptForView(it, isMe) },
                                isEdited = m.isEdited,
                                isDeleted = m.isDeleted,
                                readAt = m.readAt,
                                reactions = m.reactions,
                                poll = m.poll,
                                views = m.views,
                                commentCount = m.commentCount,
                                commenters = m.commenters,
                                // Without these two, a notice reloaded from
                                // history comes back as an ordinary message and
                                // renders as a bubble — which is exactly what
                                // scrolling up and back used to do to the
                                // "disappearing messages" pills.
                                system = m.system,
                                callEvent = m.callEvent.toCallEvent(),
                    buttons = m.buttons
                            )
                        } }
                        val seen = HashSet<String>()
                        val merged = (historyMessages + messages)
                            .filter { seen.add(it.id) }
                            .sortedBy { it.timestamp }
                        // Tag the newly-loaded ids so their bubbles fade in
                        // rather than appearing all at once. Must happen
                        // BEFORE the `messages` assignment so the set is
                        // populated by the time the new items first compose.
                        val existingIds = messages.map { it.id }.toHashSet()
                        merged.forEach { m ->
                            if (m.id !in existingIds) paginationFadeIds.add(m.id)
                        }
                        messages = merged
                        historyLimit = newLimit
                        // Anchor the view on the same message the user was
                        // looking at — prepending older items above otherwise
                        // teleports them to the top.
                        prevTopId?.let { id ->
                            val newIdx = merged.indexOfFirst { it.id == id }
                            if (newIdx > 0) {
                                try { listState.scrollToItem(newIdx) } catch (_: Throwable) {}
                            }
                        }
                    }
                    isLoadingMore = false
                }
            }
    }

    // When the IME opens, glide the chat all the way to the bottom of the
    // content. `animateScrollToItem(lastIdx)` only pins the last item to the
    // TOP of the viewport, leaving most of the screen below it empty — the
    // "not low enough" complaint. `animateScrollBy` with a value larger than
    // any conceivable chat length scrolls until the bottom edge of content
    // meets the bottom edge of the viewport, then clamps internally. The
    // tween (320ms, FastOutSlowInEasing) is tuned to match the IME's own
    // slide-up duration so the chat moves *with* the keyboard rather than
    // racing it on a different curve — that mismatch was the perceived lag.
    @OptIn(ExperimentalLayoutApi::class)
    val keyboardVisible = WindowInsets.isImeVisible
    LaunchedEffect(keyboardVisible) {
        if (keyboardVisible && messages.isNotEmpty()) {
            try {
                listState.animateScrollBy(
                    value = 100_000f,
                    animationSpec = tween(
                        durationMillis = 320,
                        easing = FastOutSlowInEasing
                    )
                )
                // The IME inset can settle a frame or two after the tween
                // ends; snap any residual so we land flush at the very
                // bottom (no gap of messages hidden behind the bar).
                listState.scrollBy(100_000f)
            } catch (_: Throwable) {}
        }
    }

    // When the system IME is dismissed (back gesture, swipe-down)
    // while the emoji picker's search field was focused, drop the
    // focus too. Without this the BasicTextField stays focused
    // invisibly — `emojiSearchFocused` would remain true, the
    // picker would stay lifted by imePadding (now imePadding = 0
    // since the IME is gone), and the input bar would stay hidden.
    LaunchedEffect(keyboardVisible) {
        if (!keyboardVisible && emojiSearchFocused) {
            emojiSearchFocused = false
            focusManager.clearFocus(force = true)
        }
    }

    // Log scroll start/end so we can correlate scroll feel against frame timing.
    LaunchedEffect(listState) {
        snapshotFlow { listState.isScrollInProgress }
            .collect { scrolling ->
                if (DebugState.isDebug) {
                    DebugState.log(
                        "Scroll",
                        "${if (scrolling) "start" else "end"} firstVisible=${listState.firstVisibleItemIndex}+${listState.firstVisibleItemScrollOffset}px"
                    )
                }
            }
    }

    // Initial presence fetch — server tells us whether the recipient currently has any
    // sockets connected. Live updates flow in through the presence_update socket listener
    // registered below in the DisposableEffect. The full payload also carries `lastSeenAt`
    // so we can surface the "long time ago" shadow-ban marker on UserInfoScreen.
    LaunchedEffect(threadKey, user.id) {
        val p = NetworkModule.getPresenceDetails(recipient)
        recipientOnline = p?.online ?: false
        recipientLastSeenAt = p?.lastSeenAt
    }

    // The header used to pass avatarUrl = null for every 1:1 chat, so a
    // contact with a photo still rendered as a letter. Fetched from the same
    // profile lookup the contact screen uses.
    // Group members' photos for the avatar beside their bubbles: whatever the
    // cache already knows in frame one, then one lookup for anyone it doesn't.
    val memberAvatars = remember(threadKey) {
        androidx.compose.runtime.mutableStateMapOf<String, String>().apply {
            groupMembers.forEach { m -> ProfileCache.avatar(m)?.let { put(m.lowercase(), it) } }
        }
    }
    LaunchedEffect(threadKey, groupMembers) {
        if (!isGroup) return@LaunchedEffect
        for (m in groupMembers) {
            val k = m.lowercase()
            if (k == user.username.lowercase() || memberAvatars.containsKey(k)) continue
            val u = runCatching { NetworkModule.searchUser(m).user }.getOrNull() ?: continue
            ProfileCache.put(m, avatar = u.avatar, name = u.name)
            u.avatar?.takeIf { it.isNotBlank() }?.let { memberAvatars[k] = it }
        }
    }
    LaunchedEffect(threadKey, user.id) {
        if (isGroup || isComments) return@LaunchedEffect
        val u = runCatching { NetworkModule.searchUser(recipient).user }.getOrNull()
        u?.avatar?.takeIf { it.isNotBlank() }?.let { recipientAvatar = it }
        if (u != null) {
            ProfileCache.put(recipient, avatar = u.avatar, name = u.name)
            recipientBanner = u.banner?.takeIf { it.isNotBlank() }
            ProfileCache.putBanner(recipient, recipientBanner)
        }
    }

    // Whether *we* have blocked the recipient. Drives Block/Unblock
    // label + onBlock action. Re-fetched per recipient change.
    LaunchedEffect(threadKey, user.id) {
        recipientBlockedByMe =
            NetworkModule.getBlockedUsers().any { it.equals(recipient, ignoreCase = true) }
    }

    // Re-key on recipient so navigating to a different chat reloads correctly.
    LaunchedEffect(threadKey, user.id) {
        DebugState.log("Chat", "open recipient=$recipient")
        val idToUse = if (chatId?.startsWith("req_") == true) chatId.substring(4) else chatId
        actualChatId = idToUse

        // Offline, getChats() returns an empty list — indistinguishable from
        // "you have no chats". Taken at face value it decided this thread had
        // no chat record and re-rendered an established conversation as an
        // unaccepted message request. Fall back to the cached inbox so the
        // relationship survives losing the network.
        val fetchedChats = NetworkModule.getChats(user.username)
        val allChats = if (fetchedChats.isNotEmpty()) fetchedChats
            else ChatCache.loadChats(context, user.username).orEmpty()
        val allRequests = NetworkModule.getRequests(user.username)
        val existingChat = allChats.find { it.name.lowercase() == recipient.lowercase() }
        val existingReq = allRequests.find { it.sender.lowercase() == recipient.lowercase() }

        hasExistingChatRecord = isGroup || existingChat != null || existingReq != null

        // Groups are never message-requests — always an accepted thread.
        if (isGroup) {
            isChatAccepted = true
        } else when {
            existingChat != null -> {
                actualChatId = existingChat.id
                if (existingChat.status == "pending" && existingChat.iSentRequest) {
                    // Request we sent that hasn't been accepted yet — show "Message request sent" UI.
                    isChatAccepted = false
                    isCurrentUserSender = true
                } else {
                    isChatAccepted = true
                }
            }
            existingReq != null -> {
                isChatAccepted = false
                isCurrentUserSender = false
                actualChatId = existingReq.id
            }
            else -> isChatAccepted = true
        }

        // Comments mode: the thread is the post's comment list (plaintext),
        // pinned under the post itself — no pagination, no read receipts.
        if (isComments) {
            // FOMO preview posts have no server thread — a canned 10-comment
            // discussion (with reactions) stands in.
            val thread = if (FomoState.channelEnabled && commentsFor!!.id.startsWith("fomo_"))
                FomoState.fakeComments
            else NetworkModule.getComments(groupId!!, commentsFor!!.id)
                .filter { !it.isDeleted }
                .map { c ->
                    ChatMessage(
                        id = c.id, sender = c.sender, text = c.text, timestamp = c.timestamp,
                        isFromMe = c.sender.equals(user.username, ignoreCase = true),
                        replyToId = c.replyToId, replyToSender = c.replyToSender, replyToText = c.replyToText,
                        reactions = c.reactions
                    )
                }
                .sortedBy { it.timestamp }
            hasMoreHistory = false
            // The post being discussed leads the thread (its timestamp
            // predates every comment, so ordering keeps it first).
            val seenIds = HashSet<String>()
            messages = (listOf(commentsFor) + thread + messages.filter { it.id.startsWith("local-") })
                .filter { seenIds.add(it.id) }
            return@LaunchedEffect
        }
        // Only the tail of the conversation is shown on open. The full history stays on
        // the server; loading hundreds of older messages just to scroll past them on
        // every chat open burned battery, memory, and time-to-first-paint.
        // Cached tail first, so the thread is readable the instant it opens —
        // and readable at all with no network. Cached rows are the SAME wire
        // objects the server returns, still encrypted, so they run through the
        // identical decrypt-and-render path below; there is no second code path
        // that could drift from the online one.
        val cached = ChatCache.loadMessages(context, user.username, threadKey)
        if (!cached.isNullOrEmpty() && messages.isEmpty()) {
            val cachedTail = cached.sortedBy { it.timestamp }.takeLast(20)
            // Off the main thread (see the history load below): this is what ran
            // while the chat was sliding open, and it is where the open stalled.
            messages = withContext(kotlinx.coroutines.Dispatchers.Default) { cachedTail.map { m ->
                val isMe = m.sender.lowercase() == user.username.lowercase()
                ChatMessage(
                    id = m.id,
                    sender = m.sender,
                    text = decryptForView(m.text, isMe),
                    timestamp = m.timestamp,
                    isFromMe = isMe,
                    replyToId = m.replyToId,
                    replyToSender = m.replyToSender,
                    replyToText = m.replyToText?.let { decryptForView(it, isMe) },
                    isEdited = m.isEdited,
                    isDeleted = m.isDeleted,
                    readAt = m.readAt,
                    reactions = m.reactions,
                    poll = m.poll,
                    views = m.views,
                    commentCount = m.commentCount,
                    commenters = m.commenters,
                    system = m.system,
                    callEvent = m.callEvent.toCallEvent(),
                    buttons = m.buttons
                )
            } }
        }

        val fetched = when {
            isGroup -> NetworkModule.getGroupMessages(groupId!!)
            // Same chatId-addressed endpoint as a group: the secret thread is
            // fetched by its own id, not by the sender/recipient pair.
            secretChatId != null -> NetworkModule.getGroupMessages(secretChatId)
            else -> NetworkModule.getMessages(user.username, recipient)
        }
        // Offline (or a failed request) reads as an empty list. Fall back to the
        // cache rather than wiping a thread the user can plainly see.
        val allHistory = if (fetched.isEmpty() && !cached.isNullOrEmpty()) {
            cached.sortedBy { it.timestamp }
        } else {
            if (fetched.isNotEmpty()) {
                ChatCache.saveMessages(context, user.username, threadKey, fetched.sortedBy { it.timestamp })
            }
            fetched.sortedBy { it.timestamp }
        }
        val history = allHistory.takeLast(20)
        // If the entire conversation already fit in the first slice, mark
        // pagination as exhausted so the E2E banner appears at the top
        // without requiring the user to scroll up and trigger a no-op load.
        if (allHistory.size <= 20) {
            hasMoreHistory = false
        }
        if (history.isNotEmpty()) {
            actualChatId = history.firstOrNull()?.chatId ?: actualChatId
            if (existingChat == null && existingReq == null) {
                val firstMsg = history.first()
                isChatAccepted = false
                isCurrentUserSender = firstMsg.sender.lowercase() == user.username.lowercase()
            }
        }

        // Replace + dedupe (a live socket message could already have arrived during fetch).
        val historyMessages = withContext(kotlinx.coroutines.Dispatchers.Default) { history.map { m ->
            val isMe = m.sender.lowercase() == user.username.lowercase()
            ChatMessage(
                id = m.id,
                sender = m.sender,
                text = decryptForView(m.text, isMe),
                timestamp = m.timestamp,
                isFromMe = isMe,
                replyToId = m.replyToId,
                replyToSender = m.replyToSender,
                replyToText = m.replyToText?.let { decryptForView(it, isMe) },
                isEdited = m.isEdited,
                isDeleted = m.isDeleted,
                readAt = m.readAt,
                reactions = m.reactions,
                poll = m.poll,
                views = m.views,
                commentCount = m.commentCount,
                commenters = m.commenters,
                system = m.system,
                callEvent = m.callEvent.toCallEvent(),
                    buttons = m.buttons
            )
        } }
        val seen = HashSet<String>()
        val merged = (historyMessages + messages).filter { seen.add(it.id) }.sortedBy { it.timestamp }
        messages = merged
    }

    // Auto-save received media to the gallery (Chat Settings → Save to gallery).
    // Dedup by message id so the same incoming media is saved at most once.
    val autoSavedMedia = remember(threadKey) { mutableSetOf<String>() }

    DisposableEffect(socket, user.id, recipient) {
        val s = socket
        if (s == null) return@DisposableEffect onDispose { }

        val newMessageListener = io.socket.emitter.Emitter.Listener { args ->
            // Comments mode listens to new_comment instead — a channel post
            // arriving mid-thread belongs to the parent feed, not this thread.
            if (isComments) return@Listener
            val data = args.firstOrNull() as? JSONObject ?: return@Listener
            val senderName = data.optString("sender", "Unknown")
            val recipientName = data.optString("recipient", "")
            val msgChatId = data.optString("chatId", "")
            val isForThisChat = if (isGroup) {
                msgChatId == groupId
            } else {
                (senderName.lowercase() == user.username.lowercase() && recipientName.lowercase() == recipient.lowercase()) ||
                (senderName.lowercase() == recipient.lowercase() && recipientName.lowercase() == user.username.lowercase())
            }
            if (!isForThisChat) return@Listener
            scope.launch {
                val isMe = senderName.lowercase() == user.username.lowercase()
                val rawId = data.optString("id", "")
                val rawText = data.optString("text", "")
                val rawReplyText = data.optString("replyToText").ifEmpty { null }
                val msg = ChatMessage(
                    id = if (rawId.isBlank()) "local-${System.nanoTime()}" else rawId,
                    sender = senderName,
                    text = decryptForView(rawText, isMe),
                    timestamp = data.optString("timestamp", ""),
                    isFromMe = isMe,
                    replyToId = data.optString("replyToId").ifEmpty { null },
                    replyToSender = data.optString("replyToSender").ifEmpty { null },
                    replyToText = rawReplyText?.let { decryptForView(it, isMe) },
                    isEdited = data.optBoolean("isEdited", false),
                    isDeleted = data.optBoolean("isDeleted", false),
                    readAt = data.optString("readAt").ifEmpty { null },
                    reactions = jsonToReactions(data.optJSONObject("reactions")),
                    poll = jsonToPoll(data.optJSONObject("poll")),
                    views = data.optInt("views", 0),
                    commentCount = data.optInt("commentCount", 0),
                    commenters = jsonToStringList(data.optJSONArray("commenters")),
                    system = data.optString("system").ifEmpty { null },
                    callEvent = CallEvent.fromJson(data.optJSONObject("callEvent")),
                    buttons = botButtonsFromJson(data.optJSONArray("buttons"))
                )
                DebugState.log("Chat", "recv id=${msg.id.take(8)} from=${senderName} msgs=${messages.size + 1}")
                // Auto-save incoming media to the gallery if enabled.
                if (!isMe && ChatSettings.saveToGallery && autoSavedMedia.add(msg.id)) {
                    val t = msg.text
                    when {
                        t.startsWith("[IMAGE]") -> {
                            val url = NetworkModule.absoluteUrl(t.removePrefix("[IMAGE]").substringBefore('|'))
                            if (url.isNotBlank()) launch { saveImageToGallery(context, url) }
                        }
                        t.startsWith("[VIDEO]") -> {
                            val vp = t.removePrefix("[VIDEO]").substringBefore('|')
                            if (vp.isNotBlank()) launch { saveVideoToGallery(context, NetworkModule.absoluteUrl(vp)) }
                        }
                    }
                }
                // Incoming messages from the other party fade in too — historic
                // bubbles render plainly, but anything arriving live should feel
                // like it lands rather than blinking into place. (Self-echos
                // already get the animation via the optimistic `local-*` id
                // added at send-time.)
                // Incoming messages do NOT get the big→small entry
                // animation — only own-sent bubbles do. Without this
                // skip, the typing-to-message handoff played a fade
                // (the typing bubble's dots→text cross-fade) AND a
                // scale-down (the real bubble entering), which the
                // user saw as two bubble animations stacked. The
                // typing morph alone is the intended motion.
                // Typing → message handoff (full-bubble fade out then
                // full-bubble fade in):
                //   1. Flip the typing entry to isStopping = true,
                //      which fades the entire typing bubble (dots +
                //      tail + pill) to alpha 0 over 250 ms.
                //   2. At 260 ms, drop the typing entry and insert
                //      the real message tagged for a fade-in entry —
                //      its bubble appears at alpha 0 and fades to
                //      alpha 1 over another 250 ms.
                // Net effect: typing UI fades out, real bubble fades
                // in. No internal dots→text morph, no two-bubble
                // overlap mid-animation.
                val wasTyping = !isMe && typingUsers[senderName] != null
                if (wasTyping) {
                    val cur = typingUsers[senderName]
                    if (cur != null && !cur.isStopping) {
                        typingUsers = typingUsers + (senderName to cur.copy(isStopping = true))
                    }
                    launch {
                        delay(260)
                        fadeInOnEntry.add(msg.id)
                        mergeMessage(msg)
                        typingUsers = typingUsers - senderName
                        if (!isMe) {
                            emitDisappearSeen(s, disappearingTtlMs, groupId ?: secretChatId, recipient)
                            if (!isGroup && ChatSettings.readReceipts) s.emit("mark_read", JSONObject().apply { put("peer", recipient) })
                        }
                    }
                    return@launch
                }
                mergeMessage(msg)
                // If this is an incoming message and we're actively viewing this chat,
                // mark it (and anything older) as read on the server right away.
                if (!isMe) {
                    emitDisappearSeen(s, disappearingTtlMs, groupId ?: secretChatId, recipient)
                    if (!isGroup && ChatSettings.readReceipts) s.emit("mark_read", JSONObject().apply { put("peer", recipient) })
                }
            }
        }

        val typingListener = io.socket.emitter.Emitter.Listener { args ->
            val data = args.firstOrNull() as? JSONObject ?: return@Listener
            val senderName = data.optString("sender", "")
            if (senderName.lowercase() == recipient.lowercase()) {
                scope.launch {
                    typingUsers = typingUsers + (senderName to ChatTypingState(
                        text = data.optString("text", ""), transformingTo = null
                    ))
                }
            }
        }
        val stopTypingListener = io.socket.emitter.Emitter.Listener { args ->
            val data = args.firstOrNull() as? JSONObject ?: return@Listener
            val senderName = data.optString("sender", "")
            scope.launch {
                // Don't yank a bubble that's still morphing — wait for its
                // delayed cleanup. Only stop_typing without a pending morph
                // triggers the fade-out path.
                val cur = typingUsers[senderName]
                if (cur != null && cur.transformingTo == null && !cur.isStopping) {
                    // Flip isStopping so the bubble animates its alpha to 0
                    // over 250 ms, then remove the entry. Without this the
                    // LazyColumn would drop the row as soon as
                    // typingUsers no longer contained the sender, killing
                    // the fade mid-animation.
                    typingUsers = typingUsers + (senderName to cur.copy(isStopping = true))
                    delay(260)
                    val still = typingUsers[senderName]
                    if (still?.isStopping == true) {
                        typingUsers = typingUsers - senderName
                    }
                }
            }
        }

        val editedListener = io.socket.emitter.Emitter.Listener { args ->
            val data = args.firstOrNull() as? JSONObject ?: return@Listener
            val mid = data.optString("id", "")
            val newText = data.optString("text", "")
            if (mid.isBlank()) return@Listener
            scope.launch {
                messages = messages.map {
                    if (it.id == mid)
                        it.copy(text = decryptForView(newText, it.isFromMe), isEdited = true)
                    else it
                }
            }
        }
        val deletedListener = io.socket.emitter.Emitter.Listener { args ->
            val data = args.firstOrNull() as? JSONObject ?: return@Listener
            val mid = data.optString("id", "")
            if (mid.isBlank()) return@Listener
            scope.launch {
                messages = messages.map {
                    if (it.id == mid) it.copy(text = "", isDeleted = true) else it
                }
            }
        }

        val presenceListener = io.socket.emitter.Emitter.Listener { args ->
            val data = args.firstOrNull() as? JSONObject ?: return@Listener
            val whom = data.optString("username", "")
            if (whom.lowercase() == recipient.lowercase()) {
                scope.launch { recipientOnline = data.optBoolean("online", false) }
            }
        }

        val messagesReadListener = io.socket.emitter.Emitter.Listener { args ->
            val data = args.firstOrNull() as? JSONObject ?: return@Listener
            val reader = data.optString("reader", "")
            // Only relevant when the OTHER user has read OUR messages — i.e. the reader
            // is the chat recipient. The reader == me path also fires (server echoes back
            // for multi-device sync) but for this view it's a no-op.
            if (reader.lowercase() != recipient.lowercase()) return@Listener
            val readAt = data.optString("readAt", "")
            val idsArr = data.optJSONArray("ids") ?: return@Listener
            val ids = HashSet<String>().apply {
                for (i in 0 until idsArr.length()) add(idsArr.optString(i, ""))
            }
            scope.launch {
                messages = messages.map {
                    if (it.id in ids) it.copy(readAt = readAt) else it
                }
            }
        }

        // ── Comments-mode live updates (this thread only) ──
        val newCommentListener = io.socket.emitter.Emitter.Listener { args ->
            if (!isComments) return@Listener
            val d = args.firstOrNull() as? JSONObject ?: return@Listener
            if (d.optString("channelId") != groupId || d.optString("postId") != commentsFor!!.id) return@Listener
            val sender = d.optString("sender")
            val msg = ChatMessage(
                id = d.optString("id"),
                sender = sender,
                text = d.optString("text"),
                timestamp = d.optString("timestamp"),
                isFromMe = sender.equals(user.username, ignoreCase = true),
                replyToId = d.optString("replyToId").ifEmpty { null },
                replyToSender = d.optString("replyToSender").ifEmpty { null },
                replyToText = d.optString("replyToText").ifEmpty { null }
            )
            scope.launch { mergeMessage(msg) }
        }
        val commentDeletedListener = io.socket.emitter.Emitter.Listener { args ->
            if (!isComments) return@Listener
            val d = args.firstOrNull() as? JSONObject ?: return@Listener
            val id = d.optString("id")
            if (id.isBlank()) return@Listener
            scope.launch { messages = messages.map { if (it.id == id) it.copy(text = "", isDeleted = true) else it } }
        }

        // ── Secret chat lifecycle ──
        // Four small events rather than one refetch: the pill has to appear and
        // vanish the instant the other side acts, on both devices.
        val secretRequestListener = io.socket.emitter.Emitter.Listener { args ->
            val d = args.firstOrNull() as? JSONObject ?: return@Listener
            val from = d.optString("from", "")
            if (!from.equals(recipient, ignoreCase = true)) return@Listener
            scope.launch { secretRequestFrom = from }
        }
        val secretSentListener = io.socket.emitter.Emitter.Listener { args ->
            val d = args.firstOrNull() as? JSONObject ?: return@Listener
            if (!d.optString("to", "").equals(recipient, ignoreCase = true)) return@Listener
            scope.launch { secretRequestFrom = user.username }
        }
        val secretApprovedListener = io.socket.emitter.Emitter.Listener { args ->
            val d = args.firstOrNull() as? JSONObject ?: return@Listener
            if (!d.optString("peer", "").equals(recipient, ignoreCase = true)) return@Listener
            // Approval creates a NEW chat row rather than changing this one, so
            // all this screen does is drop the request pill.
            scope.launch { secretRequestFrom = null }
        }
        val secretClearedListener = io.socket.emitter.Emitter.Listener {
            scope.launch { secretRequestFrom = null }
        }

        // ── Channel-post events (reactions / polls / views / comment meta) ──
        val reactionListener = io.socket.emitter.Emitter.Listener { args ->
            val data = args.firstOrNull() as? JSONObject ?: return@Listener
            val mid = data.optString("id", "")
            if (mid.isBlank()) return@Listener
            // Payload shape routes the event: comment reactions carry postId
            // (only the comments thread cares), post/message reactions carry
            // chatId (only regular threads care).
            if (data.has("postId") != isComments) return@Listener
            val reactions = jsonToReactions(data.optJSONObject("reactions"))
            scope.launch { messages = messages.map { if (it.id == mid) it.copy(reactions = reactions) else it } }
        }
        val pollListener = io.socket.emitter.Emitter.Listener { args ->
            val data = args.firstOrNull() as? JSONObject ?: return@Listener
            val mid = data.optString("messageId", "")
            if (mid.isBlank()) return@Listener
            val poll = jsonToPoll(data.optJSONObject("poll"))
            scope.launch { messages = messages.map { if (it.id == mid) it.copy(poll = poll) else it } }
        }
        // Events change from other people's devices: an RSVP, an edit, a
        // cancellation. Re-using the existing socket rather than polling, and
        // patching the one event in place so the thread does not rebuild.
        val eventListener = io.socket.emitter.Emitter.Listener { args ->
            val data = args.firstOrNull() as? JSONObject ?: return@Listener
            if (data.optString("chatId", "") != groupId) return@Listener
            val ev = jsonToGroupEvent(data.optJSONObject("event")) ?: return@Listener
            scope.launch {
                groupEvents = if (groupEvents.any { it.id == ev.id }) {
                    groupEvents.map { if (it.id == ev.id) ev else it }
                } else {
                    groupEvents + ev
                }
                // Keep the top-of-chat banner honest as well: a cancelled or
                // moved event must not keep counting down to the old time.
                val nowMs = System.currentTimeMillis()
                if (!isComments) {
                    groupEventBanner = groupEvents
                        .filter { !it.cancelled && it.startMs > nowMs }
                        .minByOrNull { it.startMs }
                }
            }
        }
        val postsViewedListener = io.socket.emitter.Emitter.Listener { args ->
            val data = args.firstOrNull() as? JSONObject ?: return@Listener
            if (data.optString("chatId", "") != groupId) return@Listener
            val counts = data.optJSONObject("counts") ?: return@Listener
            scope.launch {
                messages = messages.map { m -> if (counts.has(m.id)) m.copy(views = counts.optInt(m.id, m.views)) else m }
            }
        }
        val postMetaListener = io.socket.emitter.Emitter.Listener { args ->
            val data = args.firstOrNull() as? JSONObject ?: return@Listener
            if (data.optString("chatId", "") != groupId) return@Listener
            val pid = data.optString("postId", "")
            if (pid.isBlank()) return@Listener
            val cc = data.optInt("commentCount", 0)
            val commenters = jsonToStringList(data.optJSONArray("commenters"))
            scope.launch { messages = messages.map { if (it.id == pid) it.copy(commentCount = cc, commenters = commenters) else it } }
        }
        val channelSettingsListener = io.socket.emitter.Emitter.Listener { args ->
            val data = args.firstOrNull() as? JSONObject ?: return@Listener
            if (data.optString("chatId", "") != groupId) return@Listener
            scope.launch {
                channelReactionsOn = data.optBoolean("reactionsOn", channelReactionsOn)
                channelCommentsOn = data.optBoolean("commentsOn", channelCommentsOn)
                channelCommentsMedia = data.optBoolean("commentsMedia", channelCommentsMedia)
            }
        }

        // Live location: a position from whoever is sharing with us. Decrypted
        // with the same key material as a message, then held in memory only —
        // see LiveLocation for why none of this is written down.
        val liveLocationListener = io.socket.emitter.Emitter.Listener { args ->
            val data = args.firstOrNull() as? JSONObject ?: return@Listener
            val sessionId = data.optString("sessionId", "")
            val sender = data.optString("sender", "")
            if (sessionId.isBlank()) return@Listener
            scope.launch {
                val mine = sender.equals(user.username, ignoreCase = true)
                val plain = decryptForView(data.optString("text", ""), mine)
                val info = LocationShare.parse(plain)
                DebugState.log(
                    "LiveLoc",
                    "recv sid=${sessionId.take(6)} from=$sender mine=$mine parsed=${info != null}"
                )
                if (info == null) return@launch
                LiveLocation.onFix(
                    sessionId = sessionId,
                    lat = info.lat,
                    lon = info.lon,
                    at = data.optLong("at", System.currentTimeMillis()),
                    label = info.label,
                )
            }
        }
        val liveLocationStopListener = io.socket.emitter.Emitter.Listener { args ->
            val data = args.firstOrNull() as? JSONObject ?: return@Listener
            val sessionId = data.optString("sessionId", "")
            if (sessionId.isNotBlank()) scope.launch { LiveLocation.onStopped(sessionId) }
        }

        // Paid messages: the server refused a request (the fee changed, or not
        // enough Sparks). Nothing was stored or charged; take the bubble back.
        val paidRequiredListener = io.socket.emitter.Emitter.Listener { args ->
            val d = args.firstOrNull() as? JSONObject ?: return@Listener
            if (!d.optString("to").equals(recipient, ignoreCase = true)) return@Listener
            scope.launch {
                val fee = d.optInt("fee", 0)
                requestFee = fee
                SparksState.apply(d.optInt("balance", SparksState.balance))
                dropLastLocal()
                paidNotice = if (d.optString("reason") == "insufficient") insufficientText()
                else "@$recipient now charges ${formatSparks(fee)} Sparks for message requests. Send your message again to see the price."
            }
        }
        val sparksBalanceListener = io.socket.emitter.Emitter.Listener { args ->
            val d = args.firstOrNull() as? JSONObject ?: return@Listener
            scope.launch { SparksState.apply(d.optInt("balance", SparksState.balance)) }
        }

        s.on("live_location", liveLocationListener)
        s.on("live_location_stop", liveLocationStopListener)
        s.on("new_message", newMessageListener)
        s.on("paid_message_required", paidRequiredListener)
        s.on("sparks_balance", sparksBalanceListener)
        s.on("user_typing", typingListener)
        s.on("user_stop_typing", stopTypingListener)
        s.on("message_edited", editedListener)
        s.on("message_deleted", deletedListener)
        s.on("presence_update", presenceListener)
        s.on("messages_read", messagesReadListener)
        s.on("message_reaction", reactionListener)
        s.on("poll_updated", pollListener)
        s.on("event_updated", eventListener)
        s.on("posts_viewed", postsViewedListener)
        s.on("post_meta", postMetaListener)
        s.on("channel_settings_updated", channelSettingsListener)
        s.on("new_comment", newCommentListener)
        s.on("comment_deleted", commentDeletedListener)
        // The peer changed the timer. Nothing to re-fetch: the server also
        // writes a system message, which arrives through new_message.
        val disappearingListener = io.socket.emitter.Emitter.Listener { args ->
            val d = args.firstOrNull() as? JSONObject ?: return@Listener
            val forThis = if (isGroup || secretChatId != null) {
                d.optString("chatId") == (groupId ?: secretChatId)
            } else {
                d.optString("peer").equals(recipient, ignoreCase = true) ||
                    d.optString("chatId") == chatId
            }
            if (!forThis) return@Listener
            val ttl = d.optLong("ttlMs", 0L)
            scope.launch { disappearingTtlMs = ttl }
        }
        // The sweeper removed messages server-side. Drop them from the thread on
        // screen too — otherwise a chat left open keeps showing text that no
        // longer exists anywhere, which is the opposite of the guarantee.
        val expiredListener = io.socket.emitter.Emitter.Listener { args ->
            val d = args.firstOrNull() as? JSONObject ?: return@Listener
            val arr = d.optJSONArray("ids") ?: return@Listener
            val gone = buildSet { for (i in 0 until arr.length()) add(arr.optString(i)) }
            if (gone.isEmpty()) return@Listener
            scope.launch {
                messages = messages.filterNot { it.id in gone }
            }
        }
        // The owner's pending join requests changed (a new one, or one settled
        // on another device). The event carries the whole current list.
        val joinRequestsListener = io.socket.emitter.Emitter.Listener { args ->
            val d = args.firstOrNull() as? JSONObject ?: return@Listener
            if (groupId == null || d.optString("groupId") != groupId) return@Listener
            val arr = d.optJSONArray("requests") ?: return@Listener
            val list = (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }.map { o ->
                NetworkModule.MemberRequest(
                    username = o.optString("username"),
                    name = o.optString("name"),
                    avatar = if (o.isNull("avatar")) null else o.optString("avatar").ifBlank { null },
                    requestedAt = o.optString("requestedAt")
                )
            }
            scope.launch { joinRequests = list }
        }
        s.on("group_join_requests", joinRequestsListener)
        // The owner changed a setting (send permission, slow mode, banned
        // words, pinning). Only full-detail payloads carry these fields; the
        // roster-only group_updated events are ignored here.
        val groupUpdatedListener = io.socket.emitter.Emitter.Listener { args ->
            val d = args.firstOrNull() as? JSONObject ?: return@Listener
            if (groupId == null || d.optString("id") != groupId || !d.has("sendPermission")) return@Listener
            val kw = d.optJSONArray("bannedKeywords")
            scope.launch {
                groupSendPermission = d.optString("sendPermission", "all")
                groupSlowModeSeconds = d.optInt("slowModeSeconds", 0)
                groupOnlyOwnerPins = d.optBoolean("onlyOwnerPins", false)
                groupPinnedMessageId = if (d.isNull("pinnedMessageId")) null else d.optString("pinnedMessageId").ifBlank { null }
                if (kw != null) groupBannedKeywords = (0 until kw.length()).map { kw.optString(it) }
            }
        }
        // The server refused something we sent: take back the optimistic
        // bubble (it will never be echoed) and say why.
        val sendRejectedListener = io.socket.emitter.Emitter.Listener { args ->
            val d = args.firstOrNull() as? JSONObject ?: return@Listener
            if (groupId == null || d.optString("chatId") != groupId) return@Listener
            val reason = d.optString("reason")
            scope.launch {
                if (reason == "owner_only" || reason == "slow_mode") {
                    val idx = messages.indexOfLast { it.id.startsWith("local-") && it.isFromMe }
                    if (idx >= 0) messages = messages.toMutableList().also { it.removeAt(idx) }
                }
                val msg = when (reason) {
                    "owner_only" -> "Only the owner can send messages here"
                    "slow_mode" -> "Slow mode is on — try again in ${((d.optLong("retryInMs", 0L) + 999) / 1000).coerceAtLeast(1)}s"
                    "pin_owner_only" -> "Only the owner can pin messages here"
                    else -> "Couldn't send that"
                }
                android.widget.Toast.makeText(context, msg, android.widget.Toast.LENGTH_SHORT).show()
            }
        }
        val pinnedListener = io.socket.emitter.Emitter.Listener { args ->
            val d = args.firstOrNull() as? JSONObject ?: return@Listener
            if (groupId == null || d.optString("chatId") != groupId) return@Listener
            val id = if (d.isNull("messageId")) null else d.optString("messageId").ifBlank { null }
            scope.launch { groupPinnedMessageId = id }
        }
        s.on("group_updated", groupUpdatedListener)
        s.on("send_rejected", sendRejectedListener)
        s.on("message_pinned", pinnedListener)
        s.on("disappearing_changed", disappearingListener)
        s.on("messages_expired", expiredListener)
        s.on("secret_request", secretRequestListener)
        s.on("secret_request_sent", secretSentListener)
        s.on("secret_approved", secretApprovedListener)
        s.on("secret_declined", secretClearedListener)
        s.on("secret_off", secretClearedListener)
        // The socket is owned by NetworkModule's cache; we just connect (no-op if already up).
        if (!s.connected()) s.connect()

        // On chat open, immediately mark all unread messages from this peer as read.
        emitDisappearSeen(s, disappearingTtlMs, groupId ?: secretChatId, recipient)
        if (!isGroup && ChatSettings.readReceipts) s.emit("mark_read", JSONObject().apply { put("peer", recipient) })

        onDispose {
            s.off("live_location", liveLocationListener)
            s.off("live_location_stop", liveLocationStopListener)
            s.off("new_message", newMessageListener)
            s.off("paid_message_required", paidRequiredListener)
            s.off("sparks_balance", sparksBalanceListener)
            s.off("user_typing", typingListener)
            s.off("user_stop_typing", stopTypingListener)
            s.off("message_edited", editedListener)
            s.off("message_deleted", deletedListener)
            s.off("presence_update", presenceListener)
            s.off("messages_read", messagesReadListener)
            s.off("message_reaction", reactionListener)
            s.off("poll_updated", pollListener)
            s.off("event_updated", eventListener)
            s.off("posts_viewed", postsViewedListener)
            s.off("post_meta", postMetaListener)
            s.off("channel_settings_updated", channelSettingsListener)
            s.off("group_join_requests", joinRequestsListener)
            s.off("group_updated", groupUpdatedListener)
            s.off("send_rejected", sendRejectedListener)
            s.off("message_pinned", pinnedListener)
            s.off("disappearing_changed", disappearingListener)
            s.off("messages_expired", expiredListener)
            s.off("new_comment", newCommentListener)
            s.off("comment_deleted", commentDeletedListener)
            s.off("secret_request", secretRequestListener)
            s.off("secret_request_sent", secretSentListener)
            s.off("secret_approved", secretApprovedListener)
            s.off("secret_declined", secretClearedListener)
            s.off("secret_off", secretClearedListener)
            // Don't disconnect — other screens (incoming-call listener in MainActivity) share this socket.
        }
    }

    // ── Channel post view tracking: report each visible post once ──
    val reportedViews = remember(groupId) { mutableSetOf<String>() }
    LaunchedEffect(messages, chatIsChannel) {
        if (!chatIsChannel || isComments) return@LaunchedEffect
        val fresh = messages.filter { !it.isDeleted && it.id !in reportedViews }.map { it.id }
        if (fresh.isEmpty()) return@LaunchedEffect
        reportedViews.addAll(fresh)
        val arr = org.json.JSONArray().apply { fresh.forEach { put(it) } }
        socket?.emit("view_posts", JSONObject().apply { put("chatId", groupId); put("messageIds", arr) })
    }

    // ── Channel post interaction callbacks ──
    val channelReact: (ChatMessage, String) -> Unit = react@{ m, emoji ->
        val meLc = user.username.lowercase()
        val mine = myReactionOf(m.reactions, user.username)
        val next = if (mine == emoji) "" else emoji
        // Optimistic: clear me from every emoji, then add my new one.
        val nr = LinkedHashMap<String, List<String>>()
        m.reactions.forEach { (k, users) ->
            val filtered = users.filter { it.lowercase() != meLc }
            if (filtered.isNotEmpty()) nr[k] = filtered
        }
        if (next.isNotEmpty()) nr[next] = (nr[next] ?: emptyList()) + user.username
        messages = messages.map { if (it.id == m.id) it.copy(reactions = nr) else it }
        socket?.emit("react_message", JSONObject().apply { put("messageId", m.id); put("emoji", next) })
    }
    val channelVote: (ChatMessage, Int) -> Unit = { m, idx ->
        socket?.emit("vote_poll", JSONObject().apply { put("messageId", m.id); put("optionIndex", idx) })
    }
    val channelPostUi = ChannelPostUi(
        currentUser = user.username,
        channelName = channelTitle.ifBlank { groupName ?: recipient },
        reactionsOn = channelReactionsOn,
        commentsOn = channelCommentsOn,
        onReact = channelReact,
        onVote = channelVote,
        onOpenComments = { commentsForPost = it }
    )

    // Throttle typing events to ~3/sec, and emit stop_typing when input goes quiet.
    var lastTypingEmit by remember { mutableLongStateOf(0L) }
    LaunchedEffect(textInput) {
        if (textInput.isBlank()) {
            socket?.emit("stop_typing", JSONObject().apply {
                put("sender", user.username)
                put("recipient", recipient)
            })
            return@LaunchedEffect
        }
        delay(2_000) // if user keeps typing, this gets cancelled and re-launched
        socket?.emit("stop_typing", JSONObject().apply {
            put("sender", user.username)
            put("recipient", recipient)
        })
    }

    // ═══════════════ CHAT BACKGROUND ═══════════════
    // The user's chosen colour, their photo, or the plain page.

    // Chat-scoped capture backdrop. The chrome (header chevron, +, jump-to-bottom,
    // input bar) reads from THIS instead of `masterBackdrop` so the liquid-glass
    // refraction operates on the actual chat content (gradient + icons + bubbles)
    // sitting underneath the chrome — `masterBackdrop` only captures the global
    // app layer, which was just plain white behind the chat and gave the glass
    // nothing interesting to bend. The capture happens in the inner Box marked
    // with `.glassSource(chatContentBackdrop)` below.
    val chatContentBackdrop = rememberGlassBackdrop()
    // The chat's full height, measured before the keyboard inset: a photo
    // wallpaper keeps this size, so the keyboard covers it instead of
    // re-cropping it. Only ever read while drawing.
    var chatFullHeight by remember { mutableIntStateOf(0) }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .onSizeChanged { chatFullHeight = it.height }
            // ── UNIFIED IME HANDLING ──
            // imePadding lives at the OUTER chat container so every layer
            // inside (messages, picker, footer, jump-to-bottom) shares the
            // exact same keyboard inset and can't drift against each other.
            // It is applied UNCONDITIONALLY: the input bar must stay docked
            // above the keyboard even while the list is being scrolled, and
            // the open-keyboard scroll-to-bottom only lands correctly when
            // the inset is already in effect. (It was previously gated off
            // during scroll, which dropped the bar under the keyboard and
            // left the last messages hidden behind it.)
            .imePadding()
    ) {
        // === CAPTURE LAYER: white surface + tiled pattern + messages ===
        // Everything painted inside this Box is what the liquid-glass
        // chrome bends. Order: background(white) paints first,
        // drawBehind(tile) paints next on top of the white, then
        // children (messages) draw above. layerBackdrop captures all
        // of it for the chrome's refraction.
        // Chat wallpaper (Chat Settings → Chat wallpaper): "" = the plain page;
        // "#RRGGBB" = a solid colour; a file path = a custom photo.
        val wp = ChatSettings.wallpaper
        val wallpaperColor = remember(wp) {
            if (wp.startsWith("#")) runCatching { Color(android.graphics.Color.parseColor(wp)) }.getOrNull() else null
        }
        val wallpaperIsPhoto = ChatPhotoWallpaper.isPhoto(wp)
        if (wallpaperIsPhoto) {
            // Normally already decoded by HomeScreen; this only covers a chat opened first.
            val ctx = LocalContext.current
            LaunchedEffect(wp) { ChatPhotoWallpaper.load(ctx, wp) }
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                // the source first: what it records is what is drawn after it, the
                // page's colour included (painted before it, the glass never saw it)
                .glassSource(chatContentBackdrop)
        ) {
        // The wallpaper, as its own layer. Still inside the capture box, so the
        // chrome's glass sees it exactly as before. Its own function: ChatScreen is at
        // the JVM's method-size limit.
        // The aura holds still while the chat slides open and while the list moves.
        var auraSettled by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) { delay(700); auraSettled = true }
        ChatWallpaperLayer(
            wallpaperColor, wallpaperIsPhoto, wp == ChatSettings.WALLPAPER_DOODLE, { chatFullHeight }, offlineChat.mode,
            if (isGroup) (groupName ?: recipient) else recipient, if (isGroup) groupAvatarState else recipientAvatar,
            auraDrift = auraSettled && !listState.isScrollInProgress)

        // ═══════════════ MESSAGES LAYER ═══════════════
        // Push the chat content up by the emoji sheet height. IME
        // padding is suppressed while the picker is open — the
        // picker is acting AS the keyboard, so stacking the real
        // IME inset on top of it makes everything fly up when the
        // search bar inside the picker is tapped.
        // Same inset ordering the footer uses below — outermost is
        // fillMaxSize, then conditional imePadding (only when our
        // composer field actually opened the keyboard), then the
        // picker lift (which uses the same animated
        // emojiSheetHeight value so messages and footer stay in
        // lockstep), then navigationBarsPadding innermost so the
        // chat content never extends under the system nav / gesture
        // bar regardless of what else is going on.
        // imePadding handled at the outer container — see top of
        // ChatScreen Box. Messages only need to make room for the
        // picker + nav inset here.
        val messagesModifier = Modifier
            .fillMaxSize()
            .padding(bottom = emojiSheetHeight)
            .navigationBarsPadding()
        Box(modifier = messagesModifier) {
            // Compute group flags + last-own index ONCE per messages-list change instead
            // of recomputing inside every item. Stored as a parallel array keyed by index;
            // each item just looks up its precomputed flags.
            val flags = remember(messages) {
                val lastOwnIdx = messages.indexOfLast { it.isFromMe && !it.isDeleted }
                val lastReadOwnIdx = messages.indexOfLast { it.isFromMe && !it.isDeleted && it.readAt != null }
                Array(messages.size) { i ->
                    val cur = messages[i]
                    val prev = messages.getOrNull(i - 1)
                    val next = messages.getOrNull(i + 1)
                    BubbleFlags(
                        isGroupStart = prev == null || !prev.sender.equals(cur.sender, ignoreCase = true),
                        isGroupEnd = next == null || !next.sender.equals(cur.sender, ignoreCase = true),
                        isLastOwn = cur.isFromMe && !cur.isDeleted && i == lastOwnIdx,
                        isLastReadAnchor = cur.isFromMe && !cur.isDeleted && i == lastReadOwnIdx && i != lastOwnIdx
                    )
                }
            }
            // Smooth fade-in once the initial snap-to-bottom lands. Hard 0 → 1
            // looked abrupt because the bubbles popped into view all at once;
            // a 240ms ease ramps them up without revealing the "scrolled to top
            // of 20 messages" frame that would otherwise leak through.
            val chatAlpha by animateFloatAsState(
                targetValue = if (initialScrollDone) 1f else 0f,
                animationSpec = tween(durationMillis = 240, easing = FastOutSlowInEasing),
                label = "chat-open-fade"
            )
            // Event rows in the list resolve their event through this rather
            // than carrying a copy, so a card stays current as RSVPs land.
            androidx.compose.runtime.CompositionLocalProvider(
                LocalBotCommand provides botChat.commandOrNull(),
                LocalEventLookup provides EventLookup(
                    find = { id -> groupEvents.firstOrNull { it.id == id } },
                    open = { id -> openEventId = id },
                    // Answer the host's question right on the card: shown at once,
                    // confirmed by the server, rolled back if it refuses. A button
                    // meaning "participating" in an event with a group alarm says
                    // so, with OK / Manage / Turn off.
                    answer = { id, q, picks ->
                        val gid = groupId
                        val before = groupEvents.firstOrNull { it.id == id }
                        if (gid != null && before != null) {
                            val next = before.withAnswer(user.username, q, picks)
                            groupEvents = groupEvents.map { if (it.id == id) next else it }
                            if (next.alarm != null && next.isParticipating(user.username) && !before.isParticipating(user.username)) {
                                eventNotice = id
                            }
                            eventAnswerJob[0] = scope.launch {
                                val d = NetworkModule.answerEventQuestion(gid, id, q.id, picks)
                                if (d != null) groupEvents = d.events
                                else {
                                    groupEvents = groupEvents.map { if (it.id == id) before else it }
                                    if (eventNotice == id) eventNotice = null
                                    android.widget.Toast.makeText(context, "Couldn't save your answer", android.widget.Toast.LENGTH_SHORT).show()
                                }
                            }
                        }
                    },
                    loaded = groupEventsLoaded
                )
            ) {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxSize()
                    // The thread rides up with the finger. graphicsLayer rather
                    // than offset(): this runs on every frame of a drag and a
                    // translation costs no relayout, where a padding or offset
                    // change would re-measure the whole list.
                    .graphicsLayer { translationY = -pullPx }
                    // Leftover drag past the newest message arms the timer.
                    // nestedScroll rather than a pointerInput on top: the list
                    // must keep every gesture it can still use, and only what
                    // it cannot consume falls through here.
                    .nestedScroll(disappearingPull)
                    .alpha(chatAlpha),
                contentPadding = PaddingValues(
                    // Channels/comments have no big header pill to clear, so the
                    // first post/pill sits much closer to the top.
                    top = (if (chatIsChannel || isComments) 112.dp else 175.dp) + LocalCallBannerSpace.current + 8.dp +
                        (if (isGroup && groupEventBanner != null && !eventBannerDismissed && !isComments) 74.dp else 0.dp) +
                        (if (joinRequests.isNotEmpty()) 160.dp else 0.dp) +
                        (if (isGroup && groupPinnedMessageId != null && !isComments) 58.dp else 0.dp),
                    bottom = richBarClearance(120.dp) + (if (offlineChat.mode) 72.dp else 0.dp), start = 16.dp, end = 16.dp
                ),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                // === E2E PROVENANCE BANNER ===
                // Anchored at the absolute start of the conversation — only
                // emitted once we've confirmed there's nothing older to fetch
                // (`!hasMoreHistory`) and we're not mid-paginate
                // (`!isLoadingMore`). That way scrolling up to trigger a load
                // doesn't flash the banner between page boundaries; it
                // appears exactly when the user has actually reached the
                // beginning of the chat.
                // Comments + channels are plaintext broadcasts — no E2E card.
                // Channels get a "Channel created" service pill at the top instead.
                val bot = botChat.info
                if (bot != null) {
                    item(key = "bot-intro") { BotIntro(bot, showDescription = messages.isEmpty()) }
                } else if (!hasMoreHistory && !isLoadingMore && !isComments && !chatIsChannel) {
                    item(key = "e2e-banner") {
                        E2EBanner()
                    }
                }
                if (!hasMoreHistory && !isLoadingMore && chatIsChannel && !isComments) {
                    item(key = "channel-created") {
                        ServicePill(
                            time = channelCreatedTime,
                            text = "Channel \"${channelTitle.ifBlank { groupName ?: recipient }}\" was created"
                        )
                    }
                }
                itemsIndexed(
                    messages,
                    // Resolve to the original local-id when one exists so the
                    // optimistic→server id swap doesn't change a row's key.
                    key = { _, m -> localIdMap[m.id] ?: m.id }
                ) { index, msg ->
                    // The post being discussed leads its comments thread as a
                    // dramatic pinned card, not a regular bubble.
                    if (isComments && msg.id == commentsFor?.id) {
                        PinnedChannelPostCard(
                            msg = msg,
                            channelName = channelTitle,
                            currentUser = user.username,
                            onVote = channelVote,
                            onReact = channelReact,
                            onImageOpen = { url, _ -> openMediaAt(url) },
                            onVideoOpen = { url, _, _ -> openMediaAt(url) }
                        )
                        return@itemsIndexed
                    }
                    // ── Channel feed post: standalone bubble + inactivity time
                    // pill. Broadcast posts skip the reply/selection/drag
                    // machinery (viewers just read + react); the owner still
                    // gets the context menu via onSetMenu (delete, etc.).
                    if (chatIsChannel && !isComments) {
                        // Service events (rename, etc.) render as centered pills.
                        val svc = channelServiceText(msg.text)
                        if (svc != null) {
                            ServicePill(time = serviceTimeLabel(msg.timestamp), text = svc)
                            return@itemsIndexed
                        }
                        val prevTs = messages.getOrNull(index - 1)?.timestamp
                        val gapMin = if (prevTs != null) {
                            val a = parseIsoMs(prevTs); val b = parseIsoMs(msg.timestamp)
                            if (a != null && b != null) (b - a) / 60_000L else Long.MAX_VALUE
                        } else Long.MAX_VALUE
                        Column(modifier = Modifier.fillMaxWidth()) {
                            // Posts not published within 3 min of the previous one
                            // get a centered time pill above them (Telegram style).
                            if (gapMin > 3) {
                                ServicePill(time = serviceTimeLabel(msg.timestamp), text = "")
                            }
                            BubbleSlot(
                                msg = msg,
                                flags = BubbleFlags(true, true, false),
                                contextMenuMessage = contextMenuMessage,
                                masterBackdrop = masterBackdrop,
                                onSetReply = {},
                                onSetMenu = { m, r -> contextMenuMessage = m; menuAnchorRect = r },
                                onRowBoundsChanged = { id, r -> rowBoundsInRoot[id] = r },
                                onImageOpen = { url, _ -> openMediaAt(url) },
                                onVideoOpen = { url, _, _ -> openMediaAt(url) },
                                channelUi = channelPostUi,
                                currentUser = user.username,
                                onReactMsg = { m, e -> channelReact(m, e) }
                            )
                        }
                        return@itemsIndexed
                    }
                    // Server notices ("… enabled disappearing messages for 1 day")
                    // are about the conversation, not part of it, so they read as
                    // a centred pill rather than as somebody's bubble.
                    if (msg.system != null) {
                        // Empty `time`: a notice is not a time marker, and
                        // passing the timestamp printed a stray clock above the
                        // pill that no other centred notice has.
                        ServicePill(time = "", text = systemNoticeText(msg))
                        return@itemsIndexed
                    }
                    // Inactivity gap since the previous message gets a small centered
                    // time pill above this one (e.g. "18:33") — same as the web client.
                    val prevMsgTs = messages.getOrNull(index - 1)?.timestamp
                    val gapMinutes = if (prevMsgTs != null) {
                        val a = parseIsoMs(prevMsgTs); val b = parseIsoMs(msg.timestamp)
                        if (a != null && b != null) (b - a) / 60_000L else Long.MAX_VALUE
                    } else Long.MAX_VALUE
                    if (gapMinutes >= 5) {
                        ServicePill(time = serviceTimeLabel(msg.timestamp), text = "")
                    }
                    val f0 = flags.getOrNull(index) ?: BubbleFlags(true, true, false)
                    // Comments have no delivery/read pipeline — suppress the
                    // "Delivered"/"Read" status label under own bubbles.
                    // Channel posts are each a standalone bubble — force
                    // group-start (name shows) + group-end (tail shows) on every one.
                    val f = when {
                        chatIsChannel && !isComments -> BubbleFlags(true, true, false)
                        isComments -> f0.copy(isLastOwn = false, isLastReadAnchor = false)
                        else -> f0
                    }
                    // Neighbour selection state — drives the "orphan corners"
                    // rounding on the selection tint. A selected row whose
                    // neighbour above is ALSO selected has a flat top so they
                    // merge into one continuous block; a selected row with an
                    // unselected (or missing) neighbour above gets a fully
                    // rounded top edge. Same logic for the bottom.
                    val selectedAbove = index > 0 && messages[index - 1].id in selectedIds
                    val selectedBelow = index < messages.size - 1 && messages[index + 1].id in selectedIds
                    // Hide this bubble's avatar when:
                    //  1. It's the visual end of an incoming group (would
                    //     normally show the avatar), AND
                    //  2. The same sender has an active typing bubble
                    //     directly below it. The typing bubble carries
                    //     its own avatar — we don't want two stacked.
                    // Channels hide the per-post owner avatar entirely — the
                    // channel identity lives in the colored name line instead.
                    val suppressAvatarHere = (chatIsChannel && !isComments) ||
                        (!msg.isFromMe && f.isGroupEnd &&
                            typingUsers.keys.any { it.equals(msg.sender, ignoreCase = true) })
                    // Entry animation only for messages the user just sent. The vast majority
                    // of bubbles never animate, so render them DIRECTLY without an
                    // AnimatedVisibility wrapper — the wrapper has real per-item composition
                    // overhead that adds up across a long chat and makes scroll feel chunky.
                    //
                    // CRITICAL: capture the flag ONCE at first composition. Reading the
                    // mutable set on every recomposition was killing the animation —
                    // `LaunchedEffect` flipped `visible = true` AND removed the id from
                    // the set in the same coroutine; the resulting recomposition then
                    // re-evaluated `shouldAnimate = msg.id in animateOnEntry` → false,
                    // swapped the AnimatedVisibility wrapper out for a bare BubbleSlot,
                    // and the enter transition died before its first frame.
                    // Stable `remember` — no key on msg.id. When the server echo
                    // swaps the message's id at this slot, this remember keeps
                    // its captured value so the animation doesn't restart.
                    // Reduce motion (Personalization) → bubbles appear without
                    // the scale/slide/fade entry.
                    val shouldAnimate = remember { msg.id in animateOnEntry && !AppTheme.motionReduced }
                    val shouldPaginationFade = remember { msg.id in paginationFadeIds }
                    val shouldFadeIn = remember { msg.id in fadeInOnEntry && !AppTheme.motionReduced }
                    if (shouldFadeIn) {
                        // Incoming-after-typing path: pure alpha fade
                        // 0 → 1 over 250 ms, no scale and no slide,
                        // so the bubble feels like it materialised in
                        // place where the typing bubble just was.
                        val anim = remember {
                            androidx.compose.animation.core.Animatable(0f)
                        }
                        LaunchedEffect(Unit) {
                            anim.animateTo(
                                targetValue = 1f,
                                animationSpec = androidx.compose.animation.core.tween(
                                    durationMillis = 250
                                )
                            )
                            // Drop the id once we've finished animating
                            // so the set doesn't grow unbounded across
                            // a long session.
                            fadeInOnEntry.remove(msg.id)
                        }
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .graphicsLayer { alpha = anim.value }
                        ) {
                            BubbleSlot(
                                msg = msg, flags = f, contextMenuMessage = contextMenuMessage,
                                masterBackdrop = masterBackdrop,
                                selectionMode = selectionMode,
                                isSelected = msg.id in selectedIds,
                                selectedAbove = selectedAbove,
                                selectedBelow = selectedBelow,
                                suppressAvatar = suppressAvatarHere,
                                showSenderName = isGroup,
                                senderAvatar = memberAvatars[msg.sender.lowercase()],
                                onSetReply = { replyingTo = it; editingMessage = null },
                                onSetMenu = { m, r -> contextMenuMessage = m; menuAnchorRect = r },
                                onLongPressSelect = { selectedIds = selectedIds + msg.id },
                                onDragExtendY = extendSelection,
                                onDragEnd = endDrag,
                                onTapInSelectionMode = { tapped, rect ->
                                    if (tapped.id in selectedIds) {
                                        selectionMenuMessage = tapped
                                        menuAnchorRect = rect
                                    } else {
                                        selectedIds = selectedIds + tapped.id
                                    }
                                },
                                onToggleSelection = { tapped ->
                                    selectedIds = if (tapped.id in selectedIds)
                                        selectedIds - tapped.id else selectedIds + tapped.id
                                },
                                onRowBoundsChanged = { id, r -> rowBoundsInRoot[id] = r },
                                onImageOpen = { url, _ -> openMediaAt(url) },
                                onVideoOpen = { url, _, _ -> openMediaAt(url) },
                                channelUi = if (chatIsChannel && !isComments) channelPostUi else null,
                                currentUser = user.username,
                                onReactMsg = { m, e -> channelReact(m, e) }
                            )
                        }
                        return@itemsIndexed
                    }
                    if (!shouldAnimate && !shouldPaginationFade) {
                        BubbleSlot(
                            msg = msg, flags = f, contextMenuMessage = contextMenuMessage,
                            masterBackdrop = masterBackdrop,
                            selectionMode = selectionMode,
                            isSelected = msg.id in selectedIds,
                            selectedAbove = selectedAbove,
                            selectedBelow = selectedBelow,
                            suppressAvatar = suppressAvatarHere,
                            showSenderName = isGroup,
                            senderAvatar = memberAvatars[msg.sender.lowercase()],
                            onSetReply = { replyingTo = it; editingMessage = null },
                            onSetMenu = { m, r -> contextMenuMessage = m; menuAnchorRect = r },
                            onLongPressSelect = { selectedIds = selectedIds + msg.id },
                            onDragExtendY = extendSelection,
                            onDragEnd = endDrag,
                            onTapInSelectionMode = { tapped, rect ->
                                if (tapped.id in selectedIds) {
                                    selectionMenuMessage = tapped
                                    menuAnchorRect = rect
                                } else {
                                    selectedIds = selectedIds + tapped.id
                                }
                            },
                            onToggleSelection = { tapped ->
                                selectedIds = if (tapped.id in selectedIds)
                                    selectedIds - tapped.id else selectedIds + tapped.id
                            },
                            onRowBoundsChanged = { id, r -> rowBoundsInRoot[id] = r },
                            onImageOpen = { url, _ -> openMediaAt(url) },
                            onVideoOpen = { url, _, _ -> openMediaAt(url) },
                            channelUi = if (chatIsChannel && !isComments) channelPostUi else null,
                            currentUser = user.username,
                            onReactMsg = { m, e -> channelReact(m, e) }
                        )
                        return@itemsIndexed
                    }
                    // Pagination fade-in path: simple 250ms alpha sweep, no
                    // scale or translation — those would jostle the layout
                    // and undo the carefully-restored scroll anchor.
                    if (shouldPaginationFade && !shouldAnimate) {
                        val fadeAnim = remember {
                            androidx.compose.animation.core.Animatable(0f)
                        }
                        LaunchedEffect(Unit) {
                            fadeAnim.animateTo(
                                targetValue = 1f,
                                animationSpec = androidx.compose.animation.core.tween(
                                    durationMillis = 280,
                                    easing = FastOutSlowInEasing
                                )
                            )
                            paginationFadeIds.remove(msg.id)
                        }
                        Box(
                            modifier = Modifier.graphicsLayer { alpha = fadeAnim.value }
                        ) {
                            BubbleSlot(
                                msg = msg, flags = f, contextMenuMessage = contextMenuMessage,
                                masterBackdrop = masterBackdrop,
                                selectionMode = selectionMode,
                                isSelected = msg.id in selectedIds,
                                selectedAbove = selectedAbove,
                                selectedBelow = selectedBelow,
                                suppressAvatar = suppressAvatarHere,
                                showSenderName = isGroup,
                                senderAvatar = memberAvatars[msg.sender.lowercase()],
                                onSetReply = { replyingTo = it; editingMessage = null },
                                onSetMenu = { m, r -> contextMenuMessage = m; menuAnchorRect = r },
                                onLongPressSelect = { selectedIds = selectedIds + msg.id },
                                onDragExtendY = extendSelection,
                                onDragEnd = endDrag,
                                onTapInSelectionMode = { tapped, rect ->
                                    if (tapped.id in selectedIds) {
                                        selectionMenuMessage = tapped
                                        menuAnchorRect = rect
                                    } else {
                                        selectedIds = selectedIds + tapped.id
                                    }
                                },
                                onToggleSelection = { tapped ->
                                    selectedIds = if (tapped.id in selectedIds)
                                        selectedIds - tapped.id else selectedIds + tapped.id
                                },
                                onRowBoundsChanged = { id, r -> rowBoundsInRoot[id] = r },
                                onImageOpen = { url, _ -> openMediaAt(url) },
                                onVideoOpen = { url, _, _ -> openMediaAt(url) },
                                channelUi = if (chatIsChannel && !isComments) channelPostUi else null,
                                currentUser = user.username,
                                onReactMsg = { m, e -> channelReact(m, e) }
                            )
                        }
                        return@itemsIndexed
                    }
                    // Drive the entry animation directly with an Animatable +
                    // graphicsLayer. The previous AnimatedVisibility approach
                    // was getting clobbered by something between the LazyColumn
                    // measure pass and the local-*→server-id key swap — the
                    // bubble would render at its final state on the very first
                    // frame. graphicsLayer is a paint-only modifier, so layout
                    // is stable from frame one and only the visual properties
                    // (scale, alpha, vertical translation) interpolate over
                    // 700ms. FastOutSlowInEasing reads as "bubble launches up
                    // from the input bar and settles" — accelerates into the
                    // travel, decelerates into rest.
                    val anim = remember {
                        androidx.compose.animation.core.Animatable(0f)
                    }
                    val slidePx = with(density) { 110.dp.toPx() }
                    LaunchedEffect(Unit) {
                        // Don't strip the id from animateOnEntry here. The server
                        // echo of a self-sent message arrives within ~50ms on a
                        // warm socket — if we remove first, mergeMessage's
                        // local-*→server-id transfer logic finds an empty set,
                        // can't hand off the flag, and the freshly-mounted
                        // server-id bubble composes with shouldAnimate=false
                        // and snaps. That's why the very first message after
                        // app start animated (cold echo) but every subsequent
                        // send was instant.
                        //
                        // `shouldAnimate` above is captured once via
                        // `remember(msg.id)`, so leaving the id in the set
                        // doesn't re-trigger anything. The set is scoped to
                        // `recipient` (cleared on chat exit), so it can't grow
                        // beyond a session's sends.
                        anim.animateTo(
                            targetValue = 1f,
                            animationSpec = androidx.compose.animation.core.tween(
                                durationMillis = 250,
                                easing = FastOutSlowInEasing
                            )
                        )
                    }
                    val p = anim.value
                    val pivotX = if (msg.isFromMe) 1f else 0f
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .graphicsLayer {
                                val scale = 1.4f + (1f - 1.4f) * p
                                scaleX = scale
                                scaleY = scale
                                alpha = p.coerceIn(0f, 1f)
                                translationY = slidePx * (1f - p)
                                transformOrigin = androidx.compose.ui.graphics.TransformOrigin(pivotX, 1f)
                            }
                    ) {
                        BubbleSlot(
                            msg = msg, flags = f, contextMenuMessage = contextMenuMessage,
                            masterBackdrop = masterBackdrop,
                            selectionMode = selectionMode,
                            isSelected = msg.id in selectedIds,
                            selectedAbove = selectedAbove,
                            selectedBelow = selectedBelow,
                            suppressAvatar = suppressAvatarHere,
                            showSenderName = isGroup,
                            senderAvatar = memberAvatars[msg.sender.lowercase()],
                            onSetReply = { replyingTo = it; editingMessage = null },
                            onSetMenu = { m, r -> contextMenuMessage = m; menuAnchorRect = r },
                            onLongPressSelect = { selectedIds = selectedIds + msg.id },
                            onDragExtendY = extendSelection,
                            onDragEnd = endDrag,
                            onTapInSelectionMode = { tapped, rect ->
                                if (tapped.id in selectedIds) {
                                    selectionMenuMessage = tapped
                                    menuAnchorRect = rect
                                } else {
                                    selectedIds = selectedIds + tapped.id
                                }
                            },
                            onToggleSelection = { tapped ->
                                selectedIds = if (tapped.id in selectedIds)
                                    selectedIds - tapped.id else selectedIds + tapped.id
                            },
                            onRowBoundsChanged = { id, r -> rowBoundsInRoot[id] = r },
                            onImageOpen = { url, _ -> openMediaAt(url) },
                            onVideoOpen = { url, _, _ -> openMediaAt(url) },
                            channelUi = if (chatIsChannel && !isComments) channelPostUi else null,
                            currentUser = user.username,
                            onReactMsg = { m, e -> channelReact(m, e) }
                        )
                    }
                }

                // ── Channel FOMO preview: five fake posts at the feed's tail ──
                // (Settings → Tests). Photo, long text, downloadable file,
                // music, hype — with huge reaction/view/comment counts.
                if (FomoState.channelEnabled && chatIsChannel && !isComments) {
                    itemsIndexed(FomoState.fakeChannelPosts, key = { _, m -> m.id }) { i, fake ->
                        val prevTs = FomoState.fakeChannelPosts.getOrNull(i - 1)?.timestamp
                        val gapMin = if (prevTs != null) {
                            val a = parseIsoMs(prevTs); val b = parseIsoMs(fake.timestamp)
                            if (a != null && b != null) (b - a) / 60_000L else Long.MAX_VALUE
                        } else Long.MAX_VALUE
                        Column(modifier = Modifier.fillMaxWidth()) {
                            if (gapMin > 3) ServicePill(time = serviceTimeLabel(fake.timestamp), text = "")
                            BubbleSlot(
                                msg = fake,
                                flags = BubbleFlags(true, true, false),
                                contextMenuMessage = contextMenuMessage,
                                masterBackdrop = masterBackdrop,
                                onSetReply = {},
                                onSetMenu = { m, r -> contextMenuMessage = m; menuAnchorRect = r },
                                onImageOpen = { url, _ -> openMediaAt(url) },
                                onVideoOpen = { url, _, _ -> openMediaAt(url) },
                                channelUi = channelPostUi,
                                currentUser = user.username,
                                onReactMsg = { m, e -> channelReact(m, e) }
                            )
                        }
                    }
                }

                // The served device lists don't match the public key log: the
                // one case where the SERVER is the suspect. Said plainly.
                if (securityInfo?.logOk == false) {
                    item(key = "security-kt-mismatch") {
                        SecurityChangedNotice(
                            peer = recipient,
                            wasVerified = true,
                            onVerify = { showSecurityCode = true },
                            onDismiss = {},
                            textOverride = "@${recipient.lowercase()}'s devices don't match Alline's public key log — don't send anything private until you've compared security codes"
                        )
                    }
                }
                securityNotice?.let { n ->
                    item(key = "security-changed") {
                        SecurityChangedNotice(
                            peer = recipient,
                            wasVerified = n.wasVerified,
                            onVerify = { showSecurityCode = true },
                            onDismiss = {
                                SafetyStore.dismissNotice(context, user.username, recipient)
                                securityNotice = null
                            }
                        )
                    }
                }

                typingUsers.forEach { (sender, st) ->
                    item(key = "typing-$sender") {
                        ChatTypingBubble(
                            isFromMe = false,
                            transformingTo = st.transformingTo,
                            isStopping = st.isStopping,
                            modifier = Modifier.padding(top = 4.dp, start = 8.dp, end = 8.dp)
                        )
                    }
                }
            }
            }  // === END LocalEventLookup provider ===
        }

        }  // === END CAPTURE LAYER ===

        // ═══════════════ LIQUID GLASS HEADER ═══════════════
        // statusBarsPadding() already moves the header below the bar via
        // the real safe-area inset; the previous 46.dp extra top padding
        // was a workaround from when the theme wasn't drawing bars
        // correctly. Trimmed to 0 so the header hugs the bar — matches
        // what the user expects.
        // While in selection mode the standard header is hidden and the
        // selection counter pill + close-X replace it (drawn below).
        if (!selectionMode)
        Box(
            modifier = Modifier
                // Above the profile while the morph runs: the chevron stays,
                // the call pill becomes the ⋯ (ProfileMorph.kt).
                .zIndex(if (profileMorph.moving) 6f else 0f)
                .fillMaxWidth()
                .flatChromeBar(top = true)
                .statusBarsPadding()
                .padding(top = 0.dp, start = 12.dp, end = 12.dp)
        ) {
          Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                GlassBackButton(
                    onClick = onBack,
                    backdrop = profileMorph.glassFor(chatContentBackdrop),
                    modifier = Modifier.profileMorphSettle(profileMorph)
                )

                // ─── Identity ───
                // Reworked: the avatar used to be a 38 dp disc floating ON TOP
                // of the pill with a white ring, and the name under it at 12 sp
                // over a 9 sp presence line. That reads as a badge, not as a
                // person, and the two tiny type sizes were unreadable at a
                // glance. Now the avatar sits INSIDE the capsule at 46 dp with
                // the name beside it at a legible size — one horizontal cluster
                // instead of a stack balanced on a pill.
                // The capsule answers a finger as the preview's chat header does.
                ChatHeaderIdentity(chatContentBackdrop, profileMorph, isComments, isGroup, recipient, groupAvatarState, recipientAvatar, recipientBanner, recipientBlockedByMe, messages.size, chatIsChannel, groupMembers.size, liveLocationLine, recipientOnline, onOpen = { showUserInfo = true })

                // Hide the call buttons until the chat request is accepted by both sides,
                // AND while we have the recipient blocked — the call would just hit the
                // server's shadow-ban filter and return call_unavailable anyway, so
                // surfacing the button would be a dead end.
                if (isChatAccepted && !recipientBlockedByMe && !isComments && !chatIsChannel) {
                    // Voice and video share ONE capsule rather than sitting in two
                    // separate discs: they are the same kind of action on the same
                    // person, and two floating circles read as two unrelated tools.
                    //
                    // Voice call is NEW here. `onStartVoiceCall` has been a
                    // parameter of this screen all along and the header never
                    // offered it — the only way to place an audio call was to
                    // open the info page first.
                    ChatHeaderCallPill(profileMorph, chatContentBackdrop, onStartVoiceCall, onStartCall)
                }
            }

            // ─── Group event countdown banner (below the pill) ───
            if (isGroup) {
                val ev = groupEventBanner
                androidx.compose.animation.AnimatedVisibility(
                    visible = ev != null && !eventBannerDismissed,
                    enter = fadeIn(tween(260)) + androidx.compose.animation.expandVertically(tween(260)),
                    exit = fadeOut(tween(200)) + androidx.compose.animation.shrinkVertically(tween(200))
                ) {
                    GroupEventBanner(
                        title = ev?.title ?: "",
                        targetMs = ev?.at?.toLongOrNull(),
                        backdrop = chatContentBackdrop,
                        onClose = { eventBannerDismissed = true }
                    )
                }
            }

            // ─── Pinned message (below the pill) ───
            if (isGroup && !isComments) {
                val pinned = groupPinnedMessageId?.let { id -> messages.firstOrNull { it.id == id } }
                PinnedMessageBar(
                    visible = groupPinnedMessageId != null,
                    sender = pinned?.let { if (it.isFromMe) "You" else ContactStore.displayName(it.sender) },
                    preview = pinned?.let { MessageDisplay.preview(it.text) },
                    canUnpin = viewerOwnsGroup || !groupOnlyOwnerPins,
                    backdrop = chatContentBackdrop,
                    onOpen = {
                        val msgIdx = messages.indexOfFirst { it.id == groupPinnedMessageId }
                        if (msgIdx >= 0) {
                            val bannerShown = !hasMoreHistory && !isLoadingMore
                            val target = msgIdx + if (bannerShown) 1 else 0
                            scope.launch { runCatching { listState.animateScrollToItem(target) } }
                        } else android.widget.Toast.makeText(
                            context, "Scroll up to load the pinned message", android.widget.Toast.LENGTH_SHORT
                        ).show()
                    },
                    onUnpin = {
                        groupPinnedMessageId = null
                        socket?.emit("pin_message", JSONObject().apply {
                            put("chatId", groupId)
                            put("messageId", JSONObject.NULL)
                        })
                    }
                )
            }

            // ─── Join requests (below the pill; owner only) ───
            if (isGroup && !isComments) {
                JoinRequestCard(
                    requests = joinRequests,
                    backdrop = chatContentBackdrop,
                    // One request: settle it straight from the card. It leaves
                    // at once and comes back if the server said no.
                    onApprove = { r ->
                        joinRequests = joinRequests.filterNot { it.username == r.username }
                        settleJoinRequests(listOf(r.username), true) { ok ->
                            if (!ok && joinRequests.none { it.username == r.username }) joinRequests = joinRequests + r
                        }
                    },
                    onReject = { r ->
                        joinRequests = joinRequests.filterNot { it.username == r.username }
                        settleJoinRequests(listOf(r.username), false) { ok ->
                            if (!ok && joinRequests.none { it.username == r.username }) joinRequests = joinRequests + r
                        }
                    },
                    onManage = { showJoinRequestsManager = true }
                )
            }

            // ─── Secret chat request (below the pill) ───
            if (!isGroup && !isComments) {
                val requester = secretRequestFrom
                SecretRequestPill(
                    // Shown in the secret thread as well as the ordinary
                    // chat. Gating this on `!secretOn` hid the buttons on the
                    // exact screen the recipient reaches by tapping the
                    // request row, leaving a visible request with no way to
                    // answer it.
                    visible = requester != null,
                    contactName = ContactStore.displayName(recipient),
                    // The side that ASKED sees the same capsule without buttons,
                    // so a sent request doesn't look like nothing happened.
                    waiting = requester != null && requester.equals(user.username, ignoreCase = true),
                    backdrop = chatContentBackdrop,
                    onApprove = {
                        scope.launch {
                            if (NetworkModule.secretChat("approve", recipient)) {
                                secretRequestFrom = null
                                android.widget.Toast.makeText(
                                    context,
                                    "Secret chat started — it's in your chat list",
                                    android.widget.Toast.LENGTH_SHORT
                                ).show()
                            }
                        }
                    },
                    onDecline = {
                        scope.launch {
                            if (NetworkModule.secretChat("decline", recipient)) secretRequestFrom = null
                        }
                    }
                )
            }
          }
        }

        // ═══════════════ SELECTION HEADER ═══════════════
        // Replaces the normal header when one or more bubbles are selected.
        // Counter pill (liquid glass + sf_rounded_bold) lives top-left; an
        // X button on the right cancels selection. Same statusBarsPadding
        // dance as the regular header keeps it under the system bar.
        if (selectionMode) {
            Box(
                modifier = Modifier
                    .statusBarsPadding()
                    .fillMaxWidth()
                    .padding(top = 0.dp, start = 12.dp, end = 12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    SelectionCounterPill(
                        count = selectedIds.size,
                        backdrop = chatContentBackdrop
                    )
                    GlassIconButton(
                        onClick = clearSelection,
                        backdrop = chatContentBackdrop,
                        icon = AppIcons.Close,
                        contentDescription = null,
                        size = 46.dp,
                        iconSize = 22.dp
                    )
                }
            }
        }

        // ═══════════════ HISTORY-PAGING LOADER ═══════════════
        // Drawn AFTER the header so it paints on top of the header chrome
        // (otherwise the header's liquid-glass row covered the spinner).
        // Positioned below the header band itself so the recipient title
        // and back chevron stay visible while history is fetching.
        AnimatedVisibility(
            visible = isLoadingMore,
            enter = fadeIn(animationSpec = tween(160)),
            exit = fadeOut(animationSpec = tween(160)),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(top = 140.dp)
        ) {
            AppLoader(size = 40.dp)
        }

        // Voice-recording scrim — dims the entire chat so the recording bar at the bottom
        // gets visual focus. AnimatedVisibility wraps it so it fades in/out softly.
        androidx.compose.animation.AnimatedVisibility(
            visible = isRecording,
            enter = fadeIn(animationSpec = tween(220)),
            exit = fadeOut(animationSpec = tween(220))
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.45f))
            )
        }

        // ═══════════════ EMOJI PICKER ═══════════════
        // Sits at the bottom of the screen, height = emojiSheetHeight.
        // Above (the panel "shoulder" of 80 dp) is taken up by the
        // input bar overlay. Renders BEFORE the footer in source so
        // the input bar paints on top of the picker.
        if (emojiSheetHeight > 0.dp) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    // When the picker's search bar gains focus the
                    // IME slides up — imePadding lifts the picker
                    // above the keyboard so the search field and the
                    // top of the emoji grid stay visible.
                    .let { if (emojiSearchFocused) it.imePadding() else it }
                    .height(emojiSheetHeight)
            ) {
                EmojiPickerSheet(
                    onPick = { ch -> textInput = textInput + ch },
                    onSearchFocusChange = { emojiSearchFocused = it }
                )
            }
        }

        // ═══════════════ DISAPPEARING PULL AFFORDANCE ═══════════════
        // Lives in the gap the pulled-up thread opens underneath itself, so it
        // is revealed by the gesture rather than floating over the messages.
        if (pullPx > 0f && disappearingTtlMs <= 0L) {
            val charging = pullProgress > 0f
            val ready = pullProgress >= 1f
            val reveal = (pullPx / pullArmPx).coerceIn(0f, 1f)
            Column(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(bottom = 78.dp)
                    // Rises out of the gap as it opens.
                    .offset { IntOffset(0, ((1f - reveal) * 28.dp.toPx()).toInt()) }
                    .alpha(reveal),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Box(contentAlignment = Alignment.Center) {
                    androidx.compose.foundation.Canvas(Modifier.size(30.dp)) {
                        val stroke = 2.dp.toPx()
                        val r = size.minDimension / 2f - stroke / 2f
                        // The track only appears once the ring has something to
                        // draw; before that the icon stands alone.
                        if (charging) {
                            drawCircle(
                                color = AppTheme.textPrimary.copy(alpha = 0.18f),
                                radius = r,
                                style = androidx.compose.ui.graphics.drawscope.Stroke(stroke)
                            )
                            drawArc(
                                color = if (ready) Color(0xFF23C965) else AppTheme.accent,
                                startAngle = -90f,
                                sweepAngle = 360f * pullProgress,
                                useCenter = false,
                                style = androidx.compose.ui.graphics.drawscope.Stroke(
                                    stroke,
                                    cap = androidx.compose.ui.graphics.StrokeCap.Round
                                )
                            )
                        }
                    }
                    Icon(
                        AppIcons.Timer,
                        contentDescription = null,
                        tint = if (ready) Color(0xFF23C965) else AppTheme.textPrimary.copy(alpha = 0.6f),
                        modifier = Modifier.size(15.dp)
                    )
                }
                Spacer(Modifier.height(7.dp))
                Text(
                    when {
                        ready -> "Release for disappearing messages"
                        charging -> "Hold for disappearing messages"
                        else -> "Pull up for disappearing messages"
                    },
                    color = if (ready) Color(0xFF23C965) else AppTheme.textPrimary.copy(alpha = 0.6f),
                    fontSize = 12.sp,
                    fontFamily = SFFontFamily,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }

        // ═══════════════ JUMP TO LATEST ═══════════════
        // New. Scrolling back through a long thread used to be a one-way trip:
        // the only route to the newest message was flicking until you ran out
        // of history. This is the return ticket, and it stays out of the way
        // until there is somewhere to return FROM.
        //
        // The list runs in natural order - newest at the END - so "away from
        // latest" means the last visible item is short of the final one. Two
        // items of slack rather than one keeps the button from flashing on a
        // few pixels of overscroll.
        val awayFromLatest by remember {
            derivedStateOf {
                val info = listState.layoutInfo
                val last = info.visibleItemsInfo.lastOrNull()
                last != null && last.index < info.totalItemsCount - 2
            }
        }
        androidx.compose.animation.AnimatedVisibility(
            visible = awayFromLatest && !selectionMode && !isRecording,
            enter = fadeIn(tween(180)) + scaleIn(tween(220), initialScale = 0.6f) +
                slideInVertically(tween(220)) { it / 2 },
            exit = fadeOut(tween(140)) + scaleOut(tween(160), targetScale = 0.6f),
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .navigationBarsPadding()
                .padding(end = 16.dp, bottom = richBarClearance(96.dp))
        ) {
            GlassIconButton(
                onClick = {
                    scope.launch {
                        runCatching {
                            listState.animateScrollBy(
                                value = 100_000f,
                                animationSpec = tween(360, easing = FastOutSlowInEasing)
                            )
                        }
                    }
                },
                backdrop = chatContentBackdrop,
                icon = AppIcons.KeyboardArrowDown,
                contentDescription = null,
                size = 44.dp,
                iconSize = 24.dp
            )
        }

        // ═══════════════ FOOTER / INPUT ═══════════════
        // Position the footer using Compose's own inset / padding
        // modifiers instead of manual translation math. Build order
        // matters — outer modifiers wrap inner ones:
        //
        //   1) `.align(BottomCenter)` — Box bottom at parent bottom.
        //   2) `.imePadding()` (conditional) — when our composer
        //      field has focus, the IME slides the bar up by the
        //      keyboard height. Otherwise IME changes (picker
        //      search bar, scroll auto-dismiss, focus jumping) do
        //      NOT touch the bar.
        //   3) `.padding(bottom = emojiSheetHeight)` — when the
        //      picker is open, lift the bar's content bottom by
        //      the picker's outer height. Uses the SAME animated
        //      `emojiSheetHeight` value as the messages layer and
        //      the picker itself, so all three move in lockstep
        //      every frame of the open/close animation.
        //   4) `.navigationBarsPadding()` — innermost, so the
        //      content bottom always stays above the system nav /
        //      gesture bar regardless of what's above it.
        //
        // The padding-based lift triggers a layout pass each
        // animation frame, but keeping messages + footer + picker
        // sharing the same value (no graphicsLayer mismatch, no
        // -80 dp fudge) is more important than the few frames of
        // smoothness graphicsLayer would buy.
        // The imePadding guard now has THREE conditions, not two.
        // We need ALL of:
        //   * The composer's text field has focus (it was OUR field
        //     that opened the keyboard, not someone else's).
        //   * The emoji picker is NOT open (picker open ⇒ picker is
        //     the "keyboard", no need to lift for the system IME).
        //   * The system IME is ACTUALLY visible right now
        //     (`WindowInsets.isImeVisible`). Without this, a stale
        //     focused-but-no-keyboard state could let imePadding
        //     swing the bar all the way up to wherever the IME inset
        //     animation has interpolated to during a scroll fling.
        //     That was the bug: scroll-fling triggered an IME
        //     animation in the background even though the keyboard
        //     wasn't being shown, and the focused-text-field branch
        //     of the guard happily lifted the bar with it.
        // imePadding handled at the outer container — see top of
        // ChatScreen Box. Footer only needs the picker lift + nav
        // inset here. No conditional, no focus tracking, no IME
        // tracking — all of that lives at the unified outer layer.
        val footerModifier = Modifier
            .align(Alignment.BottomCenter)
            .padding(bottom = emojiSheetHeight)
            .flatChromeBar(top = false)
            .navigationBarsPadding()
        Box(modifier = footerModifier) {
            // Fade the input bar (composer / unblock footer alike)
            // in and out as the picker's search field gains or
            // loses focus. The IME is being used to search emoji,
            // not to type a message — showing the message composer
            // there would be visually crowded and ambiguous about
            // where typed text would land. Animated to avoid a hard
            // pop on every focus change.
            AnimatedVisibility(
                visible = !emojiSearchFocused,
                enter = fadeIn(animationSpec = tween(durationMillis = 180)),
                exit = fadeOut(animationSpec = tween(durationMillis = 140))
            ) {
                if (recipientBlockedByMe) {
                // Full-width "Unblock" footer replaces the composer
                // entirely while the recipient is blocked. The +
                // attach button, text input, and voice-record control
                // all go with it — there's nothing to send while the
                // server is dropping every outgoing message anyway,
                // and a stale composer would just invite confusion
                // when nothing landed.
                var unblocking by remember { mutableStateOf(false) }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        // Same safe-area logic as the composer Row
                        // below — the picker provides its own
                        // navigation-bar padding when open, so the
                        // Unblock button can sit close to the
                        // picker's top edge instead of needing the
                        // full 34 dp safe-area buffer.
                        .padding(
                            start = 14.dp,
                            end = 14.dp,
                            bottom = if (emojiPickerOpen) 4.dp else 34.dp
                        )
                        .clip(RoundedCornerShape(percent = 50))
                        .background(
                            if (unblocking) Color(0xFFD32E25) else Color(0xFFFF3B30)
                        )
                        .clickable(enabled = !unblocking) {
                            unblocking = true
                            scope.launch {
                                val ok = NetworkModule.unblockUser(recipient)
                                unblocking = false
                                if (ok) {
                                    recipientBlockedByMe = false
                                    android.widget.Toast.makeText(
                                        context,
                                        "Unblocked @${recipient.lowercase()}",
                                        android.widget.Toast.LENGTH_SHORT
                                    ).show()
                                } else {
                                    android.widget.Toast.makeText(
                                        context,
                                        "Could not unblock — try again",
                                        android.widget.Toast.LENGTH_SHORT
                                    ).show()
                                }
                            }
                        }
                        .padding(vertical = 16.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = stringResource(R.string.chat_unblock),
                        color = Color.White,
                        fontSize = 17.sp,
                        fontFamily = SFFontFamily,
                        fontWeight = FontWeight.ExtraBold
                    )
                }
            } else if (selectionMode) {
                // ─── Selection action bar ───
                // Two liquid-glass pills: Forward (always) and Reply (only
                // when exactly one bubble is selected). Replaces the normal
                // composer while selection is active.
                SelectionActionBar(
                    selectedCount = selectedIds.size,
                    backdrop = chatContentBackdrop,
                    onForward = {
                        val toForward = messages.firstOrNull { it.id in selectedIds }
                        if (toForward != null) {
                            forwardingMessage = toForward
                            scope.launch {
                                forwardChats = NetworkModule.getChats(user.username)
                            }
                        }
                        clearSelection()
                    },
                    onReply = {
                        val one = messages.firstOrNull { it.id in selectedIds }
                        if (one != null) {
                            replyingTo = one
                            editingMessage = null
                        }
                        clearSelection()
                    }
                )
            } else if (!isChatAccepted) {
                if (isCurrentUserSender) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = footerGap(), start = 20.dp, end = 20.dp)
                            .glass(chatContentBackdrop, rememberGlassState(chatContentBackdrop), GlassShape.rounded(18.dp))
                            .padding(horizontal = 20.dp, vertical = 14.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(
                                "Message request sent",
                                color = Color.Black.copy(0.85f),
                                fontWeight = FontWeight.Bold,
                                fontSize = 15.sp
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                "You'll be able to chat with $recipient after they accept your request",
                                color = Color.Black.copy(0.5f),
                                fontSize = 12.sp,
                                textAlign = androidx.compose.ui.text.style.TextAlign.Center
                            )
                        }
                    }
                } else {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = footerGap(), start = 20.dp, end = 20.dp)
                            .height(60.dp)
                            .glass(chatContentBackdrop, rememberGlassState(chatContentBackdrop), GlassShape.rounded(18.dp)),
                        contentAlignment = Alignment.Center
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                            Text("Accept this request?", color = Color.Black.copy(0.7f), fontWeight = FontWeight.Bold, fontSize = 15.sp)
                            var isAccepting by remember { mutableStateOf(false) }
                            Button(
                                onClick = {
                                    if (isAccepting) return@Button
                                    isAccepting = true
                                    scope.launch {
                                        try {
                                            actualChatId?.let {
                                                if (NetworkModule.acceptChat(it)) isChatAccepted = true
                                            }
                                        } finally {
                                            isAccepting = false
                                        }
                                    }
                                },
                                enabled = !isAccepting,
                                colors = ButtonDefaults.buttonColors(containerColor = AppTheme.accent),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.height(32.dp),
                                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 0.dp)
                            ) {
                                Text("Accept", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            } else if (isGroup && !chatIsChannel && !isComments && groupSendPermission == "owner" && !viewerOwnsGroup) {
                // ─── Owner-only group: a notice instead of the composer ───
                OwnerOnlyComposerNotice(
                    backdrop = chatContentBackdrop,
                    modifier = Modifier.padding(
                        start = 14.dp,
                        end = 14.dp,
                        bottom = if (emojiPickerOpen) 4.dp else 34.dp
                    )
                )
            } else if (chatIsChannel && !isChannelOwner && !isComments) {
                // ─── Channel subscriber bar (Chat · Mute · Share) ───
                // Channels are owner-broadcast, so subscribers get the web's
                // channel bar instead of a composer: message the owner, mute the
                // channel, or share its invite link.
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(
                            start = 14.dp,
                            end = 14.dp,
                            bottom = if (emojiPickerOpen) 4.dp else 34.dp
                        ),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    // Chat → DM the channel owner.
                    ChannelBarIconButton(
                        icon = AppIcons.Message,
                        contentDescription = "Message owner",
                        backdrop = chatContentBackdrop,
                        onClick = {
                            if (channelCreator.isNotBlank() &&
                                !channelCreator.equals(user.username, ignoreCase = true)
                            ) onMessageOwner(channelCreator)
                        }
                    )
                    // Mute / Unmute — wide center pill.
                    GlassButton(
                        onClick = {
                            val newVal = !groupMuted
                            groupMuted = newVal
                            MuteStore.setMuted(context, groupId, newVal)
                            groupId?.let { gid -> scope.launch { NetworkModule.setChatMuted(gid, newVal) } }
                        },
                        backdrop = chatContentBackdrop,
                        modifier = Modifier
                            .weight(1f)
                            .height(52.dp)
                    ) {
                        val ink = LocalGlassContentColor.current
                        Icon(
                            if (groupMuted) AppIcons.Notifications else AppIcons.NotificationsOff,
                            contentDescription = null,
                            tint = ink,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            if (groupMuted) "Unmute" else "Mute",
                            color = ink,
                            fontSize = 15.sp,
                            fontFamily = SFFontFamily,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    // Share → the channel's invite link.
                    ChannelBarIconButton(
                        icon = AppIcons.Share,
                        contentDescription = "Share channel",
                        backdrop = chatContentBackdrop,
                        onClick = {
                            val code = channelInviteCode
                            if (code.isNullOrBlank()) {
                                android.widget.Toast.makeText(context, "No invite link for this channel", android.widget.Toast.LENGTH_SHORT).show()
                            } else {
                                val link = inviteLinkFor(code)
                                val send = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                                    type = "text/plain"
                                    putExtra(android.content.Intent.EXTRA_TEXT, "Join \"${groupName ?: recipient}\" on Alline: $link")
                                }
                                runCatching { context.startActivity(android.content.Intent.createChooser(send, "Share channel")) }
                            }
                        }
                    )
                }
            } else {
                val isReplyMode = replyingTo != null || editingMessage != null
                val rep = replyingTo
                val edt = editingMessage
                val replyTitle = when {
                    edt != null -> "Editing message"
                    rep != null -> if (rep.isFromMe) "Reply to yourself" else "Replying to ${ContactStore.displayName(rep.sender)}"
                    else -> ""
                }
                val replyBody = MessageDisplay.preview(edt?.text ?: rep?.text ?: "")
                // Container shape: tighter rounding when expanded so the header sits clean.
                // Memoized so the modifier chain doesn't allocate a new Shape every recomposition
                // (the bottom bar is in the recomposition path of every message arrival).
                val roundComposer = ChatSettings.richerTextField && !isComments
                val containerShape = remember(isReplyMode, roundComposer) {
                    RoundedCornerShape(if (roundComposer) 30.dp else if (isReplyMode) 22.dp else 21.dp)
                }

                // Send voice helper — closes over the local state. Defined here so it has
                // visibility into mergeMessage / animateOnEntry / socket without a heavy
                // refactor of the function shape.
                val sendVoiceMessage: () -> Unit = {
                    if (!isUploadingVoice) {
                        val s = socket
                        val result = voiceRecorder.stop()
                        isRecording = false
                        isRecordingPaused = false
                        if (offlineChat.mode && result != null) {
                            // Offline: straight to their phone, never uploaded.
                            if (result.second >= 500) offlineChat.session.sendVoice(result.first, result.second, voiceRecorder.waveform())
                            else result.first.delete()
                        } else if (result != null && s != null && s.connected()) {
                            val (file, durationMs) = result
                            if (durationMs < 500) {
                                file.delete()
                                android.widget.Toast.makeText(
                                    context,
                                    "Hold longer to record",
                                    android.widget.Toast.LENGTH_SHORT
                                ).show()
                            } else {
                                isUploadingVoice = true
                                scope.launch {
                                    val url = NetworkModule.uploadVoiceMessage(file)
                                    try { file.delete() } catch (_: Throwable) {}
                                    if (url == null) {
                                        android.widget.Toast.makeText(
                                            context,
                                            "Voice upload failed",
                                            android.widget.Toast.LENGTH_SHORT
                                        ).show()
                                    } else {
                                        val nowIso = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", java.util.Locale.US).apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }.format(java.util.Date())
                                        val localId = "local-${System.nanoTime()}"
                                        val payload = "[VOICE]$url|$durationMs|${voiceRecorder.waveform()}"
                                        animateOnEntry.add(localId)
                                        mergeMessage(
                                            ChatMessage(
                                                id = localId,
                                                sender = user.username,
                                                text = payload,
                                                timestamp = nowIso,
                                                isFromMe = true
                                            )
                                        )
                                        if (!hasExistingChatRecord && !isGroup) {
                                            isChatAccepted = false
                                            isCurrentUserSender = true
                                            hasExistingChatRecord = true
                                        }
                                        sendSealed(localId, payload) { wire ->
                                            put("sender", user.username)
                                            if (isGroup) put("chatId", groupId) else put("recipient", recipient)
                                            put("text", wire)
                                        }
                                        onMessageSent(recipient)
                                    }
                                    isUploadingVoice = false
                                }
                            }
                        }
                    }
                }
                AnimatedContent(
                    targetState = isRecording,
                    transitionSpec = {
                        // Real morph, not a cross-fade. When entering record mode the new
                        // content scales up *horizontally* from a thin slit on the right and
                        // the parent's width springs into place via SizeTransform. The exit
                        // mirrors it. Pairing a horizontal scale with a size-spring on the
                        // parent reads as "the bar squishes into / out of a circle" rather
                        // than two separate things fading.
                        val springSize = spring<androidx.compose.ui.unit.IntSize>(
                            dampingRatio = Spring.DampingRatioLowBouncy,
                            stiffness = Spring.StiffnessMediumLow
                        )
                        val enter = if (targetState) {
                            // → recording: the new bar squishes in from the right.
                            scaleIn(
                                initialScale = 0.3f,
                                transformOrigin = androidx.compose.ui.graphics.TransformOrigin(1f, 0.5f),
                                animationSpec = spring(
                                    dampingRatio = Spring.DampingRatioMediumBouncy,
                                    stiffness = Spring.StiffnessMediumLow
                                )
                            ) + fadeIn(tween(180))
                        } else {
                            // → input: the text bar expands out from the left (where the +
                            // button anchors), like the bar re-inflates from the side.
                            scaleIn(
                                initialScale = 0.5f,
                                transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0f, 0.5f),
                                animationSpec = spring(
                                    dampingRatio = Spring.DampingRatioMediumBouncy,
                                    stiffness = Spring.StiffnessMediumLow
                                )
                            ) + fadeIn(tween(220))
                        }
                        val exit = if (targetState) {
                            scaleOut(
                                targetScale = 0.5f,
                                transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0f, 0.5f),
                                animationSpec = tween(180, easing = FastOutSlowInEasing)
                            ) + fadeOut(tween(140))
                        } else {
                            scaleOut(
                                targetScale = 0.3f,
                                transformOrigin = androidx.compose.ui.graphics.TransformOrigin(1f, 0.5f),
                                animationSpec = tween(180, easing = FastOutSlowInEasing)
                            ) + fadeOut(tween(140))
                        }
                        enter.togetherWith(exit).using(SizeTransform(clip = false) { _, _ -> springSize })
                    },
                    label = "InputMode"
                ) { recording ->
                    if (recording) {
                        VoiceRecordingBar(
                            millis = recordingMillis,
                            isUploading = isUploadingVoice,
                            isPaused = isRecordingPaused,
                            onCancel = { voiceRecorder.cancel(); isRecording = false; isRecordingPaused = false },
                            onTogglePause = {
                                if (isRecordingPaused) {
                                    if (voiceRecorder.resume()) isRecordingPaused = false
                                } else {
                                    if (voiceRecorder.pause()) isRecordingPaused = true
                                }
                            },
                            onSend = sendVoiceMessage
                        )
                    } else {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        // 34 dp safe-area below the pill is needed
                        // when no picker is up — accounts for the
                        // gesture / nav bar at the screen bottom.
                        // The picker already has navigationBarsPadding
                        // when it's open, so the input bar can sit
                        // much closer to the picker's top edge
                        // (smaller padding here) without overlapping
                        // the system bar.
                        .padding(
                            // 8 dp when the picker is open — a small
                            // breathing-room gap between the pill and
                            // the sheet's top edge. 34 dp when no
                            // picker — the legacy safe-area buffer
                            // above the gesture / nav indicator.
                            top = 0.dp,
                            // Flat: the docked bar already clears the nav bar, so no buffer.
                            bottom = if (emojiPickerOpen || com.alline.liquidglass.GlassMaterial.flat) 8.dp else 34.dp,
                            start = 14.dp,
                            end = 14.dp
                        ),
                    verticalAlignment = Alignment.Bottom,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    // Send the current draft. Extracted so the Enter key
                    // (Chat Settings → Enter is send) and the send button
                    // share one path.
                    val richComposer = ChatSettings.richerTextField && !isComments && botChat.info == null
                    val sendCurrentMessage = sendMsg@{
                        if (isSending) return@sendMsg
                        val trimmed = textInput.trim().take(4000)
                        if (trimmed.isEmpty()) return@sendMsg
                        // Offline mode: phone-to-phone, never the server.
                        if (offlineChat.mode) {
                            offlineChat.session.send(trimmed)
                            textInput = ""
                            return@sendMsg
                        }
                        val toSend = if (richComposer) {
                            val lead = textInput.indexOf(trimmed[0])
                            RichText.encode(trimmed, richStyles.drop(lead).take(trimmed.length))
                        } else trimmed
                        // A paid request you can't afford is never started:
                        // no bubble, no "request sent" state, nothing sent.
                        if (cantAffordRequest() && editingMessage == null) {
                            paidNotice = insufficientText()
                            return@sendMsg
                        }
                        if (isGroup) {
                            val hit = bannedKeywordHit(toSend, groupBannedKeywords)
                            if (hit != null) {
                                android.widget.Toast.makeText(
                                    context,
                                    "\"$hit\" isn't allowed in this group",
                                    android.widget.Toast.LENGTH_SHORT
                                ).show()
                                return@sendMsg
                            }
                        }
                        val s = socket
                        if (s == null || !s.connected()) {
                            android.widget.Toast.makeText(
                                context,
                                "Not connected — check your login or network",
                                android.widget.Toast.LENGTH_SHORT
                            ).show()
                            return@sendMsg
                        }
                        isSending = true

                        val edit = editingMessage
                        if (edit != null) {
                            // Optimistic local edit; server echoes message_edited.
                            messages = messages.map {
                                if (it.id == edit.id) it.copy(text = toSend, isEdited = true) else it
                            }
                            val editId = edit.id
                            editingMessage = null
                            textInput = ""
                            scope.launch {
                                sendMutex.withLock {
                                    when (val r = sealForSend(toSend)) {
                                        is SecureSend.Result.Ok -> s.emit("edit_message", JSONObject().apply {
                                            put("messageId", editId)
                                            put("text", r.wire)
                                        })
                                        is SecureSend.Result.Refused -> refuse(null, r)
                                    }
                                }
                                delay(300); isSending = false
                            }
                            return@sendMsg
                        }

                        // Slow mode: say how long is left rather than sending
                        // something the server will only bounce.
                        if (isGroup && !chatIsChannel && !viewerOwnsGroup && groupSlowModeSeconds > 0) {
                            val waitMs = lastGroupSendAt + groupSlowModeSeconds * 1000L - System.currentTimeMillis()
                            if (waitMs > 0) {
                                android.widget.Toast.makeText(
                                    context,
                                    "Slow mode is on — you can send again in ${(waitMs + 999) / 1000}s",
                                    android.widget.Toast.LENGTH_SHORT
                                ).show()
                                isSending = false
                                return@sendMsg
                            }
                            lastGroupSendAt = System.currentTimeMillis()
                        }

                        // Optimistic local insert.
                        val nowIso = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", java.util.Locale.US).apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }.format(java.util.Date())
                        val rep = replyingTo
                        val localId = "local-${System.nanoTime()}"
                        DebugState.log("Chat", "send to=$recipient len=${toSend.length} msgs=${messages.size + 1}")
                        animateOnEntry.add(localId)
                        mergeMessage(
                            ChatMessage(
                                id = localId,
                                sender = user.username,
                                text = toSend,
                                timestamp = nowIso,
                                isFromMe = true,
                                replyToId = rep?.id,
                                replyToSender = rep?.sender,
                                replyToText = rep?.text?.let { RichText.plain(it).take(200) }
                            )
                        )
                        if (!hasExistingChatRecord && !isGroup) {
                            isChatAccepted = false
                            isCurrentUserSender = true
                            hasExistingChatRecord = true
                        }
                        textInput = ""
                        replyingTo = null
                        val repText = rep?.text?.let { RichText.plain(it).take(200) }
                        scope.launch {
                            sendMutex.withLock {
                                val r = sealForSend(toSend)
                                val rr = if (repText != null) sealForSend(repText) else SecureSend.Result.Ok("")
                                if (r is SecureSend.Result.Ok && rr is SecureSend.Result.Ok) {
                                    emitOutgoing(JSONObject().apply {
                                        put("sender", user.username)
                                        if (isGroup) put("chatId", groupId) else put("recipient", recipient)
                                        put("text", r.wire)
                                        if (rep != null) {
                                            put("replyToId", rep.id)
                                            put("replyToSender", rep.sender)
                                            put("replyToText", rr.wire)
                                        }
                                    })
                                    onMessageSent(recipient)
                                } else {
                                    refuse(localId, (r as? SecureSend.Result.Refused) ?: (rr as SecureSend.Result.Refused))
                                }
                            }
                            delay(300); isSending = false
                        }
                    }
                    val startRecording: () -> Unit = {
                        replyingTo = null
                        editingMessage = null
                        val hasMic = androidx.core.content.ContextCompat.checkSelfPermission(
                            context, android.Manifest.permission.RECORD_AUDIO
                        ) == android.content.pm.PackageManager.PERMISSION_GRANTED
                        if (hasMic) {
                            if (voiceRecorder.start() != null) {
                                isRecording = true
                                isRecordingPaused = false
                            }
                        } else {
                            micPermissionLauncher.launch(android.Manifest.permission.RECORD_AUDIO)
                        }
                    }
                    val sendButton: @Composable (androidx.compose.ui.unit.Dp) -> Unit = { size ->
                                // A paid message request: the button widens into a
                                // pill that carries the price, so it is on the
                                // button you press — not only in the dialog after.
                                val paid = requestFee > 0
                                val blocked = cantAffordRequest() && editingMessage == null
                                Box(
                                    modifier = Modifier
                                        .height(size)
                                        .widthIn(min = size)
                                        .animateContentSize(tween(220, easing = FastOutSlowInEasing))
                                        .alpha(if (blocked) 0.4f else 1f)
                                        .clip(RoundedCornerShape(percent = 50))
                                        .background(AppTheme.accent)
                                        .clickable(
                                            interactionSource = remember { MutableInteractionSource() },
                                            indication = null,
                                            enabled = !isSending && !blocked,
                                            onClick = sendCurrentMessage
                                        )
                                        .semantics {
                                            contentDescription = when {
                                                blocked -> "Not enough Sparks to send — ${formatSparks(requestFee)} needed"
                                                paid -> "Send for ${formatSparks(requestFee)} Sparks"
                                                else -> "Send"
                                            }
                                        }
                                        .padding(horizontal = if (paid) 13.dp else 0.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Icon(AppIcons.ArrowUpward, null, tint = Color.White, modifier = Modifier.size(20.dp))
                                        if (paid) {
                                            Spacer(Modifier.width(7.dp))
                                            SparkGlyph(17.dp)
                                            Spacer(Modifier.width(2.dp))
                                            Text(
                                                compactSparks(requestFee),
                                                color = Color.White,
                                                fontSize = 15.sp,
                                                fontWeight = FontWeight.Bold,
                                                fontFamily = SFRoundedFontFamily,
                                                maxLines = 1
                                            )
                                        }
                                    }
                                }
                    }
                    if (botChat.info != null && messages.isEmpty() && !hasMoreHistory) {
                        BotStartBar(Modifier.weight(1f), botChat)
                        return@Row
                    }
                    if (botChat.info != null) BotMenuButton(botChat) { focusManager.clearFocus() }
                    else if (!richComposer) GlassIconButton(
                        onClick = {
                            if (imagePickerOpen) imagePickerOpen = false
                            else attachMenuOpen = !attachMenuOpen
                        },
                        backdrop = chatContentBackdrop,
                        icon = if (attachMenuOpen || imagePickerOpen) AppIcons.Close else AppIcons.Add,
                        contentDescription = null,
                        size = 42.dp,
                        iconSize = 24.dp
                    )

                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 42.dp)
                            .animateContentSize(
                                animationSpec = androidx.compose.animation.core.spring(
                                    dampingRatio = androidx.compose.animation.core.Spring.DampingRatioNoBouncy,
                                    stiffness = androidx.compose.animation.core.Spring.StiffnessMediumLow
                                )
                            )
                            .glass(
                                chatContentBackdrop,
                                // A field: in the Flat material it keeps a filled pill.
                                rememberGlassState(chatContentBackdrop).also { it.flatSurface = true },
                                GlassShape.rounded(if (richComposer) 30.dp else if (isReplyMode) 22.dp else 21.dp)
                            )
                            .clip(containerShape)
                            .then(
                                if (richComposer) Modifier.onGloballyPositioned { richBarHeight = it.size.height }
                                else Modifier
                            )
                    ) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            // Link preview banner — sits ABOVE the reply header (and the
                            // input), like a stacked card. Shows whenever the draft text
                            // contains a URL.
                            val draftUrl = remember(textInput, ChatSettings.linkPreviews) {
                                if (ChatSettings.linkPreviews) firstUrlIn(textInput) else null
                            }
                            var lastDraftUrl by remember { mutableStateOf<String?>(null) }
                            LaunchedEffect(draftUrl) { if (draftUrl != null) lastDraftUrl = draftUrl }
                            AnimatedVisibility(
                                visible = draftUrl != null,
                                enter = fadeIn() + expandVertically(),
                                exit = fadeOut() + shrinkVertically()
                            ) {
                                Column {
                                    LinkPreviewCard(
                                        url = lastDraftUrl ?: "",
                                        compact = true,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(start = 10.dp, end = 10.dp, top = 8.dp, bottom = 2.dp)
                                    )
                                    if (!isReplyMode) {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 14.dp, vertical = 4.dp)
                                                .height(0.5.dp)
                                                .background(Color.Black.copy(alpha = 0.06f))
                                        )
                                    }
                                }
                            }
                            // Reply / edit header — stacks INSIDE the input container so it
                            // looks like one piece growing vertically. AnimatedVisibility handles
                            // the expand/collapse; the parent's animateContentSize springs the height.
                            AnimatedVisibility(
                                visible = isReplyMode,
                                enter = fadeIn() + expandVertically(),
                                exit = fadeOut() + shrinkVertically()
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(start = 14.dp, end = 6.dp, top = 8.dp, bottom = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .width(3.dp)
                                            .height(34.dp)
                                            .background(AppTheme.accent, RoundedCornerShape(2.dp))
                                    )
                                    Spacer(Modifier.width(10.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = replyTitle,
                                            color = AppTheme.accent,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Bold,
                                            maxLines = 1
                                        )
                                        Text(
                                            text = replyBody,
                                            color = Color.Black.copy(0.55f),
                                            fontSize = 13.sp,
                                            maxLines = 1,
                                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                                        )
                                    }
                                    IconButton(
                                        onClick = {
                                            replyingTo = null
                                            if (editingMessage != null) {
                                                editingMessage = null
                                                textInput = ""
                                            }
                                        },
                                        modifier = Modifier.size(28.dp)
                                    ) {
                                        Icon(
                                            AppIcons.Close,
                                            contentDescription = "Cancel",
                                            tint = Color.Black.copy(0.5f),
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                                // Hairline separator between header and input.
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 14.dp)
                                        .height(0.5.dp)
                                        .background(Color.Black.copy(alpha = 0.06f))
                                )
                            }

                            if (richComposer) {
                                val selected = richSelection.let { it.min until it.max }
                                    .takeIf { !richSelection.collapsed }
                                val current = if (selected != null) richStyles.getOrElse(selected.first) { RichText.Plain } else richTyping
                                // With words selected a button restyles them. With
                                // only a caret it sets what you type next.
                                val restyle: ((RichText.Style) -> RichText.Style) -> Unit = { change ->
                                    if (selected != null) {
                                        richStyles = List(textInput.length) { i ->
                                            val s = richStyles.getOrElse(i) { RichText.Plain }
                                            if (i in selected) change(s) else s
                                        }
                                    } else richTyping = change(richTyping)
                                }
                                RichToolbar(
                                    modifier = Modifier.zIndex(1f),
                                    current = current,
                                    colorsOpen = richColorsOpen,
                                    onBold = { restyle { it.copy(bold = !current.bold) } },
                                    onItalic = { restyle { it.copy(italic = !current.italic) } },
                                    onUnderline = { restyle { it.copy(underline = !current.underline) } },
                                    onStrike = { restyle { it.copy(strike = !current.strike) } },
                                    onColors = { richColorsOpen = !richColorsOpen },
                                    onColor = { c -> restyle { it.copy(color = c) }; richColorsOpen = false }
                                )
                            }

                            // Offline mode: the three ways, and how the link is doing,
                            // inside the bar itself, which grows to hold them.
                            if (offlineChat.mode) {
                                OfflineWaysRow(
                                    session = offlineChat.session,
                                    peerName = ContactStore.displayName(recipient),
                                    onPick = { w -> offlineChat.start(w) }
                                )
                            }
                            // Actual text input row.
                            val onDraftChanged: (String) -> Unit = { newText ->
                                val now = System.currentTimeMillis()
                                if (!offlineChat.mode && ChatSettings.typingIndicators && !ChatSettings.incognitoActive && !isComments && newText.isNotBlank() && now - lastTypingEmit > 1500 && editingMessage == null) {
                                    lastTypingEmit = now
                                    socket?.emit("typing", JSONObject().apply {
                                        put("sender", user.username)
                                        put("recipient", recipient)
                                        put("text", newText)
                                    })
                                }
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = if (richComposer) 36.dp else 42.dp)
                                    .padding(horizontal = 14.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                if (richComposer) BasicTextField(
                                    value = androidx.compose.ui.text.input.TextFieldValue(
                                        textInput,
                                        androidx.compose.ui.text.TextRange(
                                            richSelection.start.coerceAtMost(textInput.length),
                                            richSelection.end.coerceAtMost(textInput.length)
                                        ),
                                        richComposition
                                    ),
                                    onValueChange = { v ->
                                        if (v.text != textInput) {
                                            richStyles = RichText.edited(richStyles, textInput, v.text, richTyping)
                                            textInput = v.text
                                            onDraftChanged(v.text)
                                        } else if (v.selection != richSelection && v.selection.collapsed) {
                                            // Moved the caret: the toolbar reads what's beside it.
                                            richTyping = richStyles.getOrElse(v.selection.start - 1) { RichText.Plain }
                                        }
                                        richSelection = v.selection
                                        richComposition = v.composition
                                    },
                                    modifier = Modifier
                                        .weight(1f)
                                        .padding(vertical = 3.dp)
                                        .heightIn(min = 30.dp, max = 190.dp)
                                        .onFocusChanged { state ->
                                            inputBarFocused = state.isFocused
                                            if (state.isFocused && emojiPickerOpen) emojiPickerOpen = false
                                        },
                                    // The same type as a sent bubble, so the draft is a true preview.
                                    textStyle = androidx.compose.material3.MaterialTheme.typography.bodyLarge.copy(
                                        fontSize = ChatSettings.messageTextSize.sp,
                                        lineHeight = (ChatSettings.messageTextSize * 1.35f).sp,
                                        fontFamily = AppTheme.chatFontFamily,
                                        fontWeight = AppTheme.messageFontWeight,
                                        fontSynthesis = androidx.compose.ui.text.font.FontSynthesis.All,
                                        color = AppTheme.textPrimary
                                    ),
                                    cursorBrush = androidx.compose.ui.graphics.SolidColor(AppTheme.accent),
                                    // Enter is a new line here, whatever Enter is send says:
                                    // this box is for writing, and the button sends.
                                    keyboardOptions = KeyboardOptions(
                                        capitalization = androidx.compose.ui.text.input.KeyboardCapitalization.Sentences,
                                        imeAction = ImeAction.Default,
                                        platformImeOptions = if (PrivacySettings.incognitoKeyboard)
                                            androidx.compose.ui.text.input.PlatformImeOptions("flagNoPersonalizedLearning")
                                        else null
                                    ),
                                    visualTransformation = RichDraftTransformation(richStyles, AppTheme.accent),
                                    decorationBox = { innerTextField ->
                                        Box(contentAlignment = Alignment.TopStart) {
                                            if (textInput.isEmpty()) {
                                                Text(
                                                    if (editingMessage != null) "Edit message" else "Message",
                                                    color = AppTheme.textPrimary.copy(0.3f),
                                                    fontSize = ChatSettings.messageTextSize.sp,
                                                    fontFamily = AppTheme.chatFontFamily
                                                )
                                            }
                                            innerTextField()
                                        }
                                    }
                                ) else BasicTextField(
                                    value = textInput,
                                    onValueChange = { newText ->
                                        textInput = newText
                                        val now = System.currentTimeMillis()
                                        if (!offlineChat.mode && ChatSettings.typingIndicators && !ChatSettings.incognitoActive && !isComments && newText.isNotBlank() && now - lastTypingEmit > 1500 && editingMessage == null) {
                                            lastTypingEmit = now
                                            socket?.emit("typing", JSONObject().apply {
                                                put("sender", user.username)
                                                put("recipient", recipient)
                                                put("text", newText)
                                            })
                                        }
                                    },
                                    modifier = Modifier
                                        .weight(1f)
                                        // Focusing the text field opens the
                                        // system IME — we close the emoji
                                        // picker so the two never race for
                                        // the same bottom-of-screen space.
                                        // Tracking `inputBarFocused` here
                                        // lets the footer decide whether
                                        // to follow the IME inset at all —
                                        // we don't want to ride the IME
                                        // when our field isn't the one
                                        // that opened it.
                                        .onFocusChanged { state ->
                                            inputBarFocused = state.isFocused
                                            if (state.isFocused && emojiPickerOpen) {
                                                emojiPickerOpen = false
                                            }
                                        },
                                    textStyle = TextStyle(fontSize = 16.sp, color = AppTheme.textPrimary),
                                    // Enter is send (Chat Settings): the IME return key
                                    // becomes Send and fires the same path as the button.
                                    // Off → default multiline newline behaviour.
                                    // Privacy → "Incognito keyboard" adds the IME's
                                    // no-personalised-learning flag so the keyboard
                                    // doesn't fold what you type here into its
                                    // predictions/dictionary. Honouring it is up to
                                    // the keyboard app — it's a request, not
                                    // something we can enforce (Gboard/Samsung do).
                                    keyboardOptions = KeyboardOptions(
                                        imeAction = if (ChatSettings.enterIsSend) ImeAction.Send else ImeAction.Default,
                                        platformImeOptions = if (PrivacySettings.incognitoKeyboard)
                                            androidx.compose.ui.text.input.PlatformImeOptions("flagNoPersonalizedLearning")
                                        else null
                                    ),
                                    keyboardActions = if (ChatSettings.enterIsSend)
                                        KeyboardActions(onSend = { sendCurrentMessage() }) else KeyboardActions.Default,
                                    // Colour + underline any URL the user types.
                                    visualTransformation = LinkUrlTransformation(),
                                    decorationBox = { innerTextField ->
                                        Box(contentAlignment = Alignment.CenterStart) {
                                            if (textInput.isEmpty()) {
                                                val placeholder = if (editingMessage != null) "Edit message" else "Message"
                                                Text(placeholder, color = AppTheme.textPrimary.copy(0.3f), fontSize = 16.sp)
                                            }
                                            innerTextField()
                                        }
                                    }
                                )
                                // Emoji button removed (user request) — emoji
                                // input rides the system keyboard; the picker
                                // sheet still serves the reaction bar's
                                // expanded search. `if (false)` keeps the
                                // wiring compilable for easy restoration.
                                if (false) IconButton(
                                    onClick = {
                                        if (emojiPickerOpen) {
                                            emojiPickerOpen = false
                                        } else {
                                            focusManager.clearFocus()
                                            keyboardController?.hide()
                                            emojiPickerOpen = true
                                        }
                                    },
                                    modifier = Modifier.size(24.dp)
                                ) {
                                    Icon(
                                        painter = androidx.compose.ui.res.painterResource(R.drawable.ic_smile_face_gray),
                                        contentDescription = "Insert emoji",
                                        tint = Color.Unspecified,
                                        modifier = Modifier.size(22.dp)
                                    )
                                }
                                // The mic used to live HERE, as a 20 dp glyph
                                // tucked inside the text field. Recording a voice
                                // note is not a text-field affordance — it is its
                                // own way of sending a message — so it now stands
                                // outside the bar as a real button. See the
                                // trailing slot below.
                            }
                            if (richComposer) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(start = 6.dp, end = 6.dp, bottom = 3.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    RichToolButton(attachMenuOpen || imagePickerOpen, "Attach", onClick = {
                                        if (imagePickerOpen) imagePickerOpen = false
                                        else attachMenuOpen = !attachMenuOpen
                                    }) { tint ->
                                        Icon(
                                            if (attachMenuOpen || imagePickerOpen) AppIcons.Close else AppIcons.Add,
                                            contentDescription = null,
                                            tint = tint,
                                            modifier = Modifier.size(19.dp)
                                        )
                                    }
                                    RichToolButton(false, "Record a voice message", onClick = startRecording) { tint ->
                                        Icon(SFIcons.MicFill, contentDescription = null, tint = tint, modifier = Modifier.size(18.dp))
                                    }
                                    Spacer(Modifier.weight(1f))
                                    androidx.compose.animation.AnimatedVisibility(
                                        visible = textInput.isNotBlank(),
                                        enter = fadeIn(tween(140)) + scaleIn(
                                            spring(dampingRatio = 0.62f, stiffness = Spring.StiffnessMedium),
                                            initialScale = 0.4f
                                        ),
                                        exit = fadeOut(tween(120)) + scaleOut(tween(140), targetScale = 0.4f)
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .heightIn(min = 40.dp)
                                                .widthIn(min = 46.dp)
                                                .clickable(
                                                    interactionSource = remember { MutableInteractionSource() },
                                                    indication = null,
                                                    onClick = sendCurrentMessage
                                                ),
                                            contentAlignment = Alignment.Center
                                        ) { sendButton(32.dp) }
                                    }
                                }
                            }
                        }
                    }

                    // One slot, always occupied, matching the + on the far
                    // side. Empty field shows the voice button; the moment
                    // there is something to send it crossfades into the accent
                    // send disc. The old bar left this space EMPTY until you
                    // typed, so the composer visibly changed width mid-thought.
                    if (!richComposer) AnimatedContent(
                        targetState = textInput.isNotBlank() || botChat.info != null,
                        transitionSpec = {
                            (fadeIn(tween(140)) + scaleIn(tween(180), initialScale = 0.7f)) togetherWith
                                (fadeOut(tween(120)) + scaleOut(tween(160), targetScale = 0.7f))
                        },
                        label = "SendIcon"
                    ) { hasText ->
                            if (hasText) {
                                sendButton(42.dp)
                            } else {
                                GlassIconButton(
                                    onClick = startRecording,
                                    backdrop = chatContentBackdrop,
                                    icon = SFIcons.MicFill,
                                    contentDescription = null,
                                    size = 42.dp,
                                    iconSize = 21.dp
                                )
                            }
                        }
                    }
                }
                    }
                }
            }
        }

        // ═══════════════ FULLSCREEN MEDIA VIEWER ═══════════════
        // Unified viewer. Whether the user tapped an image or a video bubble, we
        // open a HorizontalPager seeded with the entire chat's media list at the
        // tapped item's index. Swiping left/right walks through attachments without
        // dismiss/reopen. Per-page video state is cached in `VideoPlayerCache`, so
        // a page that scrolls off and back resumes from the same frame instantly.
        AnimatedVisibility(
            visible = fullscreenMedia != null,
            enter = fadeIn(animationSpec = tween(180)) + scaleIn(
                initialScale = 0.88f,
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioMediumBouncy,
                    stiffness = Spring.StiffnessMediumLow
                )
            ),
            exit = fadeOut(animationSpec = tween(160)) +
                scaleOut(targetScale = 0.94f, animationSpec = tween(200, easing = FastOutSlowInEasing))
        ) {
            val viewer = fullscreenMedia
            if (viewer != null) {
                FullscreenMediaViewer(
                    items = viewer.items,
                    startIndex = viewer.startIndex,
                    onDismiss = { fullscreenMedia = null }
                )
            }
        }

        androidx.activity.compose.BackHandler(enabled = emojiPickerOpen) {
            emojiPickerOpen = false
        }
        if (locationChooserOpen) {
            LocationShareSheet(
                // Live sharing is 1:1 for now: it addresses one recipient, and
                // fanning positions out to a group needs its own routing.
                canShareLive = groupId == null && secretChatId == null && recipient.isNotBlank(),
                live = LiveLocation.outgoing,
                onSendPin = { locationChooserOpen = false; shareLocation() },
                onStartLive = { ms -> locationChooserOpen = false; startLiveLocation(ms) },
                onStopLive = { locationChooserOpen = false; LiveLocation.stop(context) },
                onDismiss = { locationChooserOpen = false }
            )
        }

        androidx.activity.compose.BackHandler(enabled = attachMenuOpen) {
            attachMenuOpen = false
        }

        // ═══════════════ ATTACHMENT MENU (+) ═══════════════
        // Tap-scrim first (drawn under the menu) so a tap outside dismisses it.
        if (attachMenuOpen) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = { attachMenuOpen = false }
                    )
            )
        }
        AnimatedVisibility(
            visible = attachMenuOpen,
            enter = scaleIn(
                initialScale = 0.85f,
                transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0f, 1f),
                animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMediumLow)
            ) + fadeIn(tween(160)),
            exit = scaleOut(
                targetScale = 0.85f,
                transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0f, 1f),
                animationSpec = tween(160)
            ) + fadeOut(tween(140)),
            modifier = Modifier
                .align(Alignment.BottomStart)
                .navigationBarsPadding()
                .imePadding()
                .padding(
                    start = 14.dp,
                    bottom = richBarClearance(96.dp)
                )
        ) {
            AttachmentMenu(
                backdrop = chatContentBackdrop,
                onGallery = { attachMenuOpen = false; imagePickerOpen = true },
                onFiles = { attachMenuOpen = false; filePickerLauncher.launch("*/*") },
                onMusic = { attachMenuOpen = false; filePickerLauncher.launch("audio/*") },
                onLocation = {
                    attachMenuOpen = false
                    if (LocationShare.hasPermission(context)) locationChooserOpen = true
                    else locationPermLauncher.launch(arrayOf(
                        android.Manifest.permission.ACCESS_FINE_LOCATION,
                        android.Manifest.permission.ACCESS_COARSE_LOCATION
                    ))
                },
                onContacts = {
                    attachMenuOpen = false
                    // The system picker grants exactly one contact, so this
                    // needs no READ_CONTACTS prompt of our own.
                    runCatching { contactPickerLauncher.launch(null) }.onFailure {
                        android.widget.Toast.makeText(
                            context, "No contacts app available", android.widget.Toast.LENGTH_SHORT
                        ).show()
                    }
                },
                // Channel owners can post polls (the server only tallies polls
                // in channels / public spaces).
                onPoll = if (chatIsChannel && isChannelOwner) {
                    { attachMenuOpen = false; showPollComposer = true }
                } else null,
                // Events belong to groups. Not offered in a DM (nobody to
                // invite) or a comments thread (it belongs to the feed). The
                // server re-checks admin-only groups, so this is only about not
                // offering an action that would be refused.
                onEvent = if (isGroup && !isComments && groupId != null) {
                    { attachMenuOpen = false; creatingEvent = true }
                } else null,
                // One person, one phone-to-phone link. Not in groups, channels
                // or comments, and not with yourself.
                offlineActive = offlineChat.mode,
                onOffline = if (!isGroup && !isComments && recipient.lowercase() != user.username.lowercase()) {
                    { attachMenuOpen = false; if (offlineChat.mode) offlineChat.stop() else offlineChat.start(offlineChat.session.way) }
                } else null
            )
        }
        // ═══════════════ EVENTS ═══════════════
        // Both pages slide in from the right like every other page. The editor
        // pushes over the details page when editing (and over the chat when
        // creating); the details page eases left and dims underneath it, then
        // comes back — updated — when the editor closes.
        //
        // Details are resolved by id against the live list, so an RSVP arriving
        // over the socket while the page is open updates it underneath. The last
        // event / editor target is held so each page keeps its content while it
        // slides out.
        val viewedEvent = openEventId?.let { id -> groupEvents.firstOrNull { it.id == id } }
        val lastViewedEvent = remember { mutableStateOf<GroupEvent?>(null) }
        if (viewedEvent != null) SideEffect { lastViewedEvent.value = viewedEvent }
        val eventEditorOpen = creatingEvent || editingEvent != null
        val lastEditorTarget = remember { mutableStateOf<GroupEvent?>(null) }
        if (eventEditorOpen) SideEffect { lastEditorTarget.value = editingEvent }
        val eventPageSpec = tween<IntOffset>(320, easing = FastOutSlowInEasing)
        val eventUnder by animateFloatAsState(
            if (eventEditorOpen && viewedEvent != null) 1f else 0f,
            tween(320, easing = FastOutSlowInEasing), label = "eventUnder"
        )
        AnimatedVisibility(
            visible = viewedEvent != null && groupId != null,
            enter = slideInHorizontally(eventPageSpec) { it },
            exit = slideOutHorizontally(eventPageSpec) { it },
            modifier = Modifier.fillMaxSize().graphicsLayer { translationX = -size.width * 0.25f * eventUnder }
        ) {
            val ev = viewedEvent ?: lastViewedEvent.value
            val gid = groupId
            if (ev != null && gid != null) {
                Box(Modifier.fillMaxSize()) {
                    EventDetailsScreen(
                        event = ev,
                        groupId = gid,
                        groupName = groupName ?: recipient,
                        currentUser = user.username,
                        groupCreator = groupOwner,
                        groupAdminOnly = groupAdminOnly,
                        members = groupMembers,
                        backdrop = masterBackdrop,
                        onPatch = { e -> groupEvents = groupEvents.map { if (it.id == e.id) e else it } },
                        onUpdated = { detail -> groupEvents = detail.events },
                        onEdit = { editingEvent = ev },
                        onClose = { openEventId = null; openEventAlarm = false },
                        startOnAlarm = openEventAlarm
                    )
                    if (eventUnder > 0.01f) Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.14f * eventUnder)))
                }
            }
        }
        // Creating / editing. On success the group detail comes back with the
        // full list, so the local copy is replaced rather than patched.
        AnimatedVisibility(
            visible = eventEditorOpen && groupId != null,
            enter = slideInHorizontally(eventPageSpec) { it },
            exit = slideOutHorizontally(eventPageSpec) { it },
            modifier = Modifier.fillMaxSize()
        ) {
            val gid = groupId
            if (gid != null) {
                EventEditorScreen(
                    groupId = gid,
                    groupName = groupName ?: recipient,
                    existing = if (eventEditorOpen) editingEvent else lastEditorTarget.value,
                    currentUser = user.username,
                    backdrop = masterBackdrop,
                    onSaved = { detail ->
                        groupEvents = detail.events
                        val nowMs = System.currentTimeMillis()
                        groupEventBanner = detail.events
                            .filter { !it.cancelled && it.startMs > nowMs }
                            .minByOrNull { it.startMs }
                        creatingEvent = false
                        editingEvent = null
                    },
                    onClose = { creatingEvent = false; editingEvent = null }
                )
            }
        }
        // (The editor and the details screen handle Back themselves — the
        // editor asks before throwing away unsaved changes, and each pops its
        // own sub-pages first.)

        // Just said "going" on a card, in an event whose host set an alarm.
        EventAlarmNotice(
            event = eventNotice?.let { id -> groupEvents.firstOrNull { it.id == id } },
            backdrop = masterBackdrop,
            onOk = { eventNotice = null },
            onManage = {
                val id = eventNotice
                eventNotice = null
                if (id != null) { openEventAlarm = true; openEventId = id }
            },
            onTurnOff = {
                val id = eventNotice
                eventNotice = null
                val ev = groupEvents.firstOrNull { it.id == id }
                val gid = groupId
                if (ev != null && gid != null) scope.launch {
                    eventAnswerJob[0]?.join()
                    val plan = EventAlarms.planOf(context, ev.id).copy(off = true)
                    val ok = EventAlarms.setPlan(context, gid, groupName ?: recipient, ev, plan, ev.isParticipating(user.username))
                    android.widget.Toast.makeText(
                        context, if (ok) "Alarm off for this event" else "Saved on this phone — it will sync when you're online",
                        android.widget.Toast.LENGTH_SHORT
                    ).show()
                }
            }
        )

        // ═══════════════ POLL COMPOSER (channel owner) ═══════════════
        if (showPollComposer) {
            PollComposerSheet(
                onDismiss = { showPollComposer = false },
                onCreate = { q, opts, multiple, quiz, correct ->
                    socket?.emit("create_poll", JSONObject().apply {
                        put("chatId", groupId)
                        put("question", q)
                        put("options", org.json.JSONArray().apply { opts.forEach { put(it) } })
                        put("multiple", multiple)
                        put("quiz", quiz)
                        put("correct", correct)
                    })
                }
            )
        }
        // File send-preview dialog.
        pendingFileUri?.let { uri ->
            FilePreviewDialog(
                initialName = pendingFileName,
                sizeBytes = pendingFileSize,
                skinImageUri = pendingFileSkin,
                onPickSkin = { fileSkinPickerLauncher.launch("image/*") },
                onSend = { name, caption ->
                    val skin = pendingFileSkin
                    pendingFileUri = null
                    pendingFileSkin = null
                    sendFile(uri, name, pendingFileSize, caption, skin)
                },
                onDismiss = { pendingFileUri = null; pendingFileSkin = null }
            )
        }

        // ═══════════════ IMAGE PICKER ═══════════════
        // Slides up from the bottom over the input bar with a soft spring. Dismissed
        // via the close X in its header, by tapping the + button again, or by
        // selecting an image (which hands off to the preview overlay).
        AnimatedVisibility(
            visible = imagePickerOpen && pendingImageUri == null && !inAppCameraOpen,
            enter = slideInVertically(
                initialOffsetY = { it },
                animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessLow)
            ) + fadeIn(animationSpec = tween(220)),
            exit = slideOutVertically(
                targetOffsetY = { it },
                animationSpec = tween(260, easing = FastOutSlowInEasing)
            ) + fadeOut(animationSpec = tween(180)),
            modifier = Modifier.align(Alignment.BottomCenter)
        ) {
            // Sheet reaches the very bottom of the screen; navigation-bar inset is
            // handled inside the sheet so the controls don't slide under the system bar.
            Box(modifier = Modifier.imePadding()) {
                ImagePicker(
                    masterBackdrop = masterBackdrop,
                    onClose = { imagePickerOpen = false },
                    onImageSelected = { uri ->
                        pendingImageUri = uri
                        pendingImageCaption = ""
                    },
                    onImagesSelected = { uris, cap ->
                        // Multi-send: fire each image through the same uploader with the
                        // shared caption attached to every one.
                        uris.forEach { uri -> sendImage(uri, cap) }
                        imagePickerOpen = false
                    },
                    onOpenCamera = { inAppCameraOpen = true }
                )
            }
        }

        // ═══════════════ IN-APP CAMERA ═══════════════
        AnimatedVisibility(
            visible = inAppCameraOpen,
            enter = fadeIn(animationSpec = tween(220)) +
                scaleIn(initialScale = 0.96f, animationSpec = tween(240, easing = FastOutSlowInEasing)),
            exit = fadeOut(animationSpec = tween(180)) +
                scaleOut(targetScale = 0.96f, animationSpec = tween(220, easing = FastOutSlowInEasing))
        ) {
            InAppCameraScreen(
                onCapture = { uri ->
                    inAppCameraOpen = false
                    pendingImageUri = uri
                    pendingImageCaption = ""
                },
                onCancel = { inAppCameraOpen = false }
            )
        }

        // ═══════════════ IMAGE PREVIEW (after selection) ═══════════════
        // Full-screen overlay showing the chosen image with an optional caption and a
        // Send / Cancel pair. Send uploads + dispatches an [IMAGE] message; Cancel
        // returns to the picker.
        AnimatedVisibility(
            visible = pendingImageUri != null,
            enter = fadeIn(animationSpec = tween(220)) +
                scaleIn(initialScale = 0.94f, animationSpec = tween(260, easing = FastOutSlowInEasing)),
            exit = fadeOut(animationSpec = tween(180))
        ) {
            val previewUri = pendingImageUri
            if (previewUri != null) {
                ImagePreviewOverlay(
                    imageUri = previewUri,
                    caption = pendingImageCaption,
                    onCaptionChange = { pendingImageCaption = it },
                    isSending = isUploadingImage,
                    onCancel = { pendingImageUri = null; pendingImageCaption = "" },
                    onSend = { sendImage(previewUri, pendingImageCaption) }
                )
            }
        }

        // ═══════════════ CONTEXT MENU OVERLAY ═══════════════
        // Drawn last so it sits above the LazyColumn, header, and footer. The dim scrim
        // and re-positioned-bubble + menu live here.
        val ctxMsg = contextMenuMessage
        val anchor = menuAnchorRect
        if (ctxMsg != null && anchor != null) {
            MessageContextOverlay(
                msg = ctxMsg,
                anchorRect = anchor,
                backdrop = chatContentBackdrop,
                onDismiss = dismissMenu,
                onReply = { replyingTo = ctxMsg; editingMessage = null },
                onEdit = {
                    editingMessage = ctxMsg
                    replyingTo = null
                    val d = RichText.decode(ctxMsg.text)
                    textInput = d.text
                    richStyles = d.styles
                    richSelection = androidx.compose.ui.text.TextRange(d.text.length)
                },
                pinLabel = if (isGroup && !chatIsChannel && !isComments && !ctxMsg.id.startsWith("local-") &&
                    (viewerOwnsGroup || !groupOnlyOwnerPins)
                ) (if (groupPinnedMessageId == ctxMsg.id) "Unpin" else "Pin") else null,
                onPin = {
                    val unpin = groupPinnedMessageId == ctxMsg.id
                    groupPinnedMessageId = if (unpin) null else ctxMsg.id
                    socket?.emit("pin_message", JSONObject().apply {
                        put("chatId", groupId)
                        put("messageId", if (unpin) JSONObject.NULL else ctxMsg.id)
                    })
                },
                onCopy = {
                    val cb = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                    cb.setPrimaryClip(android.content.ClipData.newPlainText("message", RichText.plain(ctxMsg.text)))
                    android.widget.Toast.makeText(context, "Copied", android.widget.Toast.LENGTH_SHORT).show()
                },
                onForward = {
                    forwardingMessage = ctxMsg
                    scope.launch {
                        // Fresh inbox each open — the user might have new chats
                        // since they last visited home.
                        forwardChats = NetworkModule.getChats(user.username)
                    }
                },
                onSaveToNotes = {
                    sendToNotesMessage = ctxMsg
                },
                onDelete = {
                    messages = messages.map {
                        if (it.id == ctxMsg.id) it.copy(text = "", isDeleted = true) else it
                    }
                    if (isComments) socket?.emit("delete_comment", JSONObject().apply { put("id", ctxMsg.id) })
                    else socket?.emit("delete_message", JSONObject().apply { put("messageId", ctxMsg.id) })
                },
                onSaveImage = {
                    // Decoded URL from the [IMAGE]url|wxh|caption payload.
                    val url = ctxMsg.text.removePrefix("[IMAGE]")
                        .split('|', limit = 3).getOrNull(0).orEmpty()
                    val absUrl = NetworkModule.absoluteUrl(url)
                    if (absUrl.isBlank()) return@MessageContextOverlay
                    scope.launch {
                        val ok = saveImageToGallery(context, absUrl)
                        android.widget.Toast.makeText(
                            context,
                            if (ok) "Saved to Photos" else "Failed to save image",
                            android.widget.Toast.LENGTH_SHORT
                        ).show()
                    }
                },
                onShareImage = {
                    val url = ctxMsg.text.removePrefix("[IMAGE]")
                        .split('|', limit = 3).getOrNull(0).orEmpty()
                    val absUrl = NetworkModule.absoluteUrl(url)
                    if (absUrl.isBlank()) return@MessageContextOverlay
                    val intent = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(android.content.Intent.EXTRA_TEXT, absUrl)
                    }
                    context.startActivity(android.content.Intent.createChooser(intent, "Share image"))
                },
                onSaveVideo = {
                    // [VIDEO]videoUrl|thumbUrl|wxh|caption — pull the mp4 url.
                    val parts = ctxMsg.text.removePrefix("[VIDEO]").split('|', limit = 4)
                    val videoUrl = parts.getOrNull(0)?.takeIf { it.isNotBlank() }
                    val absUrl = videoUrl?.let { NetworkModule.absoluteUrl(it) }
                    if (absUrl.isNullOrBlank()) {
                        android.widget.Toast.makeText(
                            context, "No video to save", android.widget.Toast.LENGTH_SHORT
                        ).show()
                        return@MessageContextOverlay
                    }
                    scope.launch {
                        val ok = saveVideoToGallery(context, absUrl)
                        android.widget.Toast.makeText(
                            context,
                            if (ok) "Saved to Movies" else "Failed to save video",
                            android.widget.Toast.LENGTH_SHORT
                        ).show()
                    }
                },
                onShareVideo = {
                    val parts = ctxMsg.text.removePrefix("[VIDEO]").split('|', limit = 4)
                    val videoUrl = parts.getOrNull(0)?.takeIf { it.isNotBlank() }
                    val absUrl = videoUrl?.let { NetworkModule.absoluteUrl(it) }
                    if (absUrl.isNullOrBlank()) return@MessageContextOverlay
                    val intent = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(android.content.Intent.EXTRA_TEXT, absUrl)
                    }
                    context.startActivity(android.content.Intent.createChooser(intent, "Share video"))
                },
                // Reactions everywhere: DMs, groups, channel posts and comments
                // all take the Telegram-style bar; channels can switch it off.
                onReact = if (!chatIsChannel || channelReactionsOn || isComments)
                    ({ emoji -> channelReact(ctxMsg, emoji) }) else null,
                currentReaction = myReactionOf(ctxMsg.reactions, user.username)
            )
        }

        // ═══════════════ SELECTION CONTEXT MENU (compact) ═══════════════
        // Fires when the user taps an already-selected bubble while in
        // selection mode. Same overlay component reused with compact=true
        // so it shows only Delete / Copy / Forward / Send to Notes.
        val selCtxMsg = selectionMenuMessage
        if (selCtxMsg != null && menuAnchorRect != null) {
            MessageContextOverlay(
                msg = selCtxMsg,
                anchorRect = menuAnchorRect!!,
                backdrop = chatContentBackdrop,
                onDismiss = { selectionMenuMessage = null; menuAnchorRect = null },
                onReply = {},
                onEdit = {},
                onCopy = {
                    val cb = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                    cb.setPrimaryClip(android.content.ClipData.newPlainText("message", RichText.plain(selCtxMsg.text)))
                    android.widget.Toast.makeText(context, "Copied", android.widget.Toast.LENGTH_SHORT).show()
                },
                onForward = {
                    forwardingMessage = selCtxMsg
                    scope.launch {
                        forwardChats = NetworkModule.getChats(user.username)
                    }
                    clearSelection()
                },
                onSaveToNotes = {
                    sendToNotesMessage = selCtxMsg
                    selectionMenuMessage = null
                },
                onDelete = {
                    val toDelete = selectedIds.toSet()
                    messages = messages.map {
                        if (it.id in toDelete) it.copy(text = "", isDeleted = true) else it
                    }
                    val s = socket
                    toDelete.forEach { id ->
                        if (isComments) s?.emit("delete_comment", JSONObject().apply { put("id", id) })
                        else s?.emit("delete_message", JSONObject().apply { put("messageId", id) })
                    }
                    clearSelection()
                },
                compact = true
            )
        }

        // === FORWARD SHEET ===
        // Slides up over the chat when the user picks `Forward` in the
        // context menu. Tapping a chat row sends the original message's
        // payload to that recipient via the same `send_message` socket
        // event we use for normal sends — so attachments, replies, etc.
        // forward intact.
        // The bot's commands, rising from the menu button at the bottom-left.
        // A tap anywhere else closes them.
        BotCommandOverlay(botChat)

        AnimatedVisibility(
            visible = forwardingMessage != null,
            enter = fadeIn(tween(180)) + slideInVertically(
                animationSpec = tween(220),
                initialOffsetY = { it / 4 }
            ),
            exit = fadeOut(tween(160)) + slideOutVertically(
                animationSpec = tween(200),
                targetOffsetY = { it / 4 }
            )
        ) {
            val msgToForward = forwardingMessage
            if (msgToForward != null) {
                ForwardSheet(
                    messageText = msgToForward.text,
                    chats = forwardChats,
                    masterBackdrop = masterBackdrop,
                    onDismiss = { forwardingMessage = null },
                    onForwardToChat = { target ->
                        val s = socket
                        if (s != null && s.connected()) {
                            // `msgToForward.text` is plaintext here because
                            // decryptForView ran when we loaded the bubble.
                            // Re-encrypt against the FORWARD target's
                            // trusted device set (not the current chat's
                            // peer set); fetch on demand. Own devices come
                            // from the in-memory `ownDevices` we already
                            // loaded for this screen.
                            scope.launch {
                                val targetDevices = TrustedDeviceKeysCache.getAllFresh(context, target.name)
                                // Same policy as any send: E2E3 when possible, never plaintext.
                                val payload = when (val r = SecureSend.sealDirect(context, user.username, target.name, msgToForward.text, false)) {
                                    is SecureSend.Result.Ok -> r.wire
                                    is SecureSend.Result.Refused -> {
                                        android.widget.Toast.makeText(context, SecureSend.message(r.reason), android.widget.Toast.LENGTH_LONG).show()
                                        return@launch
                                    }
                                }
                                s.emit("send_message", JSONObject().apply {
                                    put("sender", user.username)
                                    put("recipient", target.name)
                                    put("text", payload)
                                })
                                onMessageSent(target.name)
                            }
                            android.widget.Toast.makeText(
                                context,
                                "Forwarded to ${target.name}",
                                android.widget.Toast.LENGTH_SHORT
                            ).show()
                        } else {
                            android.widget.Toast.makeText(
                                context,
                                "Not connected — couldn't forward",
                                android.widget.Toast.LENGTH_SHORT
                            ).show()
                        }
                        forwardingMessage = null
                    },
                    onForwardToSelf = {
                        // Saved Messages: target is self. Use only our own
                        // trusted device set as both recipient and sender —
                        // that single device list collapses to one wrap per
                        // device, and any of them can decrypt the result.
                        val s = socket
                        if (s != null && s.connected()) {
                            val selfText = msgToForward.text
                            scope.launch {
                                when (val r = SecureSend.sealDirect(context, user.username, user.username, selfText, false)) {
                                    is SecureSend.Result.Ok -> s.emit("send_message", JSONObject().apply {
                                        put("sender", user.username)
                                        put("recipient", user.username)
                                        put("text", r.wire)
                                    })
                                    is SecureSend.Result.Refused ->
                                        android.widget.Toast.makeText(context, SecureSend.message(r.reason), android.widget.Toast.LENGTH_LONG).show()
                                }
                            }
                            onMessageSent(user.username)
                            android.widget.Toast.makeText(
                                context,
                                "Saved to your messages",
                                android.widget.Toast.LENGTH_SHORT
                            ).show()
                        }
                        forwardingMessage = null
                    }
                )
            }
        }

        // ═══════════════ SAVE-TO-NOTES SHEET ═══════════════
        // Triggered by the "Save to Notes" entry in the message context
        // menu. Full-screen sheet with checkboxes so the user can fan
        // out one chat message into any number of existing notes (and
        // optionally a brand-new note) in a single confirm.
        // Sheet drives its own open + close animations through an internal
        // Animatable so the X-button click and the swipe-down gesture both
        // play the SAME 250ms slide-out. The parent's job is only to
        // mount / unmount when the message reference flips — no
        // AnimatedVisibility wrapper here, that previously fought the
        // internal offset and caused the X dismiss to look instant.
        sendToNotesMessage?.let { msgForNotes ->
            SendToNotesSheet(
                messageText = msgForNotes.text,
                userId = user.id,
                masterBackdrop = masterBackdrop,
                onDismiss = { sendToNotesMessage = null }
            )
        }

        // ═══════════════ CHANNEL COMMENTS PAGE ═══════════════
        // Slides in from the right when a post's comment bar is tapped. It is
        // simply ANOTHER ChatScreen in comments mode — the regular chat
        // frontend (wallpaper, bubbles, composer, pickers, context menu) with
        // history/sends/lives routed to the comment endpoints.
        AnimatedVisibility(
            visible = commentsForPost != null,
            enter = slideInHorizontally(
                animationSpec = tween(durationMillis = 280, easing = FastOutSlowInEasing),
                initialOffsetX = { it }
            ),
            exit = slideOutHorizontally(
                animationSpec = tween(durationMillis = 280, easing = FastOutSlowInEasing),
                targetOffsetX = { it }
            ),
            modifier = Modifier.fillMaxSize()
        ) {
            // Keep the last non-null post during the exit animation.
            val postForComments = remember(commentsForPost) { commentsForPost }
            postForComments?.let { p ->
                // key() forces fresh thread state when a different post's
                // comments are opened (the nested instance keys its state on
                // `recipient`, which is constant here).
                androidx.compose.runtime.key(p.id) {
                    Box(Modifier.fillMaxSize().background(AppTheme.screenBg)) {
                        ChatScreen(
                            user = user,
                            recipient = "Comments",
                            groupId = groupId,
                            groupName = "Comments",
                            groupAvatar = null,
                            groupMembers = emptyList(),
                            masterBackdrop = masterBackdrop,
                            onBack = { commentsForPost = null },
                            commentsFor = messages.firstOrNull { it.id == p.id } ?: p
                        )
                    }
                }
            }
        }

        // ═══════════════ USER INFO PAGE ═══════════════
        // Slides in from the right when the user taps the recipient
        // avatar or username pill in the chat header. Contains the
        // recipient's profile, quick action tiles (Block, Call, Video,
        // Watch Together) and a 3-dot AppDropdown (Share, Edit, Mute,
        // Delete, Secret Chat). Rendered last so it sits above every
        // other overlay — once it's open, the chat behind is fully
        // covered until the chevron / system-back closes it.
        // The avatar, name and presence flying between header and profile.
        if (!isGroup && !isComments) ProfileMorphOverlay(
            profileMorph,
            name = ContactStore.displayName(recipient),
            avatarUrl = recipientAvatar,
            online = recipientOnline,
            statusText = stringResource(if (recipientOnline) R.string.chat_online else R.string.chat_last_seen_recently),
        )
        // The profile, revealed by a circle from the header's avatar.
        ProfileMorphHost(profileMorph, chatContentBackdrop, modifier = Modifier.fillMaxSize()) {
            if (isGroup) {
                // Groups are not people — show the group-shaped page
                // (photo + name + quick actions + member roster) instead
                // of the 1:1 @handle / presence / Block-Call card.
                GroupInfoScreen(
                    groupId = groupId,
                    groupName = groupName ?: recipient,
                    groupAvatar = groupAvatarState,
                    members = groupMembers,
                    currentUsername = user.username,
                    masterBackdrop = masterBackdrop,
                    isMuted = groupMuted,
                    messages = messages,
                    onBack = { showUserInfo = false },
                    onMute = {
                        val newVal = !groupMuted
                        groupMuted = newVal
                        MuteStore.setMuted(context, groupId, newVal)
                        scope.launch { NetworkModule.setChatMuted(groupId, newVal) }
                        android.widget.Toast.makeText(
                            context,
                            if (newVal) "Muted" else "Unmuted",
                            android.widget.Toast.LENGTH_SHORT
                        ).show()
                    },
                    onSearch = {
                        showUserInfo = false
                        showChatSearch = true
                    },
                    onShare = {
                        val intent = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(
                                android.content.Intent.EXTRA_TEXT,
                                "Join \"${groupName ?: recipient}\" on Alline"
                            )
                        }
                        context.startActivity(
                            android.content.Intent.createChooser(intent, "Share group")
                        )
                    },
                    onLeave = { showLeaveConfirm = true },
                    onAvatarChanged = { groupAvatarState = it },
                    disappearingTtlMs = disappearingTtlMs,
                    onDisappearing = { showDisappearingSheet = true },
                    onDetailChanged = { d -> applyGroupDetail(d) },
                    joinRequestCount = joinRequests.size,
                    onManageJoinRequests = { showJoinRequestsManager = true }
                )
            } else {
            UserInfoScreen(
                morph = profileMorph,
                recipient = recipient,
                recipientOnline = recipientOnline,
                lastSeenAt = recipientLastSeenAt,
                isBlockedByMe = recipientBlockedByMe,
                // Read live rather than cached: a timed mute lapses on its own,
                // so the menu has to reflect the clock, not a stale flag.
                isMuted = MuteStore.isMuted(context, recipient),
                onBack = { showUserInfo = false },
                securityLabel = securityInfo?.let {
                    when (SafetyStore.status(context, user.username, recipient, it.peerFp)) {
                        SafetyStore.Status.VERIFIED -> "Verified"
                        SafetyStore.Status.CHANGED -> "Changed — verify again"
                        SafetyStore.Status.UNVERIFIED -> "Not verified"
                    }
                },
                onVerifySecurity = { showSecurityCode = true },
                // Call tile = audio call (new AudioCallContent UI),
                // Video tile = video call (existing CallScreen UI).
                onStartCall = {
                    showUserInfo = false
                    onStartVoiceCall()
                },
                onStartVideoCall = {
                    showUserInfo = false
                    onStartCall()
                },
                onBlock = {
                    if (recipientBlockedByMe) {
                        // Unblock is a single-tap action: optimistic
                        // local flip, network call, toast.
                        scope.launch {
                            val ok = NetworkModule.unblockUser(recipient)
                            if (ok) {
                                recipientBlockedByMe = false
                                android.widget.Toast.makeText(
                                    context, "Unblocked @${recipient.lowercase()}",
                                    android.widget.Toast.LENGTH_SHORT
                                ).show()
                            } else {
                                android.widget.Toast.makeText(
                                    context, "Could not unblock — try again",
                                    android.widget.Toast.LENGTH_SHORT
                                ).show()
                            }
                        }
                    } else {
                        // Block opens a confirmation dialog; the
                        // network call only fires after the user
                        // taps "Block" on the dialog.
                        showBlockConfirm = true
                    }
                },
                onWatchTogether = {
                    // Pick a video, then ring them — see watch/WatchPicker.kt.
                    com.alline.chat.watch.WatchManager.openPicker(recipient)
                },
                onShare = {
                    val intent = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(
                            android.content.Intent.EXTRA_TEXT,
                            "Chat with @${recipient.lowercase()} on Alline: " +
                                "https://allinechat.com/u/${recipient.lowercase()}"
                        )
                    }
                    context.startActivity(
                        android.content.Intent.createChooser(intent, "Share contact")
                    )
                },
                // Edit = "save/edit this person in my address book". Opens the
                // Contacts tab's own sheet, seeded from their Alline profile
                // when they aren't saved yet, so the photo/name/number are
                // already filled in and the user only changes what they want.
                onEdit = {
                    showUserInfo = false
                    val saved = ContactStore.forUsername(recipient)
                    if (saved != null) editingContact = saved
                    else scope.launch {
                        // Seed the draft BEFORE opening: the sheet snapshots its
                        // fields on first composition, so anything that lands
                        // afterwards would never reach the inputs.
                        val u = runCatching { NetworkModule.searchUser(recipient).user }.getOrNull()
                        editingContact = Contact(
                            id = ContactStore.newId(),
                            name = u?.name?.takeIf { it.isNotBlank() } ?: recipient,
                            username = recipient,
                            avatar = u?.avatar
                        )
                    }
                },
                // Already muted? The menu entry lifts it. Otherwise it opens
                // the "For how long?" sheet.
                onMute = {
                    showUserInfo = false
                    if (MuteStore.isMuted(context, recipient)) {
                        MuteStore.unmute(context, recipient)
                        scope.launch { NetworkModule.setChatMuted(recipient, false) }
                        android.widget.Toast.makeText(
                            context, "Unmuted", android.widget.Toast.LENGTH_SHORT
                        ).show()
                    } else showMuteSheet = true
                },
                onDelete = {
                    android.widget.Toast.makeText(
                        context, "Delete — coming soon", android.widget.Toast.LENGTH_SHORT
                    ).show()
                },
                disappearingTtlMs = disappearingTtlMs,
                onDisappearing = { showDisappearingSheet = true },
                onSecretChat = {
                    showUserInfo = false
                    when {
                        // Inside the secret chat, the menu ends it — which
                        // deletes the conversation and its history for both.
                        secretOn -> scope.launch {
                            if (NetworkModule.secretChat("off", recipient)) {
                                android.widget.Toast.makeText(
                                    context, "Secret chat ended", android.widget.Toast.LENGTH_SHORT
                                ).show()
                                onBack()
                            }
                        }
                        secretRequestFrom != null -> android.widget.Toast.makeText(
                            context, "There's already a request open", android.widget.Toast.LENGTH_SHORT
                        ).show()
                        else -> showSecretConfirm = true
                    }
                }
            )
            }
        }

        // ─── Security code ───
        // Above the profile page, which is where it's usually opened from.
        if (showSecurityCode) {
            SecurityCodeScreen(
                me = user.username,
                peer = recipient,
                onBack = {
                    showSecurityCode = false
                    securityCheck++   // re-read verified state / notice
                }
            )
        }

        // ─── Save / edit this person as a contact ────────────────────
        // The Contacts tab's own sheet, not a copy of it. Saving writes to the
        // same local address book, so the new name immediately relabels this
        // chat's header, the chat list and their profile.
        editingContact?.let { draft ->
            val alreadySaved = ContactStore.contacts.any { it.id == draft.id }
            ContactEditSheet(
                existing = if (alreadySaved) draft else null,
                prefill = if (alreadySaved) null else draft,
                masterBackdrop = masterBackdrop,
                onDismiss = { editingContact = null },
                onSaved = { c ->
                    if (alreadySaved) ContactStore.update(c) else ContactStore.add(c)
                    editingContact = null
                    android.widget.Toast.makeText(
                        context,
                        "Saved as ${c.name.ifBlank { c.username }}",
                        android.widget.Toast.LENGTH_SHORT
                    ).show()
                },
                onDeleted = { id ->
                    ContactStore.delete(id)
                    editingContact = null
                }
            )
        }

        // ─── Secret chat veil ───────────────────────────────────────
        // Covers the conversation until biometrics pass. Opaque rather than
        // blurred: a blur of readable text is still readable at a glance.
        if (secretOn && !secretUnlocked) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .zIndex(50f)
                    .background(AppTheme.screenBg)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() }, indication = null
                    ) {},
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(
                        AppIcons.Lock, null,
                        tint = AppTheme.textPrimary.copy(0.25f),
                        modifier = Modifier.size(52.dp)
                    )
                    Spacer(Modifier.height(14.dp))
                    Text(
                        "Secret chat",
                        fontSize = 20.sp, fontFamily = SFRoundedFontFamily,
                        fontWeight = FontWeight.Bold, color = AppTheme.textPrimary
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "Verify it's you to read this conversation",
                        fontSize = 13.sp, fontFamily = SFFontFamily,
                        color = AppTheme.textPrimary.copy(0.45f)
                    )
                    Spacer(Modifier.height(18.dp))
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(AppTheme.accent)
                            .clickable {
                                val a = context as? androidx.fragment.app.FragmentActivity
                                if (a != null) AppLock.promptBiometricOnly(
                                    a, "Secret chat", "Verify it's you to read this conversation"
                                ) { ok -> secretUnlocked = ok }
                            }
                            .padding(horizontal = 26.dp, vertical = 13.dp)
                    ) {
                        Text(
                            "Unlock",
                            fontSize = 16.sp, fontFamily = SFRoundedFontFamily,
                            fontWeight = FontWeight.Bold, color = Color.White
                        )
                    }
                }
            }
        }

        // ─── Start a secret chat? ───────────────────────────────────
        if (showSecretConfirm) {
            SecretChatRequestDialog(
                contactName = ContactStore.displayName(recipient),
                onRequest = {
                    showSecretConfirm = false
                    scope.launch {
                        if (NetworkModule.secretChat("request", recipient)) {
                            secretRequestFrom = user.username
                        } else {
                            android.widget.Toast.makeText(
                                context, "Couldn't send the request", android.widget.Toast.LENGTH_SHORT
                            ).show()
                        }
                    }
                },
                onDismiss = { showSecretConfirm = false }
            )
        }

        // ─── Join requests: Manage popup ─────────────────────────────
        if (showJoinRequestsManager) {
            JoinRequestsManageDialog(
                requests = joinRequests,
                onDecide = settleJoinRequests,
                onDismiss = { showJoinRequestsManager = false }
            )
        }

        // ─── Disappearing messages ──────────────────────────────────
        if (showDisappearingSheet) {
            DisappearingSheet(
                chatLabel = if (isGroup) (groupName ?: recipient) else ContactStore.displayName(recipient),
                currentTtlMs = disappearingTtlMs,
                masterBackdrop = masterBackdrop,
                onDismiss = { showDisappearingSheet = false },
                onPicked = { ttl -> applyDisappearing(ttl) }
            )
        }

        // ─── Mute for… ──────────────────────────────────────────────
        if (showMuteSheet) {
            MuteSheet(
                chatLabel = ContactStore.displayName(recipient),
                masterBackdrop = masterBackdrop,
                onDismiss = { showMuteSheet = false },
                onPicked = { rule ->
                    MuteStore.mute(context, recipient, rule)
                    // The store holds the expiry; the server just needs to know
                    // to stop pushing, so it gets a plain muted flag.
                    scope.launch { NetworkModule.setChatMuted(recipient, true) }
                    android.widget.Toast.makeText(
                        context,
                        when {
                            rule.isRoutine -> "Muted ${rule.label} every day"
                            rule.minutes == 0L -> "Muted"
                            else -> "Muted for ${rule.label.lowercase()}"
                        },
                        android.widget.Toast.LENGTH_SHORT
                    ).show()
                }
            )
        }

        // ─── In-chat message search ──────────────────────────────────
        // Slides in from the group info "Search" action. Tapping a result
        // jumps the chat to that message and dismisses the overlay.
        AnimatedVisibility(
            visible = showChatSearch,
            enter = slideInHorizontally(
                animationSpec = tween(durationMillis = 280, easing = FastOutSlowInEasing),
                initialOffsetX = { it }
            ),
            exit = slideOutHorizontally(
                animationSpec = tween(durationMillis = 280, easing = FastOutSlowInEasing),
                targetOffsetX = { it }
            ),
            modifier = Modifier.fillMaxSize()
        ) {
            ChatSearchScreen(
                messages = messages,
                onJumpTo = { id ->
                    val msgIdx = messages.indexOfFirst { it.id == id }
                    if (msgIdx >= 0) {
                        // The LazyColumn prepends one "e2e-banner" item once the
                        // full history is loaded — offset the target row so the
                        // scroll lands on the right message.
                        val bannerShown = !hasMoreHistory && !isLoadingMore
                        val target = msgIdx + if (bannerShown) 1 else 0
                        scope.launch { runCatching { listState.animateScrollToItem(target) } }
                    }
                },
                onClose = { showChatSearch = false }
            )
        }
    }

    // Leave-group confirmation. Top level so the Dialog floats over both the
    // chat and the group info sheet.
    if (showLeaveConfirm) {
        LeaveGroupDialog(
            groupName = groupName ?: recipient,
            onDismiss = { showLeaveConfirm = false },
            onConfirm = {
                showLeaveConfirm = false
                val gid = groupId
                if (gid != null) {
                    scope.launch {
                        val ok = NetworkModule.leaveGroup(gid)
                        if (ok) {
                            MuteStore.setMuted(context, gid, false)
                            showUserInfo = false
                            android.widget.Toast.makeText(
                                context, "You left the group", android.widget.Toast.LENGTH_SHORT
                            ).show()
                            onBack()
                        } else {
                            android.widget.Toast.makeText(
                                context, "Could not leave — try again",
                                android.widget.Toast.LENGTH_SHORT
                            ).show()
                        }
                    }
                }
            }
        )
    }

    // Paid message request: the price, before anything is sent or charged.
    heldOutgoing?.let { held ->
        PaidMessageDialog(
            recipient = recipient,
            fee = requestFee,
            balance = SparksState.balance,
            onPay = {
                held.put("payFee", requestFee)
                socket?.emit("send_message", held)
                heldOutgoing = null
                // The chat now exists, so nothing more is charged.
                requestFee = 0
            },
            onDismiss = {
                heldOutgoing = null
                dropLastLocal()
            }
        )
    }
    paidNotice?.let { msg ->
        SparksNoticeDialog("Message not sent", msg) { paidNotice = null }
    }

    // Block confirmation. Sits at the top level of ChatScreen so the
    // Dialog renders over both the chat and the profile sheet — the
    // user can be looking at either when they trigger it.
    if (showBlockConfirm) {
        BlockUserDialog(
            recipient = recipient,
            onDismiss = { showBlockConfirm = false },
            onConfirm = {
                showBlockConfirm = false
                scope.launch {
                    val ok = NetworkModule.blockUser(recipient)
                    if (ok) {
                        recipientBlockedByMe = true
                        android.widget.Toast.makeText(
                            context, "Blocked @${recipient.lowercase()}",
                            android.widget.Toast.LENGTH_SHORT
                        ).show()
                    } else {
                        android.widget.Toast.makeText(
                            context, "Could not block — try again",
                            android.widget.Toast.LENGTH_SHORT
                        ).show()
                    }
                }
            }
        )
    }

    // ─── Group event "it's time" alert ───────────────────────────────
    firedEvent?.let { ev ->
        EventAlertDialog(
            eventTitle = ev.title,
            groupName = groupName ?: recipient,
            onOk = { firedEvent = null }
        )
    }
}

/**
 * Voice-recording bar: replaces the text input while a recording is in progress.
 *
 * Layout: [Cancel X] [pulsing blue mic circle + "Recording 0:12" caption] [Send arrow].
 * The mic circle scales 1.0 → 1.08 → 1.0 on a 1-second loop to read as "live".
 */
@Composable
private fun VoiceRecordingBar(
    millis: Long,
    isUploading: Boolean,
    isPaused: Boolean,
    onCancel: () -> Unit,
    onTogglePause: () -> Unit,
    onSend: () -> Unit
) {
    // Two concentric ripple rings that ride a single infinite transition. Each ring
    // expands outward and fades — paired up, they read as a continuous "broadcasting"
    // pulse rather than a single throb. Paused state freezes the animation by simply
    // not driving the float.
    val pulse = rememberInfiniteTransition(label = "micPulse")
    val ring1 by pulse.animateFloat(
        initialValue = 0f,
        targetValue = if (isPaused) 0f else 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1400, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "ring1"
    )
    val ring2 by pulse.animateFloat(
        initialValue = 0f,
        targetValue = if (isPaused) 0f else 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1400, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Restart,
            initialStartOffset = androidx.compose.animation.core.StartOffset(700)
        ),
        label = "ring2"
    )
    // Core breath — subtle scale on the solid mic disc itself.
    val coreScale by pulse.animateFloat(
        initialValue = 1f,
        targetValue = if (isPaused) 1f else 1.06f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 700, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "coreScale"
    )

    val accent = if (isPaused) Color(0xFF8E8E93) else AppTheme.accent

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = footerGap(), start = 14.dp, end = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        // Cancel X — same footprint as the + button so the layout doesn't jump on morph.
        Box(
            modifier = Modifier
                .size(42.dp)
                .clip(CircleShape)
                .background(Color.White.copy(alpha = 0.9f))
                .clickable(onClick = onCancel),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                AppIcons.Close,
                contentDescription = "Cancel",
                tint = AppTheme.iconTint,
                modifier = Modifier.size(20.dp)
            )
        }

        // Centered pulsing mic block. Column → mic on top, duration text directly below
        // so the icon reads as the visual focus rather than a side-by-side label.
        Column(
            modifier = Modifier.weight(1f),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Box(
                modifier = Modifier
                    .size(112.dp)
                    .clip(CircleShape)
                    .clickable(onClick = onTogglePause),
                contentAlignment = Alignment.Center
            ) {
                // Two outgoing ripple rings — each starts at the inner circle's size and
                // expands outward while fading. With staggered start offsets they create
                // a continuous broadcast effect.
                if (!isPaused) {
                    androidx.compose.foundation.Canvas(modifier = Modifier.fillMaxSize()) {
                        fun ring(progress: Float) {
                            val baseRadius = size.minDimension * 0.22f
                            val maxRadius = size.minDimension * 0.5f
                            val radius = baseRadius + (maxRadius - baseRadius) * progress
                            val alpha = (1f - progress).coerceIn(0f, 1f) * 0.55f
                            drawCircle(
                                color = AppTheme.accent.copy(alpha = alpha),
                                radius = radius,
                                center = center
                            )
                        }
                        ring(ring1)
                        ring(ring2)
                    }
                }
                // Solid mic disc — sits dead-center, breathes slightly. Icon is itself
                // dead-centered inside the disc.
                Box(
                    modifier = Modifier
                        .size(56.dp)
                        .graphicsLayer {
                            scaleX = coreScale
                            scaleY = coreScale
                        }
                        .background(accent, CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        SFIcons.MicFill,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(28.dp)
                    )
                }
                // Subtle pause overlay — a small badge so the user can tell the recording
                // is paused without changing the mic glyph itself.
                if (isPaused) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(end = 30.dp, bottom = 28.dp)
                            .size(20.dp)
                            .background(Color.White, CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            AppIcons.Pause,
                            contentDescription = "Paused",
                            tint = accent,
                            modifier = Modifier.size(14.dp)
                        )
                    }
                }
            }
            Spacer(Modifier.height(6.dp))
            Text(
                text = formatRecordingTime(millis),
                color = Color.White,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold
            )
        }

        // Send arrow — disabled spinner while uploading.
        Box(
            modifier = Modifier
                .size(42.dp)
                .clip(CircleShape)
                .background(AppTheme.accent)
                .clickable(enabled = !isUploading, onClick = onSend),
            contentAlignment = Alignment.Center
        ) {
            if (isUploading) {
                CircularProgressIndicator(
                    color = Color.White,
                    strokeWidth = 2.dp,
                    modifier = Modifier.size(20.dp)
                )
            } else {
                Icon(
                    AppIcons.ArrowUpward,
                    contentDescription = "Send",
                    tint = Color.White,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}

private fun formatRecordingTime(millis: Long): String {
    val totalSec = (millis / 1000).toInt()
    val mins = totalSec / 60
    val secs = totalSec % 60
    return "%d:%02d".format(mins, secs)
}

// ═══════════════ SELECTION-MODE HELPERS ═══════════════

/**
 * Round checkbox on the leading edge of each row during selection mode.
 * Drawn entirely on a Canvas so every layer is precise:
 *   - hairline outer ring (only visible when unchecked) provides contrast
 *     against light backgrounds where a pure-white ring would disappear,
 *   - bold white ring is always visible — that's the user's requested
 *     "white outline (a little bold)",
 *   - inner disc fades from transparent to system green as the check
 *     animates in,
 *   - the check itself is a path with a thick rounded stroke for a
 *     punchier look than the Material Check icon.
 */
@Composable
private fun SelectionCheckbox(checked: Boolean) {
    val anim by animateFloatAsState(
        targetValue = if (checked) 1f else 0f,
        animationSpec = tween(durationMillis = 200, easing = FastOutSlowInEasing),
        label = "selectCheckbox"
    )
    androidx.compose.foundation.Canvas(modifier = Modifier.size(26.dp)) {
        val center = Offset(size.width / 2f, size.height / 2f)
        val whiteStroke = 2.dp.toPx()
        val outerRadius = size.minDimension / 2f - whiteStroke / 2f
        val innerRadius = outerRadius - whiteStroke / 2f

        // Faint dark hairline outside the white ring — kept only on the
        // unchecked state so the checkbox stays visible against the chat
        // background. Fades out as the green fill takes over.
        if (anim < 0.99f) {
            drawCircle(
                color = Color.Black.copy(alpha = 0.18f * (1f - anim)),
                radius = outerRadius + whiteStroke / 2f,
                center = center,
                style = androidx.compose.ui.graphics.drawscope.Stroke(0.8.dp.toPx())
            )
        }

        // Inner disc — green fades in proportional to anim.
        drawCircle(
            color = Color(0xFF34C759).copy(alpha = anim),
            radius = innerRadius,
            center = center
        )

        // Bold white ring on top — sits over the disc edge so the green
        // is enclosed by a clean white border.
        drawCircle(
            color = Color.White,
            radius = outerRadius,
            center = center,
            style = androidx.compose.ui.graphics.drawscope.Stroke(whiteStroke)
        )

        // Checkmark path — three-point V drawn with a thick, rounded
        // stroke. Coordinates are fractions of the canvas so it scales
        // cleanly if SelectionCheckbox is ever resized.
        if (anim > 0.05f) {
            val w = size.width
            val h = size.height
            val path = androidx.compose.ui.graphics.Path().apply {
                moveTo(w * 0.28f, h * 0.52f)
                lineTo(w * 0.44f, h * 0.68f)
                lineTo(w * 0.74f, h * 0.36f)
            }
            drawPath(
                path = path,
                color = Color.White.copy(alpha = anim),
                style = androidx.compose.ui.graphics.drawscope.Stroke(
                    width = 2.6.dp.toPx(),
                    cap = androidx.compose.ui.graphics.StrokeCap.Round,
                    join = androidx.compose.ui.graphics.StrokeJoin.Round
                )
            )
        }
    }
}

/**
 * Top-left counter pill while in selection mode. Liquid-glass capsule
 * (fully rounded — uses the same `Capsule` shape as the rest of the
 * surface-glass chrome) with the count rendered in `SFRoundedFontFamily`.
 * Mirrors the header chrome so visually it reads as "the title swapped
 * for a count".
 */
@Composable
private fun SelectionCounterPill(
    count: Int,
    backdrop: com.alline.liquidglass.GlassBackdrop
) {
    Box(
        modifier = Modifier
            .padding(top = 34.dp)
            .glass(backdrop, rememberGlassState(backdrop))
            .padding(horizontal = 18.dp, vertical = 9.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = if (count == 1) "1 selected" else "$count selected",
            color = Color.Black.copy(0.85f),
            fontFamily = SFRoundedFontFamily,
            fontWeight = FontWeight.Bold,
            fontSize = 14.sp,
            letterSpacing = (-0.2).sp
        )
    }
}

/**
 * Bottom action bar shown in place of the composer while bubbles are
 * selected. Forward is always visible; Reply only when exactly one
 * bubble is picked (a quoted reply only makes sense against a single
 * source message). Both are fully-round capsule pills with a surface
 * liquid-glass treatment — same look as the counter pill above so the
 * chrome reads as one set.
 */
@Composable
private fun SelectionActionBar(
    selectedCount: Int,
    backdrop: com.alline.liquidglass.GlassBackdrop,
    onForward: () -> Unit,
    onReply: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = footerGap(), start = 20.dp, end = 20.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (selectedCount == 1) {
            SelectionGlassButton(
                modifier = Modifier.weight(1f),
                backdrop = backdrop,
                icon = AppIcons.Reply,
                label = "Reply",
                onClick = onReply
            )
        }
        SelectionGlassButton(
            modifier = Modifier.weight(1f),
            backdrop = backdrop,
            icon = AppIcons.Send,
            label = "Forward",
            onClick = onForward
        )
    }
}

@Composable
private fun SelectionGlassButton(
    modifier: Modifier = Modifier,
    backdrop: com.alline.liquidglass.GlassBackdrop,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    onClick: () -> Unit
) {
    // The glass button every other control uses, so the action bar visually
    // belongs to the same family.
    GlassButton(
        onClick = onClick,
        backdrop = backdrop,
        modifier = modifier.height(54.dp),
        contentPadding = PaddingValues(horizontal = 20.dp)
    ) {
        Icon(
            icon,
            contentDescription = label,
            tint = LocalGlassContentColor.current,
            modifier = Modifier.size(20.dp)
        )
        Text(
            label,
            color = LocalGlassContentColor.current,
            fontWeight = FontWeight.SemiBold,
            fontSize = 15.sp,
            fontFamily = SFRoundedFontFamily
        )
    }
}

/** True when a message is only emoji (+ whitespace) — drives "Larger emoji". */
fun isEmojiOnlyMessage(text: String): Boolean {
    val t = text.trim()
    if (t.isEmpty() || t.length > 16) return false
    if (t.startsWith("[")) return false   // [IMAGE]/[VOICE]/[FILE]… markers
    var hasEmoji = false
    var i = 0
    while (i < t.length) {
        val cp = t.codePointAt(i)
        i += Character.charCount(cp)
        when {
            Character.isWhitespace(cp) -> {}
            cp == 0x200D || cp == 0xFE0F || cp == 0x20E3 -> {}          // ZWJ / variation / keycap
            cp in 0x1F300..0x1FAFF -> hasEmoji = true                   // symbols & pictographs, emoji
            cp in 0x2600..0x27BF -> hasEmoji = true                     // misc symbols + dingbats
            cp in 0x1F000..0x1F0FF -> hasEmoji = true                   // mahjong/dominoes/cards
            cp in 0x1F1E6..0x1F1FF -> hasEmoji = true                   // regional indicators (flags)
            cp in 0x2190..0x21FF -> hasEmoji = true                     // arrows
            cp in 0x2B00..0x2BFF -> hasEmoji = true                     // misc symbols/arrows (★ etc.)
            cp == 0x203C || cp == 0x2049 -> hasEmoji = true             // ‼ ⁉
            else -> return false
        }
    }
    return hasEmoji
}

/*
 * The bubble tail — the same shape as web (styles.css .tail, shapeTailBubble in
 * home.js). Outgoing, from the bubble's bottom-right corner (W, H-12), in dp:
 *
 *   C W,H-6      W+2.5,H-2    W+6,H        (out to the tip)
 *   C W+1,H+0.5  W-3.5,H-1.5  W-6.5,H-4.2  (back to the dip)
 *   C W-10,H-1.5 W-14.5,H     W-20,H       (along the bottom)
 *
 * Incoming is its mirror image. Two pieces, as on web: the bubble's own tail
 * corner is an exact 20×12 ellipse ([TailBubbleShape]), which leaves and meets
 * these curves with the same tangents, and [BubbleTail] draws only the lobe
 * outside it. Both opaque, same fill: no seam, no outline.
 */

/** A bubble whose tail corner is the 20×12 ellipse the tail grows out of. */
class TailBubbleShape(private val isFromMe: Boolean, private val corner: Dp) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val w = size.width
        val h = size.height
        val tw = 20f * density.density
        val th = 12f * density.density
        // Fitted here, as web does, so a one-line (pill) bubble never has its
        // tail corner shrunk away from the tail.
        val r = minOf(corner.value * density.density, h / 2f, w / 2f).coerceAtLeast(0f)
        val above = minOf(r, h - th).coerceAtLeast(0f)   // same side as the tail
        val across = minOf(r, w - tw).coerceAtLeast(0f)  // the other bottom corner
        val tail = CornerRadius(minOf(tw, w), minOf(th, h))
        return Outline.Rounded(
            if (isFromMe) RoundRect(0f, 0f, w, h, CornerRadius(r), CornerRadius(above), tail, CornerRadius(across))
            else RoundRect(0f, 0f, w, h, CornerRadius(above), CornerRadius(r), CornerRadius(across), tail)
        )
    }
}

/**
 * The lobe outside the bubble, in a 26×13 dp box spanning x = W-20..W+6,
 * y = H-12..H+1. It runs on under the bubble's opaque corner, so the join has
 * no anti-aliased hairline.
 */
class TailLobeShape(private val isFromMe: Boolean) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val sx = size.width / 26f
        val sy = size.height / 13f
        fun x(v: Float) = if (isFromMe) v * sx else (26f - v) * sx
        fun y(v: Float) = v * sy
        return Outline.Generic(Path().apply {
            moveTo(x(20f), y(0f))
            cubicTo(x(20f), y(6f), x(22.5f), y(10f), x(26f), y(12f))
            cubicTo(x(21f), y(12.5f), x(16.5f), y(10.5f), x(13.5f), y(7.8f))
            cubicTo(x(10f), y(10.5f), x(5.5f), y(12f), x(0f), y(12f))
            lineTo(x(0f), y(0f))
            close()
        })
    }
}

/** Places the tail lobe on a bubble. Call first in a Box the bubble's own size. */
@Composable
fun BoxScope.BubbleTail(isFromMe: Boolean, fill: androidx.compose.ui.graphics.Brush) {
    val shape = remember(isFromMe) { TailLobeShape(isFromMe) }
    Box(
        Modifier
            .align(if (isFromMe) Alignment.BottomEnd else Alignment.BottomStart)
            .offset(x = if (isFromMe) 6.dp else (-6).dp, y = 1.dp)
            .size(width = 26.dp, height = 13.dp)
            .background(fill, shape)
    )
}

@Composable
fun BoxScope.BubbleTail(isFromMe: Boolean, fill: Color) =
    BubbleTail(isFromMe, androidx.compose.ui.graphics.SolidColor(fill))

/** Bubble ∪ tail lobe as one outline, in the bubble's own coordinates. */
fun tailedBubblePath(size: Size, isFromMe: Boolean, corner: Dp, density: Density): Path {
    val body = Path().apply {
        val o = TailBubbleShape(isFromMe, corner).createOutline(size, LayoutDirection.Ltr, density)
        if (o is Outline.Rounded) addRoundRect(o.roundRect)
    }
    val d = density.density
    val lobeSize = Size(26f * d, 13f * d)
    val lobe = Path().apply {
        val o = TailLobeShape(isFromMe).createOutline(lobeSize, LayoutDirection.Ltr, density)
        val ox = if (isFromMe) size.width - 20f * d else -6f * d
        if (o is Outline.Generic) addPath(o.path, Offset(ox, size.height - 12f * d))
    }
    return Path.combine(PathOperation.Union, body, lobe)
}

data class BubbleFlags(
    val isGroupStart: Boolean,
    val isGroupEnd: Boolean,
    val isLastOwn: Boolean,
    // My last *read* message, when it isn't also the last own message — keeps a
    // "Read • <when>" line while a newer message shows "Delivered".
    val isLastReadAnchor: Boolean = false
)

/**
 * A thin wrapper that hands the right callbacks to MessageBubble. Pulled out to its own
 * composable so the items() lambda doesn't allocate ten fresh closures per item per
 * recomposition during scroll.
 */
@Composable
fun BubbleSlot(
    msg: ChatMessage,
    flags: BubbleFlags,
    contextMenuMessage: ChatMessage?,
    masterBackdrop: GlassBackdrop,
    selectionMode: Boolean = false,
    isSelected: Boolean = false,
    selectedAbove: Boolean = false,
    selectedBelow: Boolean = false,
    // When true, hide this message's avatar (render a same-width
    // spacer instead). Used for the last incoming bubble of a group
    // while the same sender's typing bubble is showing below — the
    // typing bubble has its own avatar, so the bubble above would
    // double up.
    suppressAvatar: Boolean = false,
    showSenderName: Boolean = false,
    senderAvatar: String? = null,
    onSetReply: (ChatMessage) -> Unit,
    onSetMenu: (ChatMessage?, Rect?) -> Unit,
    onLongPressSelect: () -> Unit = {},
    onDragExtendY: (Float) -> Unit = {},
    onDragEnd: () -> Unit = {},
    onTapInSelectionMode: (ChatMessage, Rect) -> Unit = { _, _ -> },
    onToggleSelection: (ChatMessage) -> Unit = {},
    onRowBoundsChanged: (String, Rect) -> Unit = { _, _ -> },
    onImageOpen: (String, String?) -> Unit = { _, _ -> },
    onVideoOpen: (String, String?, String?) -> Unit = { _, _, _ -> },
    // When non-null (channel feed), the post carries Telegram-style in-message
    // meta (reactions / views / comments) — inside the bubble for text posts,
    // as an attached card below for media posts.
    channelUi: ChannelPostUi? = null,
    currentUser: String = "",
    onReactMsg: ((ChatMessage, String) -> Unit)? = null
) {
    Column {
        // An event is a shared object, not a message: it renders full-width as
        // its own card and skips the bubble entirely -- no tail, no avatar, no
        // sender line. Falls through to a normal bubble when the event cannot
        // be resolved yet, so the row is never blank while the group loads.
        if (EventMessageCard(msg, currentUser)) return@Column
        MessageBubble(
            msg = msg,
            isGroupStart = flags.isGroupStart,
            isGroupEnd = flags.isGroupEnd,
            isLastOwn = flags.isLastOwn,
            isLastReadAnchor = flags.isLastReadAnchor,
            suppressAvatar = suppressAvatar,
            showSenderName = showSenderName,
            senderAvatar = senderAvatar,
            isFocused = contextMenuMessage?.id == msg.id,
            selectionMode = selectionMode,
            isSelected = isSelected,
            selectedAbove = selectedAbove,
            selectedBelow = selectedBelow,
            masterBackdrop = masterBackdrop,
            onSwipeReply = { onSetReply(msg) },
            onTapMenu = { rect -> onSetMenu(msg, rect) },
            onLongPressSelect = onLongPressSelect,
            onDragExtendY = onDragExtendY,
            onDragEnd = onDragEnd,
            onTapInSelectionMode = { rect -> onTapInSelectionMode(msg, rect) },
            onToggleSelection = { onToggleSelection(msg) },
            onRowBoundsChanged = { rect -> onRowBoundsChanged(msg.id, rect) },
            onImageOpen = onImageOpen,
            onVideoOpen = onVideoOpen,
            channelUi = channelUi,
            currentUser = currentUser,
            onReact = onReactMsg?.let { cb -> { e: String -> cb(msg, e) } }
        )
        // A bot's buttons sit right under its bubble (BotChat.kt).
        if (msg.buttons.isNotEmpty() && !msg.isFromMe) BotButtonsRow(msg.buttons)
    }
}

@Composable
fun MessageBubble(
    msg: ChatMessage,
    isGroupStart: Boolean = true,
    isGroupEnd: Boolean = true,
    isLastOwn: Boolean = false,
    isLastReadAnchor: Boolean = false,
    // Force-hide the leading avatar even when this is the group-end bubble.
    // The tail still renders — only the avatar slot is replaced with a
    // 32 dp spacer so text/bubble alignment stays untouched.
    suppressAvatar: Boolean = false,
    // Group chats only: a 1:1 has one other person, so a name line is noise.
    showSenderName: Boolean = false,
    senderAvatar: String? = null,
    isFocused: Boolean = false,
    selectionMode: Boolean = false,
    isSelected: Boolean = false,
    selectedAbove: Boolean = false,
    selectedBelow: Boolean = false,
    masterBackdrop: GlassBackdrop? = null,
    onSwipeReply: () -> Unit = {},
    onTapMenu: (Rect) -> Unit = {},
    onLongPressSelect: () -> Unit = {},
    onDragExtendY: (Float) -> Unit = {},
    onDragEnd: () -> Unit = {},
    onTapInSelectionMode: (Rect) -> Unit = {},
    onToggleSelection: () -> Unit = {},
    onRowBoundsChanged: (Rect) -> Unit = {},
    onImageOpen: (String, String?) -> Unit = { _, _ -> },
    onVideoOpen: (String, String?, String?) -> Unit = { _, _, _ -> },
    // Channel-post context: when set, the bubble renders Telegram-style
    // in-message meta (reactions chips, view count, comments row) and polls.
    channelUi: ChannelPostUi? = null,
    // Generic reactions (all chats): who's looking + how to toggle an emoji.
    currentUser: String = "",
    onReact: ((String) -> Unit)? = null
) {
    // Captured each frame from onGloballyPositioned. When the user long-presses, this
    // rectangle (in compose-root coordinates) is handed up so the context overlay can
    // draw a re-positioned, animated copy of the bubble at the same on-screen spot.
    var bubbleBoundsInRoot by remember { mutableStateOf<Rect?>(null) }
    val isFromMe = msg.isFromMe
    val bubbleColor = when {
        // Offline: indigo for yours, a lavender-grey for theirs, so a message
        // that went phone-to-phone never looks like one that went online.
        msg.offline && isFromMe -> Color(0xFF5856D6)
        msg.offline -> if (AppTheme.dark) Color(0xFF34324A) else Color(0xFFE6E4FA)
        isFromMe -> AppTheme.accent
        else -> AppTheme.incomingBubble
    }
    // Stable shape — re-use the same instance across recompositions.
    val bubbleShape = RoundedCornerShape(AppTheme.bubbleCorner)   // Personalization → Bubble Style
    // As on web: the tail only on the last bubble of a run from one sender,
    // with the bubble's tail corner shaped to meet it.
    val showTail = isGroupEnd && !msg.isDeleted
    val tailedShape = remember(isFromMe, AppTheme.bubbleCorner) { TailBubbleShape(isFromMe, AppTheme.bubbleCorner) }
    /**
     * What the bubble and its tail are filled with.
     *
     * This used to anchor a linear gradient to the UNION of the bubble and tail
     * boxes so the two nodes drew slices of one sweep instead of each
     * restarting at the first stop. All of that existed to hide the seam in a
     * gradient that no longer exists: a flat fill has no seam, and the tail's
     * measured bounds are no longer tracked every frame to support it.
     */
    fun bubbleBrush(): androidx.compose.ui.graphics.Brush =
        androidx.compose.ui.graphics.SolidColor(
            if (isFromMe) AppTheme.accent else AppTheme.incomingBubble
        )
    val haptics = androidx.compose.ui.platform.LocalHapticFeedback.current

    // Tap router — in selection mode taps toggle selection or open the
    // reduced menu (handled upstream); outside selection mode they open
    // the full context menu. Used for text + voice bubbles. Image and
    // video bubbles get their own tap routers below that open the
    // fullscreen media viewer instead of the menu (the menu is still
    // reachable via long-press selection, which is the new entry point).
    val routeBubbleTap: () -> Unit = {
        haptics.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
        val rect = bubbleBoundsInRoot
        if (selectionMode) {
            if (rect != null) onTapInSelectionMode(rect)
        } else {
            if (rect != null) onTapMenu(rect)
        }
    }
    // Image / video tap routers — in selection mode they toggle like any
    // other bubble; otherwise they open the unified fullscreen viewer. The
    // context menu is intentionally NOT reachable via tap on media bubbles.
    val routeImageTap: () -> Unit = {
        val rect = bubbleBoundsInRoot
        if (selectionMode) {
            if (rect != null) onTapInSelectionMode(rect)
        } else {
            val payload = msg.text.removePrefix("[IMAGE]")
            val parts = payload.split('|', limit = 3)
            val url = parts.getOrNull(0).orEmpty()
            val cap = parts.getOrNull(2)?.ifBlank { null }
            onImageOpen(NetworkModule.absoluteUrl(url), cap)
        }
    }
    val routeVideoTap: () -> Unit = {
        val rect = bubbleBoundsInRoot
        if (selectionMode) {
            if (rect != null) onTapInSelectionMode(rect)
        } else {
            val payload = msg.text.removePrefix("[VIDEO]")
            val parts = payload.split('|', limit = 4)
            val videoUrl = parts.getOrNull(0).orEmpty()
            val thumbPart = parts.getOrNull(1).orEmpty()
            val cap = parts.getOrNull(3)?.ifBlank { null }
            if (videoUrl.isNotBlank()) {
                onVideoOpen(
                    NetworkModule.absoluteUrl(videoUrl),
                    if (thumbPart.isBlank()) null else NetworkModule.absoluteUrl(thumbPart),
                    cap
                )
            }
        }
    }

    // Horizontal drag offset — plain mutable state during drag for atomic updates,
    // then a one-shot Animatable spring-back when the user releases. Mixing snapTo via
    // a launched coroutine with animateTo on release races and leaves the bubble stuck.
    var dragOffsetX by remember { mutableFloatStateOf(0f) }
    val triggerThresholdPx = with(LocalDensity.current) { 56.dp.toPx() }
    val draggableState = rememberDraggableState { delta ->
        val next = (dragOffsetX + delta).let { v ->
            if (isFromMe) v.coerceAtMost(0f).coerceAtLeast(-160f)
            else v.coerceAtLeast(0f).coerceAtMost(160f)
        }
        dragOffsetX = next
    }

    // Track each row's bounds in compose-root coordinates so drag-extend
    // selection can map the pointer's window-y back to a message id.
    var rowTopInRoot by remember { mutableStateOf(0f) }

    // Selection visuals — two independent animations drive the look:
    //   1. `selectionTint` is per-row (whether THIS bubble is selected)
    //      and drives the blue wash. Animated as a width sweep so the
    //      highlight slides in from the leading edge rather than fading
    //      uniformly.
    //   2. `selectionModeProgress` is global (whether ANY bubble is
    //      selected) and drives the row content shift + checkbox slide-in
    //      from the left edge.
    val selectionTint by animateFloatAsState(
        targetValue = if (isSelected) 1f else 0f,
        animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing),
        label = "selectionTint"
    )
    val selectionModeProgress by animateFloatAsState(
        targetValue = if (selectionMode) 1f else 0f,
        animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing),
        label = "selectionModeProgress"
    )
    val density = LocalDensity.current
    val checkboxSlidePx = with(density) { -32.dp.toPx() * (1f - selectionModeProgress) }
    // Low-opacity blue wash. The extra +/- 1dp vertical bleed lets adjacent
    // selected rows visually touch through the LazyColumn's 2dp gap. Corner
    // radii animate independently for top/bottom: a selected row with no
    // selected neighbour on a given side rounds that side hard, while a
    // row mid-streak goes flat so the wash reads as one continuous block.
    val tintColor = AppTheme.accent
    val topCornerPx by animateFloatAsState(
        targetValue = if (!selectedAbove) with(density) { 22.dp.toPx() } else 0f,
        animationSpec = tween(durationMillis = 180, easing = FastOutSlowInEasing),
        label = "tintTopCorner"
    )
    val bottomCornerPx by animateFloatAsState(
        targetValue = if (!selectedBelow) with(density) { 22.dp.toPx() } else 0f,
        animationSpec = tween(durationMillis = 180, easing = FastOutSlowInEasing),
        label = "tintBottomCorner"
    )

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .onGloballyPositioned {
                val rect = it.boundsInRoot()
                rowTopInRoot = rect.top
                onRowBoundsChanged(rect)
            }
            // Long-press anywhere on the row enters selection mode and
            // selects this bubble. While the finger stays down, vertical
            // drag extends the selection to any other row the pointer
            // crosses — parent owns the row-bounds map and toggles the
            // matched id. The drag-end notification fires so the parent
            // can stop the auto-scroll loop and clear pointer tracking.
            .pointerInput(msg.id) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val longPress = awaitLongPressOrCancellation(down.id)
                    if (longPress != null) {
                        haptics.performHapticFeedback(
                            androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress
                        )
                        onLongPressSelect()
                        drag(down.id) { change ->
                            val yInRoot = rowTopInRoot + change.position.y
                            onDragExtendY(yInRoot)
                            change.consume()
                        }
                        onDragEnd()
                    }
                }
            }
            .drawBehind {
                if (selectionTint > 0.001f) {
                    // Horizontal bleed: the LazyColumn's contentPadding is
                    // 16 dp on each side, so the row's bounds stop short of
                    // the screen edges. Painting at x = -16.dp.toPx() out
                    // to size.width + 16.dp.toPx() pushes the tint into
                    // that padding area so the wash reaches edge-to-edge.
                    //
                    // Vertical bleed: the LazyColumn places items with
                    // Arrangement.spacedBy(2.dp). Adjacent selected rows
                    // each extending 1 dp into the gap meet exactly at the
                    // midpoint — no overlap (which would have rendered as
                    // a darker stripe) and no visible seam.
                    val hBleed = 16.dp.toPx()
                    val vBleed = 1.dp.toPx()
                    val left = -hBleed
                    val top = -vBleed
                    val right = left + (size.width + 2 * hBleed) * selectionTint
                    val bottom = size.height + vBleed
                    val path = androidx.compose.ui.graphics.Path().apply {
                        addRoundRect(
                            RoundRect(
                                left = left,
                                top = top,
                                right = right,
                                bottom = bottom,
                                topLeftCornerRadius = androidx.compose.ui.geometry.CornerRadius(topCornerPx),
                                topRightCornerRadius = androidx.compose.ui.geometry.CornerRadius(topCornerPx),
                                bottomLeftCornerRadius = androidx.compose.ui.geometry.CornerRadius(bottomCornerPx),
                                bottomRightCornerRadius = androidx.compose.ui.geometry.CornerRadius(bottomCornerPx)
                            )
                        )
                    }
                    drawPath(path = path, color = tintColor.copy(alpha = 0.14f))
                }
            }
            // Tap-anywhere-on-row toggle, active ONLY while selection mode
            // is engaged. The inner bubble's own clickable (set via
            // routeBubbleTap) consumes taps that land on the bubble, so
            // this fires only when the user taps the empty space around
            // the bubble. The long-press / drag-extend pointerInput above
            // is independent — quick taps fire here; long presses fire
            // there. Disabled outside selection mode so normal chat taps
            // don't accidentally trigger anything.
            .then(
                if (selectionMode) Modifier.clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onToggleSelection
                ) else Modifier
            )
    ) {
        // Reply hint icon revealed during swipe (right side for incoming, left for own).
        val absOffset = kotlin.math.abs(dragOffsetX)
        if (absOffset > 4f) {
            val hintAlpha = (absOffset / triggerThresholdPx).coerceIn(0f, 1f)
            Box(
                modifier = Modifier
                    .align(if (isFromMe) Alignment.CenterStart else Alignment.CenterEnd)
                    .padding(horizontal = 16.dp)
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.06f * hintAlpha)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    AppIcons.Reply,
                    contentDescription = null,
                    tint = AppTheme.accent.copy(alpha = hintAlpha),
                    modifier = Modifier.size(20.dp)
                )
            }
        }

        // Round checkbox parked on the LEFT edge of every row (matches the
        // multi-select pattern shown in the reference UI). Slides in from
        // off-screen as `selectionModeProgress` ramps 0→1, with an alpha
        // fade so it doesn't pop. Anchored to CenterStart so the same
        // position works for both own and incoming bubbles. The checkbox
        // itself is tappable (toggles this bubble in/out of the selection)
        // — the touch target is enlarged to a 44 dp box around the visible
        // circle so the tap is comfortable even with a fingertip.
        if (selectionModeProgress > 0.001f) {
            Box(
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .offset { IntOffset(checkboxSlidePx.toInt(), 0) }
                    .alpha(selectionModeProgress)
                    .size(44.dp)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onToggleSelection
                    ),
                contentAlignment = Alignment.Center
            ) {
                SelectionCheckbox(checked = isSelected)
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                // Selection-mode shift via start padding (not offset!) so
                // right-aligned bubbles stay constrained inside the row's
                // content area. With offset, own bubbles slid past the
                // screen's right edge because fillMaxWidth() reports the
                // parent width as their layout space and Arrangement.End
                // pinned them to it. Padding shrinks the available space
                // properly: start padding grows by 36 dp at full progress,
                // so incoming bubbles shift right by 36 dp and own
                // bubbles stay anchored to (parentWidth - 8 dp) — exactly
                // the behaviour the reference UI shows.
                .padding(
                    top = if (isGroupStart) 12.dp else 0.dp,
                    start = (8f + 40f * selectionModeProgress).dp,
                    end = 8.dp
                ),
            horizontalArrangement = if (isFromMe) Arrangement.End else Arrangement.Start,
            verticalAlignment = Alignment.Bottom
        ) {
            // A 1:1 has no sender avatar: incoming bubbles sit at the left edge,
            // with the same margin as your own on the right. Groups show who
            // sent each run: the photo sits beside the run's LAST bubble, and
            // the bubbles above it keep an avatar-wide gap so they line up.
            // `suppressAvatar` hands that spot to the sender's typing bubble.
            if (showSenderName && !isFromMe && channelUi == null) {
                if (isGroupEnd && !suppressAvatar) {
                    LiquidAvatar(name = msg.sender, modifier = Modifier.size(32.dp), avatarUrl = senderAvatar, fontSize = 14.sp)
                } else {
                    Spacer(Modifier.width(32.dp))
                }
                Spacer(Modifier.width(8.dp))
            }

            Column(horizontalAlignment = if (isFromMe) Alignment.End else Alignment.Start) {
                // Sender name only on the first bubble of an incoming group.
                // (Channel posts carry the channel name INSIDE the bubble
                // instead — Telegram style — see the text branch below.)
                if (showSenderName && !isFromMe && isGroupStart && channelUi == null) {
                    Text(ContactStore.displayName(msg.sender), fontSize = 12.sp, color = AppTheme.textPrimary.copy(0.4f), modifier = Modifier.padding(start = 4.dp, bottom = 2.dp))
                }
                val callEvent = msg.callEvent
                val sharedPlaylist = remember(msg.text) { PlaylistShare.parse(msg.text) }
                val sharedSong = remember(msg.text) { if (msg.isDeleted) null else SongShare.parse(msg.text) }
                if (callEvent != null) {
                    CallLogBubble(msg, callEvent, currentUser)
                } else if (sharedSong != null) {
                    SongMessageBubble(sharedSong, isFromMe)
                } else if (sharedPlaylist != null) {
                    PlaylistMessageBubble(sharedPlaylist, isFromMe)
                } else if (msg.text.startsWith("[IMAGE]") && channelUi == null) {
                    @OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
                    Box(
                        modifier = Modifier
                            .alpha(if (isFocused) 0f else 1f)
                            .offset { androidx.compose.ui.unit.IntOffset(dragOffsetX.toInt(), 0) }
                            .draggable(
                                orientation = Orientation.Horizontal,
                                state = draggableState,
                                onDragStopped = {
                                    val cur = dragOffsetX
                                    val crossed = if (isFromMe) cur < -triggerThresholdPx else cur > triggerThresholdPx
                                    if (crossed) {
                                        haptics.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
                                        onSwipeReply()
                                    }
                                    val anim = androidx.compose.animation.core.Animatable(cur)
                                    anim.animateTo(
                                        targetValue = 0f,
                                        animationSpec = androidx.compose.animation.core.spring(
                                            dampingRatio = androidx.compose.animation.core.Spring.DampingRatioMediumBouncy,
                                            stiffness = androidx.compose.animation.core.Spring.StiffnessMediumLow
                                        )
                                    ) { dragOffsetX = value }
                                    dragOffsetX = 0f
                                }
                            )
                            .onGloballyPositioned { bubbleBoundsInRoot = it.boundsInRoot() }
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = routeImageTap
                            )
                    ) {
                        ImageMessageBubble(msg) { url, cap -> onImageOpen(url, cap) }
                    }
                } else if (msg.text.startsWith("[VIDEO]") && channelUi == null) {
                    // Same gesture envelope as image bubbles — swipe-to-reply, long-press
                    // context menu, focus-alpha during overlay — with the tap routing into
                    // the fullscreen *video* viewer rather than the image one.
                    @OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
                    Box(
                        modifier = Modifier
                            .alpha(if (isFocused) 0f else 1f)
                            .offset { androidx.compose.ui.unit.IntOffset(dragOffsetX.toInt(), 0) }
                            .draggable(
                                orientation = Orientation.Horizontal,
                                state = draggableState,
                                onDragStopped = {
                                    val cur = dragOffsetX
                                    val crossed = if (isFromMe) cur < -triggerThresholdPx else cur > triggerThresholdPx
                                    if (crossed) {
                                        haptics.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
                                        onSwipeReply()
                                    }
                                    val anim = androidx.compose.animation.core.Animatable(cur)
                                    anim.animateTo(
                                        targetValue = 0f,
                                        animationSpec = androidx.compose.animation.core.spring(
                                            dampingRatio = androidx.compose.animation.core.Spring.DampingRatioMediumBouncy,
                                            stiffness = androidx.compose.animation.core.Spring.StiffnessMediumLow
                                        )
                                    ) { dragOffsetX = value }
                                    dragOffsetX = 0f
                                }
                            )
                            .onGloballyPositioned { bubbleBoundsInRoot = it.boundsInRoot() }
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = routeVideoTap
                            )
                    ) {
                        VideoMessageBubble(msg) { url, thumb, cap -> onVideoOpen(url, thumb, cap) }
                    }
                } else if (msg.text.startsWith("[VOICE]") && channelUi == null) {
                    // Voice bubble — wrapped in the same gesture layer as text bubbles so
                    // long-press opens the context menu, swipe sets reply, and focus-alpha
                    // hides the in-flow bubble while the overlay shows a re-positioned copy.
                    @OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
                    Box(
                        modifier = Modifier
                            .alpha(if (isFocused) 0f else 1f)
                            .offset { androidx.compose.ui.unit.IntOffset(dragOffsetX.toInt(), 0) }
                            .draggable(
                                orientation = Orientation.Horizontal,
                                state = draggableState,
                                onDragStopped = {
                                    val cur = dragOffsetX
                                    val crossed = if (isFromMe) cur < -triggerThresholdPx else cur > triggerThresholdPx
                                    if (crossed) {
                                        haptics.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
                                        onSwipeReply()
                                    }
                                    val anim = androidx.compose.animation.core.Animatable(cur)
                                    anim.animateTo(
                                        targetValue = 0f,
                                        animationSpec = androidx.compose.animation.core.spring(
                                            dampingRatio = androidx.compose.animation.core.Spring.DampingRatioMediumBouncy,
                                            stiffness = androidx.compose.animation.core.Spring.StiffnessMediumLow
                                        )
                                    ) { dragOffsetX = value }
                                    dragOffsetX = 0f
                                }
                            )
                            .onGloballyPositioned { bubbleBoundsInRoot = it.boundsInRoot() }
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = routeBubbleTap
                            )
                    ) {
                        // The tail: same shape and rule as a text bubble.
                        BubbleFillLayer(isFromMe, isGroupEnd)
                        VoiceMessageBubble(msg, surface = androidx.compose.ui.graphics.SolidColor(Color.Transparent), withTail = isGroupEnd)
                    }
                } else if (msg.text.startsWith("[FILE]") && channelUi == null) {
                    // File bubble — same gesture envelope as voice (swipe-to-reply,
                    // focus-alpha, tap routes to selection/context). The card's own
                    // download button opens the file.
                    @OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
                    Box(
                        modifier = Modifier
                            .alpha(if (isFocused) 0f else 1f)
                            .offset { androidx.compose.ui.unit.IntOffset(dragOffsetX.toInt(), 0) }
                            .draggable(
                                orientation = Orientation.Horizontal,
                                state = draggableState,
                                onDragStopped = {
                                    val cur = dragOffsetX
                                    val crossed = if (isFromMe) cur < -triggerThresholdPx else cur > triggerThresholdPx
                                    if (crossed) {
                                        haptics.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
                                        onSwipeReply()
                                    }
                                    val anim = androidx.compose.animation.core.Animatable(cur)
                                    anim.animateTo(
                                        targetValue = 0f,
                                        animationSpec = androidx.compose.animation.core.spring(
                                            dampingRatio = androidx.compose.animation.core.Spring.DampingRatioMediumBouncy,
                                            stiffness = androidx.compose.animation.core.Spring.StiffnessMediumLow
                                        )
                                    ) { dragOffsetX = value }
                                    dragOffsetX = 0f
                                }
                            )
                            .onGloballyPositioned { bubbleBoundsInRoot = it.boundsInRoot() }
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = routeBubbleTap
                            )
                    ) {
                        FileMessageBubble(msg.text, isFromMe)
                    }
                } else if ((LocationShare.parse(msg.text) != null || LiveLocation.parse(msg.text) != null) && channelUi == null) {
                    // Location card — same gesture envelope as every other
                    // non-text bubble, so swipe-to-reply and long-press behave
                    // identically. Tapping the card itself opens a map.
                    @OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
                    Box(
                        modifier = Modifier
                            .alpha(if (isFocused) 0f else 1f)
                            .offset { androidx.compose.ui.unit.IntOffset(dragOffsetX.toInt(), 0) }
                            .draggable(
                                orientation = Orientation.Horizontal,
                                state = draggableState,
                                onDragStopped = {
                                    val cur = dragOffsetX
                                    val crossed = if (isFromMe) cur < -triggerThresholdPx else cur > triggerThresholdPx
                                    if (crossed) {
                                        haptics.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
                                        onSwipeReply()
                                    }
                                    val anim = androidx.compose.animation.core.Animatable(cur)
                                    anim.animateTo(
                                        targetValue = 0f,
                                        animationSpec = androidx.compose.animation.core.spring(
                                            dampingRatio = androidx.compose.animation.core.Spring.DampingRatioMediumBouncy,
                                            stiffness = androidx.compose.animation.core.Spring.StiffnessMediumLow
                                        )
                                    ) { dragOffsetX = value }
                                    dragOffsetX = 0f
                                }
                            )
                            .onGloballyPositioned { bubbleBoundsInRoot = it.boundsInRoot() }
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = routeBubbleTap
                            )
                    ) {
                        if (LiveLocation.parse(msg.text) != null) {
                            LiveLocationBubble(msg.text, isFromMe)
                        } else {
                            LocationMessageBubble(msg.text, isFromMe)
                        }
                    }
                } else if (ContactShare.parse(msg.text) != null && channelUi == null) {
                    // Contact card. Its own buttons call/save; the surrounding
                    // envelope keeps reply, forward and selection working the
                    // same as for a file or a voice note.
                    @OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
                    Box(
                        modifier = Modifier
                            .alpha(if (isFocused) 0f else 1f)
                            .offset { androidx.compose.ui.unit.IntOffset(dragOffsetX.toInt(), 0) }
                            .draggable(
                                orientation = Orientation.Horizontal,
                                state = draggableState,
                                onDragStopped = {
                                    val cur = dragOffsetX
                                    val crossed = if (isFromMe) cur < -triggerThresholdPx else cur > triggerThresholdPx
                                    if (crossed) {
                                        haptics.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
                                        onSwipeReply()
                                    }
                                    val anim = androidx.compose.animation.core.Animatable(cur)
                                    anim.animateTo(
                                        targetValue = 0f,
                                        animationSpec = androidx.compose.animation.core.spring(
                                            dampingRatio = androidx.compose.animation.core.Spring.DampingRatioMediumBouncy,
                                            stiffness = androidx.compose.animation.core.Spring.StiffnessMediumLow
                                        )
                                    ) { dragOffsetX = value }
                                    dragOffsetX = 0f
                                }
                            )
                            .onGloballyPositioned { bubbleBoundsInRoot = it.boundsInRoot() }
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = routeBubbleTap
                            )
                    ) {
                        ContactMessageBubble(msg.text, isFromMe)
                    }
                } else {
                    // Quoted reply context, shown above the actual bubble.
                    if (!msg.replyToText.isNullOrBlank()) {
                        Box(
                            modifier = Modifier
                                .widthIn(max = 250.dp)
                                .padding(start = if (isFromMe) 0.dp else 6.dp, end = if (isFromMe) 6.dp else 0.dp, bottom = 4.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(Color.Black.copy(alpha = 0.05f))
                                .padding(horizontal = 10.dp, vertical = 6.dp)
                        ) {
                            Column {
                                Text(
                                    text = msg.replyToSender?.let { s ->
                                        if (currentUser.isNotEmpty() && s.equals(currentUser, ignoreCase = true)) "You"
                                        else ContactStore.displayName(s)
                                    } ?: "",
                                    color = AppTheme.accent,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1
                                )
                                Text(
                                    text = MessageDisplay.preview(msg.replyToText ?: ""),
                                    color = Color.Black.copy(0.55f),
                                    fontSize = 12.sp,
                                    maxLines = 2,
                                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                                )
                            }
                        }
                    }

                    val onBubbleColor = if (isFromMe) Color.White else AppTheme.textOnLightBubble
                    @OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
                    Box(
                        modifier = Modifier
                            .widthIn(max = 270.dp)
                            // Reactions sit at the top corner, half over the bubble (ReactionBadge):
                            // room for them, so they don't lie over the message above.
                            .padding(top = if (msg.reactions.values.any { it.isNotEmpty() } && channelUi == null) 12.dp else 0.dp)
                            // Hide the in-flow bubble while the overlay is showing — we render
                            // a copy of it inside the dialog overlay at the same spot. Layout
                            // size is preserved so siblings don't shuffle.
                            .alpha(if (isFocused) 0f else 1f)
                            // Drag/offset live on the bubble itself, not the full-width Row
                            // wrapping it. Otherwise vertical scroll gestures starting in the
                            // empty space next to a bubble had to wait for the draggable's
                            // touch-slop arbitration before LazyColumn picked them up — the
                            // "stops halfway" feel.
                            .offset { androidx.compose.ui.unit.IntOffset(dragOffsetX.toInt(), 0) }
                            .draggable(
                                orientation = Orientation.Horizontal,
                                state = draggableState,
                                onDragStopped = {
                                    val cur = dragOffsetX
                                    val crossed = if (isFromMe) cur < -triggerThresholdPx else cur > triggerThresholdPx
                                    if (crossed) {
                                        haptics.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
                                        onSwipeReply()
                                    }
                                    val anim = androidx.compose.animation.core.Animatable(cur)
                                    anim.animateTo(
                                        targetValue = 0f,
                                        animationSpec = androidx.compose.animation.core.spring(
                                            dampingRatio = androidx.compose.animation.core.Spring.DampingRatioMediumBouncy,
                                            stiffness = androidx.compose.animation.core.Spring.StiffnessMediumLow
                                        )
                                    ) { dragOffsetX = value }
                                    dragOffsetX = 0f
                                }
                            )
                    ) {
                        // Body and tail lobe as one outline, see-through over the
                        // aura (ChatAura.kt); the text sits above it, opaque.
                        if (!msg.isDeleted) BubbleFillLayer(isFromMe, showTail)
                        if (!msg.isDeleted && channelUi == null) {
                            ReactionBadge(msg.id, msg.reactions, currentUser, isFromMe) { e -> onReact?.invoke(e) }
                        }
                        Box(
                            modifier = Modifier
                                .onGloballyPositioned { bubbleBoundsInRoot = it.boundsInRoot() }
                                .then(
                                    if (msg.isDeleted) Modifier.background(Color.Black.copy(alpha = 0.04f), if (showTail) tailedShape else bubbleShape)
                                    else Modifier
                                )
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null,
                                    onClick = routeBubbleTap
                                )
                        ) {
                            Box(modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                                if (msg.isDeleted) {
                                    Text(
                                        "Message deleted",
                                        color = Color.Black.copy(alpha = 0.45f),
                                        fontSize = 14.sp,
                                        fontStyle = androidx.compose.ui.text.font.FontStyle.Italic
                                    )
                                } else {
                                    Column {
                                        // Link preview card above the text when the message
                                        // contains a URL.
                                        val rich = remember(msg.text) { RichText.decode(msg.text) }
                                        val msgUrl = remember(rich.text, ChatSettings.linkPreviews) {
                                            if (ChatSettings.linkPreviews) firstUrlIn(rich.text) else null
                                        }
                                        if (msgUrl != null) {
                                            LinkPreviewCard(
                                                url = msgUrl,
                                                modifier = Modifier
                                                    .widthIn(max = 250.dp)
                                                    .padding(bottom = 7.dp)
                                            )
                                        }
                                        // Channel identity INSIDE the bubble (Telegram style):
                                        // the channel's name in its avatar-palette color.
                                        if (channelUi != null && isGroupStart && channelUi.channelName.isNotBlank()) {
                                            Text(
                                                channelUi.channelName,
                                                color = avatarColorFor(channelUi.channelName),
                                                fontSize = 14.sp,
                                                fontWeight = FontWeight.Bold,
                                                fontFamily = SFFontFamily,
                                                modifier = Modifier.padding(bottom = 3.dp)
                                            )
                                        }
                                        val chText = msg.text
                                        when {
                                            msg.poll != null && channelUi != null -> {
                                                // Poll post — the "[POLL] question" marker text
                                                // becomes the interactive poll card in-bubble.
                                                PollView(
                                                    poll = msg.poll,
                                                    currentUser = channelUi.currentUser,
                                                    onVote = { idx -> channelUi.onVote(msg, idx) },
                                                    modifier = Modifier.width(240.dp)
                                                )
                                            }
                                            // ── Channel media, rendered INSIDE the one bubble ──
                                            channelUi != null && chText.startsWith("[IMAGE]") -> {
                                                val p = chText.removePrefix("[IMAGE]").split('|', limit = 3)
                                                val url = NetworkModule.absoluteUrl(p.getOrNull(0).orEmpty())
                                                val dims = p.getOrNull(1).orEmpty()
                                                val cap = p.getOrNull(2).orEmpty()
                                                val r = remember(dims) {
                                                    val xs = dims.split('x')
                                                    ((xs.getOrNull(0)?.toFloatOrNull() ?: 4f) /
                                                        (xs.getOrNull(1)?.toFloatOrNull() ?: 3f)).coerceIn(0.6f, 1.8f)
                                                }
                                                coil.compose.AsyncImage(
                                                    model = url,
                                                    contentDescription = cap.ifBlank { "Photo" },
                                                    contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                                                    modifier = Modifier
                                                        .widthIn(max = 240.dp)
                                                        .aspectRatio(r)
                                                        .clip(RoundedCornerShape(12.dp))
                                                        .clickable(
                                                            interactionSource = remember { MutableInteractionSource() },
                                                            indication = null
                                                        ) { onImageOpen(url, cap.ifBlank { null }) }
                                                )
                                                if (cap.isNotBlank()) {
                                                    Spacer(Modifier.height(6.dp))
                                                    Text(cap, color = onBubbleColor, fontSize = 15.sp, fontFamily = SFFontFamily)
                                                }
                                            }
                                            channelUi != null && chText.startsWith("[VIDEO]") -> {
                                                VideoMessageBubble(msg) { u, t, c -> onVideoOpen(u, t, c) }
                                            }
                                            channelUi != null && chText.startsWith("[VOICE]") -> {
                                                VoiceMessageBubble(msg, embedded = true)
                                            }
                                            channelUi != null && chText.startsWith("[FILE]") -> {
                                                FileMessageBubble(msg.text, isFromMe = false, embedded = true)
                                            }
                                            else -> {
                                                // Larger emoji (Personalization): emoji-only
                                                // messages render oversized, like iMessage.
                                                val emojiOnly = AppTheme.largerEmoji && isEmojiOnlyMessage(rich.text)
                                                Text(
                                                    text = RichText.annotate(
                                                        linkAnnotatedText(
                                                            rich.text,
                                                            if (isFromMe) Color.White else Color(0xFF0A66FF)
                                                        ),
                                                        rich.styles,
                                                        onBubbleColor
                                                    ),
                                                    color = onBubbleColor,
                                                    fontSize = if (emojiOnly) (ChatSettings.messageTextSize * 2.4f).sp else ChatSettings.messageTextSize.sp,
                                                    fontFamily = AppTheme.chatFontFamily,
                                                    fontWeight = AppTheme.messageFontWeight
                                                )
                                            }
                                        }
                                        if (msg.isEdited) {
                                            Text(
                                                "edited",
                                                color = onBubbleColor.copy(alpha = 0.55f),
                                                fontSize = 10.sp,
                                                modifier = Modifier.padding(top = 2.dp)
                                            )
                                        }
                                        // Channel post: Telegram-style meta INSIDE the bubble —
                                        // reaction chips, view count, and the comments row.
                                        if (channelUi != null) {
                                            ChannelBubbleMeta(msg = msg, ui = channelUi, onColor = onBubbleColor)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // Status indicator under the *last* own message. States:
                //  • pending (local-* id) < 3s old  → nothing (no premature "Queued")
                //  • pending ≥ 3s old               → "Queued" (no response yet)
                //  • acked by the server            → "Delivered"
                //  • read by the peer               → "Read • <when>"
                // A 1s tick lets it cross past the 3s mark and keeps the read
                // time fresh; Crossfade gives the smooth text-fade transition.
                if (isLastOwn || isLastReadAnchor) {
                    MessageStatusLabel(msg)
                }
            }
        }

    }
}

/**
 * Voice-message bubble. Shows a play/pause button + duration. Streams
 * audio via ExoPlayer (media3) so HTTP requests go through
 * NetworkModule.sharedOkHttp — same Cloudflare-pinned DNS resolver as
 * the rest of the app. The legacy android.media.MediaPlayer this used
 * to call bypassed every Java hook and resolved hostnames via the
 * native C++ DNS stack, which made voice playback hang on stale
 * router/ISP caches during a domain migration. One ExoPlayer per
 * bubble; released on dispose.
 *
 * Encoded format from sender: text = "[VOICE]<url>|<durationMs>".
 */
/**
 * A gradient ring that rotates smoothly around the content — used while a voice
 * message is being transcribed.
 *
 * The ring follows [corner], so it tracks the user's own corner-radius choice in
 * Personalization instead of assuming a fixed shape.
 *
 * Drawing approach: a sweep gradient has no rotation parameter, and rotating the
 * canvas would rotate the rounded rect with it. So we draw into a layer —
 * clipped to the outer rounded shape, filled with an oversized rotating gradient
 * (oversized so the rotated square still covers every corner), then punch out
 * the middle with DstOut. What survives is a ring in the exact shape of the
 * bubble, with the gradient sweeping around it.
 */
@Composable
/**
 * A light that runs round the bubble's OUTLINE while something works on it.
 *
 * [tailFromMe] adds the bubble's tail to that outline (true = tail on the
 * right, false = left, null = no tail): the tail is a separate shape drawn
 * beside the bubble, so the outline is the union of the two, and the glow is
 * a band just inside it — it flows round the corner and down the tail's
 * curve, and never fills the tail. Same geometry as [BubbleTail] +
 * [TailBubbleShape].
 */
private fun Modifier.rotatingGlowBorder(
    active: Boolean,
    corner: Dp,
    colors: List<Color>,
    width: Dp = 2.5.dp,
    tailFromMe: Boolean? = null,
): Modifier {
    if (!active) return this
    val transition = rememberInfiniteTransition(label = "glow")
    val angle by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(2400, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "glowAngle"
    )
    return this.drawWithCache {
        val r = corner.toPx()
        val bubble = Path().apply {
            addRoundRect(RoundRect(0f, 0f, size.width, size.height, CornerRadius(r, r)))
        }
        val outline = if (tailFromMe == null) bubble else tailedBubblePath(size, tailFromMe, corner, this)
        val band = Stroke(width = width.toPx() * 2f)   // centred on the edge, clipped to its inner half
        val pad = 14.dp.toPx()
        val layer = Rect(-pad, -pad, size.width + pad, size.height + pad)
        val span = kotlin.math.max(size.width, size.height) * 2f
        val brush = Brush.sweepGradient(colors)
        onDrawWithContent {
            drawContent()
            drawIntoCanvas { canvas ->
                canvas.saveLayer(layer, Paint())
                clipPath(outline) {
                    // The band's shape, then the moving colours poured into it.
                    drawPath(outline, Color.White, style = band)
                    rotate(angle, pivot = Offset(size.width / 2f, size.height / 2f)) {
                        drawRect(
                            brush = brush,
                            topLeft = Offset(size.width / 2f - span, size.height / 2f - span),
                            size = Size(span * 2, span * 2),
                            blendMode = BlendMode.SrcIn
                        )
                    }
                }
                canvas.restore()
            }
        }
    }
}

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
fun VoiceMessageBubble(
    msg: ChatMessage,
    embedded: Boolean = false,
    /**
     * Fill for the bubble. Supplied by the chat list so the player and its tail
     * share one gradient sweep; null means "work it out yourself", which is what
     * the channel-post and preview call sites want.
     */
    surface: androidx.compose.ui.graphics.Brush? = null,
    /** The chat list draws a tail beside this bubble; the transcribing glow follows it. */
    withTail: Boolean = false
) {
    // url | durationMs | waveform. The waveform is a run of '0'–'9', one per
    // bar, and is absent on anything recorded before it existed.
    val parts = msg.text.removePrefix("[VOICE]").split('|')
    val urlPart = parts.getOrNull(0).orEmpty()
    val durationMs = parts.getOrNull(1)?.toLongOrNull() ?: 0L
    val waveform = parts.getOrNull(2).orEmpty()
    val streamUrl = NetworkModule.absoluteUrl(urlPart)

    val context = LocalContext.current
    val bubbleColor = if (msg.isFromMe) AppTheme.accent else AppTheme.incomingBubble
    val contentColor = if (msg.isFromMe) Color.White else AppTheme.textOnLightBubble

    var isPlaying by remember(msg.id) { mutableStateOf(false) }
    var positionMs by remember(msg.id) { mutableLongStateOf(0L) }
    var hasLoaded by remember(msg.id) { mutableStateOf(false) }
    // Plus transcript state. Kept per-message so reopening a chat re-fetches
    // from the server cache (free) rather than holding it in memory forever.
    var transcript by remember(msg.id) { mutableStateOf<String?>(null) }
    var transcribing by remember(msg.id) { mutableStateOf(false) }
    val transcribeScope = rememberCoroutineScope()
    // Transcription sends the audio to a third party, so the first time it is
    // asked for, the app says so and waits for a yes. Remembered per device.
    val transcribeCtx = LocalContext.current
    var askTranscribeConsent by remember(msg.id) { mutableStateOf(false) }
    val showTranscribing = transcribing
    // Retained so the collapse animation still has text to render on its way out.
    var lastTranscript by remember(msg.id) { mutableStateOf("") }
    LaunchedEffect(transcript) { transcript?.let { lastTranscript = it } }

    val player = remember(msg.id) {
        val authHeaders = NetworkModule.getAuthToken()
            ?.let { mapOf("Authorization" to "Bearer $it") }
            .orEmpty()
        val httpFactory = androidx.media3.datasource.okhttp.OkHttpDataSource.Factory(
            NetworkModule.sharedOkHttp
        ).setDefaultRequestProperties(authHeaders)
        val sourceFactory = androidx.media3.exoplayer.source.DefaultMediaSourceFactory(context)
            .setDataSourceFactory(httpFactory)
        androidx.media3.exoplayer.ExoPlayer.Builder(context)
            .setMediaSourceFactory(sourceFactory)
            .build()
            .also { p ->
                p.addListener(object : androidx.media3.common.Player.Listener {
                    override fun onPlaybackStateChanged(state: Int) {
                        if (state == androidx.media3.common.Player.STATE_ENDED) {
                            // Reset to the beginning so the next tap on the
                            // play button starts from frame 0 — matches the
                            // MediaPlayer-era behaviour the bubble's UI expects.
                            p.playWhenReady = false
                            p.seekTo(0)
                            positionMs = 0L
                            // Media Controlling → "Continuous playback": hand
                            // off to the next voice note in the thread. The bus
                            // no-ops when the setting is off or nothing follows.
                            VoicePlaybackBus.noteFinished(msg.id)
                        }
                    }
                    override fun onIsPlayingChanged(playing: Boolean) {
                        isPlaying = playing
                    }
                })
            }
    }
    // Starts this note from wherever it is, loading on first use — the same
    // path the play button takes. Held here so VoicePlaybackBus can drive it
    // for Continuous playback.
    val startPlayback: () -> Unit = {
        runCatching {
            if (!hasLoaded) {
                player.setMediaItem(androidx.media3.common.MediaItem.fromUri(streamUrl))
                player.prepare()
                hasLoaded = true
            }
            player.playWhenReady = true
        }.onFailure { DebugState.log("Voice", "auto-advance failed: ${it.message}") }
    }

    // Register with the shared bus so (a) starting this note stops any other
    // one, and (b) the next note can be started when this one ends.
    DisposableEffect(msg.id) {
        VoicePlaybackBus.register(
            msg.id,
            VoicePlaybackBus.VoiceHandle(
                play = startPlayback,
                stop = { runCatching { player.playWhenReady = false } }
            )
        )
        onDispose {
            VoicePlaybackBus.unregister(msg.id)
            runCatching { player.release() }
        }
    }

    // Media Controlling → "Playback speed". Applied live so dragging the
    // slider in Settings changes an already-playing note on return.
    LaunchedEffect(MediaSettings.playbackSpeed) {
        runCatching { player.setPlaybackSpeed(MediaSettings.playbackSpeed) }
    }

    // Media Controlling → "Raise to listen". While this note is playing, the
    // proximity sensor switches the output between the loudspeaker and the
    // earpiece, so lifting the phone to your ear moves the audio there —
    // done by re-declaring the stream's usage, which is what actually routes
    // it, rather than by poking AudioManager's speakerphone flag.
    val ctxForSensor = androidx.compose.ui.platform.LocalContext.current
    DisposableEffect(isPlaying, MediaSettings.raiseToListen) {
        if (!isPlaying || !MediaSettings.raiseToListen) return@DisposableEffect onDispose { }
        val sm = ctxForSensor.getSystemService(android.content.Context.SENSOR_SERVICE)
            as? android.hardware.SensorManager
        val proximity = sm?.getDefaultSensor(android.hardware.Sensor.TYPE_PROXIMITY)
        if (sm == null || proximity == null) return@DisposableEffect onDispose { }
        val listener = object : android.hardware.SensorEventListener {
            override fun onAccuracyChanged(s: android.hardware.Sensor?, a: Int) = Unit
            override fun onSensorChanged(e: android.hardware.SensorEvent) {
                val near = e.values.firstOrNull()?.let { it < (proximity.maximumRange).coerceAtMost(5f) } ?: false
                runCatching {
                    player.setAudioAttributes(
                        androidx.media3.common.AudioAttributes.Builder()
                            .setContentType(androidx.media3.common.C.AUDIO_CONTENT_TYPE_SPEECH)
                            .setUsage(
                                if (near) androidx.media3.common.C.USAGE_VOICE_COMMUNICATION
                                else androidx.media3.common.C.USAGE_MEDIA
                            )
                            .build(),
                        /* handleAudioFocus = */ true
                    )
                }
            }
        }
        sm.registerListener(listener, proximity, android.hardware.SensorManager.SENSOR_DELAY_NORMAL)
        onDispose { sm.unregisterListener(listener) }
    }

    // Media Controlling → "Background audio" (off by default): pause when the
    // app leaves the foreground. With it on we simply don't interfere, and
    // ExoPlayer keeps going.
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, MediaSettings.backgroundAudio) {
        val obs = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_STOP && !MediaSettings.backgroundAudio) {
                runCatching { player.playWhenReady = false }
            }
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
    }

    LaunchedEffect(isPlaying) {
        if (isPlaying) VoicePlaybackBus.noteStarted(msg.id)
        while (isPlaying) {
            runCatching { positionMs = player.currentPosition }
            delay(80)
        }
    }
    val effectiveDurationMs = if (durationMs > 0) durationMs else {
        runCatching { player.duration.coerceAtLeast(0) }.getOrDefault(0L)
    }

    // Follows the user's Personalization → corner radius, so the bubble and the
    // transcribing glow share one shape and stay in sync when it changes.
    val bubbleCorner = if (embedded) 14.dp else AppTheme.bubbleCorner
    Box(
        modifier = Modifier
            .widthIn(max = 270.dp)
            // Before the clip below: the glow runs on round the tail, which
            // sits outside this box.
            .rotatingGlowBorder(
                active = showTranscribing,
                corner = bubbleCorner,
                colors = listOf(
                    AppTheme.accent,
                    Color(0xFFDD00FF),
                    Color(0xFF00E0FF),
                    AppTheme.accent, // repeat the first so the sweep wraps seamlessly
                ),
                tailFromMe = if (withTail && !embedded) msg.isFromMe else null
            )
            // Embedded (channel bubble): drop the standalone bubble surface so
            // the voice player sits inside the shared channel bubble.
            .then(
                if (embedded) Modifier
                else Modifier
                    .clip(if (withTail) TailBubbleShape(msg.isFromMe, bubbleCorner) else RoundedCornerShape(bubbleCorner))
                    .background(
                        surface ?: if (msg.isFromMe) AppTheme.outgoingBubbleBrush
                        else androidx.compose.ui.graphics.SolidColor(AppTheme.incomingBubble)
                    )
            )
            .padding(horizontal = if (embedded) 0.dp else 10.dp, vertical = if (embedded) 0.dp else 8.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(contentColor.copy(alpha = 0.18f))
                    .clickable {
                        runCatching {
                            if (isPlaying) {
                                player.playWhenReady = false
                            } else {
                                // Lazy-load on first tap so a chat full of
                                // voice messages doesn't fire off N parallel
                                // HTTP fetches at compose time.
                                if (!hasLoaded) {
                                    player.setMediaItem(
                                        androidx.media3.common.MediaItem.fromUri(streamUrl)
                                    )
                                    player.prepare()
                                    hasLoaded = true
                                }
                                player.playWhenReady = true
                            }
                        }.onFailure {
                            DebugState.log("Voice", "playback failed: ${it.message}")
                        }
                    },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    if (isPlaying) AppIcons.Pause else AppIcons.PlayArrow,
                    contentDescription = if (isPlaying) "Pause" else "Play",
                    tint = contentColor,
                    modifier = Modifier.size(22.dp)
                )
            }

            // The waveform IS the progress bar: bars behind the playhead are
            // solid, ahead of it faded. One control doing one job, instead of a
            // decorative wave above a separate line that repeats it.
            Column(modifier = Modifier.weight(1f, fill = false).widthIn(min = 120.dp)) {
                val total = effectiveDurationMs.coerceAtLeast(1L)
                val frac = (positionMs.toFloat() / total).coerceIn(0f, 1f)
                // Waveform and duration on ONE line. The time used to sit on its
                // own row under the wave, which made every voice message two
                // rows tall to show one number.
                Row(verticalAlignment = Alignment.CenterVertically) {
                    VoiceWaveform(
                        waveform = waveform,
                        progress = frac,
                        color = contentColor,
                        modifier = Modifier.weight(1f).height(22.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = formatRecordingTime(if (isPlaying) positionMs else effectiveDurationMs),
                        color = contentColor.copy(alpha = 0.85f),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    // Alline Plus: transcribe. Only offered to subscribers — the
                    // free tier never sees the affordance, so it reads as a perk
                    // rather than a paywall. The server re-checks entitlement.
                    if (PlusState.active) {
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = when {
                                showTranscribing -> "Transcribing…"
                                transcript != null -> "Hide text"
                                else -> "Transcribe"
                            },
                            color = contentColor.copy(alpha = if (showTranscribing) 0.6f else 0.95f),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(contentColor.copy(alpha = 0.14f))
                                // 32.dp tall keeps the tap target close to the
                                // 48dp guidance without a chip that dwarfs the
                                // player row it sits in.
                                .heightIn(min = 32.dp)
                                .clickable(enabled = !showTranscribing) {
                                    if (transcript != null) { transcript = null; return@clickable }
                                    val consentPrefs = transcribeCtx.getSharedPreferences("alline_plus", android.content.Context.MODE_PRIVATE)
                                    if (!consentPrefs.getBoolean("transcribe_consent", false)) {
                                        askTranscribeConsent = true
                                        return@clickable
                                    }
                                    transcribing = true
                                    transcribeScope.launch {
                                        // Hold the glow for at least a beat: a cached
                                        // transcript returns almost instantly, and a
                                        // one-frame flash reads as a glitch rather
                                        // than as work being done.
                                        val startedAt = System.currentTimeMillis()
                                        val (text, err) = NetworkModule.transcribeVoice(urlPart)
                                        val elapsed = System.currentTimeMillis() - startedAt
                                        if (elapsed < 1000L) delay(1000L - elapsed)
                                        transcribing = false
                                        transcript = when {
                                            text != null && text.isNotBlank() -> text
                                            text != null -> "(no speech detected)"
                                            err == "plus_required" -> "Alline Plus required."
                                            err == "transcription_unavailable" -> "Transcription isn't available yet."
                                            err == "rate_limited" -> "Too many requests — try again in a minute."
                                            else -> "Couldn't transcribe this message."
                                        }
                                    }
                                }
                                .padding(horizontal = 14.dp, vertical = 7.dp)
                        )
                        if (askTranscribeConsent) {
                            GroupConfirmDialog(
                                title = "Transcribe voice messages?",
                                message = "To turn speech into text, the voice message you choose is sent to " +
                                    "our transcription provider, OpenAI. Only messages you tap Transcribe on are sent.",
                                confirmLabel = "Transcribe",
                                confirmColor = AppTheme.accent,
                                onConfirm = {
                                    askTranscribeConsent = false
                                    transcribeCtx.getSharedPreferences("alline_plus", android.content.Context.MODE_PRIVATE)
                                        .edit().putBoolean("transcribe_consent", true).apply()
                                    transcribing = true
                                    transcribeScope.launch {
                                        val (text, err) = NetworkModule.transcribeVoice(urlPart)
                                        transcribing = false
                                        transcript = when {
                                            text != null && text.isNotBlank() -> text
                                            text != null -> "(no speech detected)"
                                            err == "plus_required" -> "Alline Plus required."
                                            err == "transcription_unavailable" -> "Transcription isn't available yet."
                                            err == "rate_limited" -> "Too many requests — try again in a minute."
                                            else -> "Couldn't transcribe this message."
                                        }
                                    }
                                },
                                onDismiss = { askTranscribeConsent = false }
                            )
                        }

                    }
                }
            }
        }

        // Transcript sits under the player, inside the same bubble. The bubble
        // grows into it rather than snapping: expandVertically animates the
        // measured height, so text of any length opens and closes smoothly.
        androidx.compose.animation.AnimatedVisibility(
            visible = transcript != null,
            enter = androidx.compose.animation.expandVertically(
                animationSpec = tween(280, easing = FastOutSlowInEasing),
                expandFrom = Alignment.Top
            ) + androidx.compose.animation.fadeIn(tween(200, delayMillis = 60)),
            exit = androidx.compose.animation.shrinkVertically(
                animationSpec = tween(240, easing = FastOutSlowInEasing),
                shrinkTowards = Alignment.Top
            ) + androidx.compose.animation.fadeOut(tween(140))
        ) {
            Column {
                Spacer(Modifier.height(46.dp))
                Text(
                    // Keep the last text while collapsing so it fades out with
                    // content rather than blanking on the first frame.
                    text = transcript ?: lastTranscript,
                    color = contentColor.copy(alpha = 0.92f),
                    fontSize = 13.5.sp,
                    lineHeight = 18.sp,
                    modifier = Modifier.padding(top = 8.dp)
                )
            }
        }
    }
}

/**
 * Full-screen overlay that confirms a selected image before sending. The image fills
 * most of the screen; a single caption text field sits above the bottom controls.
 */
@Composable
fun ImagePreviewOverlay(
    imageUri: android.net.Uri,
    caption: String,
    onCaptionChange: (String) -> Unit,
    isSending: Boolean,
    onCancel: () -> Unit,
    onSend: () -> Unit
) {
    // Local backdrop capturing the displayed image, so the close X can refract it.
    val imageBackdrop = rememberGlassBackdrop()
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = { /* swallow */ }
            )
    ) {
        // Media layer: video URIs play in a looping VideoView; everything else
        // (regular image URIs) goes through Coil as before. We resolve the MIME
        // via the ContentResolver so file:// and content:// both work — gallery
        // URIs come back with a proper "video/mp4" type, photo URIs with "image/*".
        val ctx = androidx.compose.ui.platform.LocalContext.current
        val isVideo = remember(imageUri) {
            ctx.contentResolver.getType(imageUri)?.startsWith("video/") == true
        }
        Box(
            modifier = Modifier.fillMaxSize().glassSource(imageBackdrop),
            contentAlignment = Alignment.Center
        ) {
            if (isVideo) {
                // VideoView intrinsically reports 0px height until the media is
                // prepared, so `fillMaxWidth()` alone collapses the view to nothing
                // and the user sees an empty area. Filling the whole media slot
                // lets VideoView's own letterbox-on-aspect handle the centring.
                androidx.compose.ui.viewinterop.AndroidView(
                    factory = { c ->
                        android.widget.VideoView(c).apply {
                            setVideoURI(imageUri)
                            setOnPreparedListener { mp ->
                                mp.isLooping = true
                                start()
                            }
                        }
                    },
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(bottom = 160.dp)
                )
            } else {
                // Force-disable crossfade so a memory-cached bitmap (i.e. anything
                // the user has already opened in this session) appears on the very
                // first frame the AsyncImage composes, instead of fading in. The
                // request explicitly opts into memory cache reads so reopens of the
                // same URL never re-decode.
                val imageRequest = remember(imageUri, ctx) {
                    coil.request.ImageRequest.Builder(ctx)
                        .data(imageUri)
                        .crossfade(false)
                        .memoryCachePolicy(coil.request.CachePolicy.ENABLED)
                        .diskCachePolicy(coil.request.CachePolicy.ENABLED)
                        .build()
                }
                coil.compose.AsyncImage(
                    model = imageRequest,
                    contentDescription = null,
                    contentScale = androidx.compose.ui.layout.ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 160.dp)
                )
            }
        }

        // The close X, as glass over the picture. `safeDrawing` covers status bar +
        // cutout in a single inset, so the X never tucks behind a punch-hole on devices
        // where the cutout extends past the nominal status-bar height.
        GlassIconButton(
            onClick = onCancel,
            backdrop = imageBackdrop,
            icon = AppIcons.Close,
            contentDescription = "Cancel",
            modifier = Modifier
                .align(Alignment.TopStart)
                .windowInsetsPadding(
                    WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Start)
                )
                .padding(start = 16.dp, top = 12.dp),
            size = 44.dp,
            iconSize = 20.dp
        )

        // Bottom dock: caption + send.
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .imePadding()
                .padding(start = 14.dp, end = 14.dp, bottom = 34.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .clip(RoundedCornerShape(24.dp))
                    .background(Color.Black.copy(alpha = 0.55f))
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                BasicTextField(
                    value = caption,
                    onValueChange = onCaptionChange,
                    modifier = Modifier.weight(1f),
                    textStyle = TextStyle(fontSize = 15.sp, color = Color.White),
                    cursorBrush = androidx.compose.ui.graphics.SolidColor(Color.White),
                    decorationBox = { inner ->
                        Box(contentAlignment = Alignment.CenterStart) {
                            if (caption.isEmpty()) {
                                Text("Add a caption…", color = Color.White.copy(alpha = 0.55f), fontSize = 15.sp)
                            }
                            inner()
                        }
                    }
                )
                Spacer(Modifier.width(10.dp))
                Box(
                    modifier = Modifier
                        .size(width = 60.dp, height = 40.dp)
                        .clip(RoundedCornerShape(20.dp))
                        .background(AppTheme.accent)
                        .clickable(enabled = !isSending, onClick = onSend),
                    contentAlignment = Alignment.Center
                ) {
                    if (isSending) {
                        CircularProgressIndicator(color = Color.White, strokeWidth = 2.dp, modifier = Modifier.size(20.dp))
                    } else {
                        Icon(AppIcons.ArrowUpward, "Send", tint = Color.White, modifier = Modifier.size(20.dp))
                    }
                }
            }
        }
    }
}

/**
 * Fullscreen image viewer — tap an image bubble to open. Pinch-zoom isn't implemented
 * yet (could layer Modifier.transformable later); for now tap-to-dismiss is enough.
 */
@Composable
fun FullscreenImageViewer(
    url: String,
    caption: String?,
    onDismiss: () -> Unit,
    // Surface-tap callback. Mirrors the video viewer's onToggleControls
    // hook so the outer FullscreenMediaViewer can route taps the same
    // way regardless of media type — most importantly, taps on an image
    // while the more-menu is open will now ask the parent to close it
    // safely (the parent bumps menuCloseRequest and the dropdown
    // dismisses without dragging the rest of the chrome down with it).
    onSurfaceTap: () -> Unit = {}
) {
    // Root is a Box; the inner clickable handles tap-only (no ripple) so
    // the outer FullscreenMediaViewer's HorizontalPager keeps owning
    // horizontal swipe gestures — clickable only fires on a quick up
    // without drag, which doesn't fight pager arbitration.
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onSurfaceTap
            )
    ) {
        // Cached / no-crossfade ImageRequest so reopening an already-viewed
        // image hits Coil's memory cache and renders synchronously instead of
        // fading in from blank.
        val ctx = androidx.compose.ui.platform.LocalContext.current
        val imageRequest = remember(url, ctx, MediaSettings.autoplayGifs) {
            coil.request.ImageRequest.Builder(ctx)
                .data(url)
                .crossfade(false)
                .memoryCachePolicy(coil.request.CachePolicy.ENABLED)
                .diskCachePolicy(coil.request.CachePolicy.ENABLED)
                .applyGifPolicy()
                .build()
        }
        // Closes the obvious hole: the bubble may be covered, but the bubble's
        // own tap handler still opens this viewer. Same verdict, same rule.
        // `isFromMe = false` because the viewer has no sender context — an
        // uncovered bubble can't reach a covered viewer anyway, since `covered`
        // already returned false for your own uploads.
        if (SensitiveMedia.covered(url, isFromMe = false)) {
            SensitiveMediaCover()
            return@Box
        }
        coil.compose.AsyncImage(
            model = imageRequest,
            contentDescription = caption,
            contentScale = androidx.compose.ui.layout.ContentScale.Fit,
            modifier = Modifier.fillMaxSize()
        )
        if (!caption.isNullOrBlank()) {
            Text(
                text = caption,
                color = Color.White,
                fontSize = 15.sp,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(horizontal = 20.dp, vertical = 40.dp)
            )
        }
    }
}

/**
 * Image bubble. Renders the uploaded image with proper aspect ratio (parsed from the
 * encoded `<w>x<h>` segment so the bubble doesn't pop in once Coil reports a size),
 * optional caption underneath, and a tap handler that opens the fullscreen viewer.
 */
@Composable
fun ImageMessageBubble(msg: ChatMessage, onOpen: (String, String?) -> Unit) {
    val payload = msg.text.removePrefix("[IMAGE]")
    val parts = payload.split('|', limit = 3)
    val urlPart = parts.getOrNull(0).orEmpty()
    val dims = parts.getOrNull(1).orEmpty()
    val caption = parts.getOrNull(2).orEmpty()
    val absoluteUrl = NetworkModule.absoluteUrl(urlPart)
    val (w, h) = remember(dims) {
        val xs = dims.split('x')
        val ww = xs.getOrNull(0)?.toIntOrNull() ?: 4
        val hh = xs.getOrNull(1)?.toIntOrNull() ?: 3
        ww to hh
    }
    val ratio = (w.toFloat() / h.toFloat()).coerceIn(0.5f, 1.8f)

    val ctx = androidx.compose.ui.platform.LocalContext.current
    // Auto-download media (Chat Settings): incoming media waits for a tap when
    // off. Own messages + auto-download on → load immediately.
    var loadRequested by remember(msg.id) { mutableStateOf(ChatSettings.autoDownloadMedia || msg.isFromMe) }
    // Network-decoded loads fade in over 220ms; Coil auto-suppresses the
    // crossfade for memory-cache hits, so cached reopens still snap.
    val imageRequest = remember(absoluteUrl, ctx, MediaSettings.autoplayGifs) {
        coil.request.ImageRequest.Builder(ctx)
            .data(absoluteUrl)
            .crossfade(220)
            .memoryCachePolicy(coil.request.CachePolicy.ENABLED)
            .diskCachePolicy(coil.request.CachePolicy.ENABLED)
            .applyGifPolicy()
            .build()
    }
    Column(horizontalAlignment = if (msg.isFromMe) Alignment.End else Alignment.Start) {
        Box(
            modifier = Modifier
                .widthIn(max = 260.dp)
                .aspectRatio(ratio)
                .clip(RoundedCornerShape(18.dp))
                .background(Color.Black.copy(alpha = 0.05f))
            // Intentionally no `.clickable` here. The outer `combinedClickable`
            // in `MessageBubble` owns tap-to-open AND long-press-to-menu; an
            // inner clickable would consume the touch event and silently kill
            // the long-press handler (which is exactly why holding an image
            // bubble used to do nothing).
        ) {
            // 18+ cover comes first: it must win over both the loaded image and
            // the tap-to-load placeholder, and unlike that placeholder it is not
            // tappable through.
            if (SensitiveMedia.covered(absoluteUrl, msg.isFromMe)) {
                SensitiveMediaCover(compact = true)
            } else if (loadRequested) {
                coil.compose.AsyncImage(
                    model = imageRequest,
                    contentDescription = caption.ifBlank { "Image" },
                    contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                MediaTapToLoadOverlay(label = "Tap to load photo") { loadRequested = true }
            }
        }
        if (caption.isNotBlank()) {
            Spacer(Modifier.height(4.dp))
            Text(
                text = caption,
                color = if (msg.isFromMe) Color.White else AppTheme.textOnLightBubble,
                fontSize = 14.sp,
                modifier = Modifier
                    .widthIn(max = 260.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(if (msg.isFromMe) AppTheme.accent else AppTheme.incomingBubble)
                    .padding(horizontal = 12.dp, vertical = 8.dp)
            )
        }
    }
}

/**
 * Placeholder shown in place of incoming media when "Auto-download media" is
 * off (Chat Settings). Tapping it loads the media inline.
 */
@Composable
private fun MediaTapToLoadOverlay(label: String = "Tap to load", onLoad: () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFFE3E3E8))
            .clickable { onLoad() },
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Box(
                modifier = Modifier.size(46.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.55f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(AppIcons.Download, contentDescription = null, tint = Color.White, modifier = Modifier.size(22.dp))
            }
            Spacer(Modifier.height(8.dp))
            Text(label, color = Color.Black.copy(0.6f), fontSize = 13.sp, fontWeight = FontWeight.Medium)
        }
    }
}

/**
 * Video bubble. Renders the first-frame PNG thumbnail uploaded alongside the mp4, with
 * a play button overlaid so the bubble reads as "video, not image." Tap fires
 * `onOpen(videoUrl, caption)` to launch the fullscreen player.
 *
 * Message format: `[VIDEO]<videoUrl>|<thumbUrl>|<w>x<h>|<caption>` — videoUrl can be
 * blank if the upload failed and we degraded to image-only (in which case the bubble
 * still shows the thumb but the play overlay is suppressed).
 */
@Composable
fun VideoMessageBubble(msg: ChatMessage, onOpen: (String, String?, String?) -> Unit) {
    val payload = msg.text.removePrefix("[VIDEO]")
    val parts = payload.split('|', limit = 4)
    val videoPart = parts.getOrNull(0).orEmpty()
    val thumbPart = parts.getOrNull(1).orEmpty()
    val dims = parts.getOrNull(2).orEmpty()
    val caption = parts.getOrNull(3).orEmpty()
    // `absoluteUrl("")` would resolve to the bare server URL, which would falsely
    // make the play badge appear even when the upload failed. Gate on the raw part.
    val hasVideo = videoPart.isNotBlank()
    val videoUrl = if (hasVideo) NetworkModule.absoluteUrl(videoPart) else ""
    val thumbUrl = if (thumbPart.isBlank()) null else NetworkModule.absoluteUrl(thumbPart)

    // Bubble-level preload removed. The unified `FullscreenMediaViewer`'s
    // `HorizontalPager` now mounts the current page + a neighbour on each side
    // when the user taps a thumbnail, and each mount goes through
    // `VideoPlayerCache.get(url)` itself — so warm-up happens just-in-time the
    // moment the viewer opens. Keeping a separate preload here was thrashing
    // the cache against the pager (debug capture showed the same video being
    // evicted 18s after being prepared, then re-`MISS`ing when the user swiped
    // back to it). First-open feel is preserved because `prepareAsync` is what
    // fires either way; we just stop competing with ourselves for cache slots.
    val (w, h) = remember(dims) {
        val xs = dims.split('x')
        val ww = xs.getOrNull(0)?.toIntOrNull() ?: 4
        val hh = xs.getOrNull(1)?.toIntOrNull() ?: 3
        ww to hh
    }
    val ratio = (w.toFloat() / h.toFloat()).coerceIn(0.5f, 1.8f)

    val ctx = androidx.compose.ui.platform.LocalContext.current
    // Auto-download media (Chat Settings): incoming video thumbnails wait for a
    // tap when off.
    var loadRequested by remember(msg.id) { mutableStateOf(ChatSettings.autoDownloadMedia || msg.isFromMe) }
    val thumbRequest = remember(thumbUrl, ctx) {
        coil.request.ImageRequest.Builder(ctx)
            .data(thumbUrl)
            .crossfade(220)
            .memoryCachePolicy(coil.request.CachePolicy.ENABLED)
            .diskCachePolicy(coil.request.CachePolicy.ENABLED)
            .build()
    }
    Column(horizontalAlignment = if (msg.isFromMe) Alignment.End else Alignment.Start) {
        Box(
            modifier = Modifier
                .widthIn(max = 260.dp)
                .aspectRatio(ratio)
                .clip(RoundedCornerShape(18.dp))
                .background(Color.Black.copy(alpha = 0.05f))
            // No inner `.clickable` — outer combinedClickable in MessageBubble
            // owns tap-to-play AND long-press-to-menu. Inner clickable was
            // eating the long-press event.
        ) {
            if (!loadRequested) {
                MediaTapToLoadOverlay(label = "Tap to load video") { loadRequested = true }
            } else {
            coil.compose.AsyncImage(
                model = thumbRequest,
                contentDescription = caption.ifBlank { "Video" },
                contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
            if (hasVideo) {
                // Centered translucent play badge — same idiom every gallery / chat app
                // uses to mark a video tile.
                Box(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .size(54.dp)
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.45f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        AppIcons.PlayArrow,
                        contentDescription = "Play",
                        tint = Color.White,
                        modifier = Modifier.size(34.dp)
                    )
                }
            }
            } // end else (loadRequested)
        }
        if (caption.isNotBlank()) {
            Spacer(Modifier.height(4.dp))
            Text(
                text = caption,
                color = if (msg.isFromMe) Color.White else AppTheme.textOnLightBubble,
                fontSize = 14.sp,
                modifier = Modifier
                    .widthIn(max = 260.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(if (msg.isFromMe) AppTheme.accent else AppTheme.incomingBubble)
                    .padding(horizontal = 12.dp, vertical = 8.dp)
            )
        }
    }
}

/** One entry in the chat's media list. URL is already absolute (resolved through
 *  NetworkModule.absoluteUrl) so consumers don't need to re-resolve. */
data class MediaItem(
    val url: String,
    val thumbUrl: String?,
    val caption: String?,
    val isVideo: Boolean
)

data class MediaViewerState(val items: List<MediaItem>, val startIndex: Int)

fun buildChatMediaList(messages: List<ChatMessage>): List<MediaItem> =
    messages.mapNotNull { msg ->
        when {
            msg.text.startsWith("[IMAGE]") -> {
                val parts = msg.text.removePrefix("[IMAGE]").split('|', limit = 3)
                val imgUrl = parts.getOrNull(0).orEmpty()
                if (imgUrl.isBlank()) null else MediaItem(
                    url = NetworkModule.absoluteUrl(imgUrl),
                    thumbUrl = null,
                    caption = parts.getOrNull(2)?.ifBlank { null },
                    isVideo = false
                )
            }
            msg.text.startsWith("[VIDEO]") -> {
                val parts = msg.text.removePrefix("[VIDEO]").split('|', limit = 4)
                val videoPart = parts.getOrNull(0).orEmpty()
                val thumbPart = parts.getOrNull(1).orEmpty()
                if (videoPart.isBlank()) null else MediaItem(
                    url = NetworkModule.absoluteUrl(videoPart),
                    thumbUrl = if (thumbPart.isBlank()) null else NetworkModule.absoluteUrl(thumbPart),
                    caption = parts.getOrNull(3)?.ifBlank { null },
                    isVideo = true
                )
            }
            else -> null
        }
    }

// VideoMoreMenu + VideoMenuOption have moved to AppDropdown.kt as
// AppDropdown + AppDropdownOption (general-purpose reusable). All
// call sites here use the renamed symbols.


@Composable
fun FullscreenMediaViewer(
    items: List<MediaItem>,
    startIndex: Int,
    onDismiss: () -> Unit
) {
    if (items.isEmpty()) return
    val safeStart = startIndex.coerceIn(0, items.size - 1)
    val pagerState = androidx.compose.foundation.pager.rememberPagerState(initialPage = safeStart) { items.size }
    val outerBackdrop = rememberGlassBackdrop()

    // Hoisted auto-hide state. Lives at the pager level so the chevron drawn
    // here hides in lockstep with each video page's in-page controls. Each
    // video page reports its current play/seek state via the callbacks below;
    // for image pages we treat "playing" as false so the timer never fires
    // and the chrome stays put on a still image.
    var showControls by remember { mutableStateOf(true) }
    var lastInteractionMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var currentIsPlaying by remember { mutableStateOf(false) }
    var currentIsSeeking by remember { mutableStateOf(false) }
    // VideoMoreMenu open-state hoisted up so the auto-hide timer can
    // pause while the menu is up — a dropdown that the user has just
    // opened shouldn't vanish three seconds later. The close-request
    // counter is bumped by toggleControls (below) when a surface tap
    // happens while the menu is open, so that tap closes the menu
    // safely instead of cascading into a hide-everything.
    var isMenuOpen by remember { mutableStateOf(false) }
    var menuCloseRequest by remember { mutableIntStateOf(0) }
    LaunchedEffect(
        showControls, lastInteractionMs, currentIsPlaying, currentIsSeeking, isMenuOpen
    ) {
        if (showControls && currentIsPlaying && !currentIsSeeking && !isMenuOpen) {
            kotlinx.coroutines.delay(3000L)
            if (currentIsPlaying && !currentIsSeeking && !isMenuOpen &&
                System.currentTimeMillis() - lastInteractionMs >= 3000
            ) {
                showControls = false
            }
        }
    }
    val markInteraction: () -> Unit = {
        lastInteractionMs = System.currentTimeMillis()
        showControls = true
    }
    val toggleControls: () -> Unit = {
        if (isMenuOpen) {
            // Menu is open — a tap on the video surface should close
            // it politely rather than collapsing the rest of the
            // chrome. Reset the auto-hide timer too so the controls
            // don't immediately start counting down to fade.
            menuCloseRequest++
            markInteraction()
        } else if (showControls) {
            showControls = false
        } else {
            markInteraction()
        }
    }

    Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
        Box(modifier = Modifier.fillMaxSize().glassSource(outerBackdrop)) {
            androidx.compose.foundation.pager.HorizontalPager(
                state = pagerState,
                modifier = Modifier.fillMaxSize(),
                key = { idx -> items[idx].url }
            ) { page ->
                val item = items[page]
                val isCurrentPage = page == pagerState.currentPage
                if (item.isVideo) {
                    FullscreenVideoViewer(
                        url = item.url,
                        thumbUrl = item.thumbUrl,
                        caption = item.caption,
                        isCurrent = isCurrentPage,
                        showControls = showControls,
                        onMarkInteraction = markInteraction,
                        onToggleControls = toggleControls,
                        onPlayStateChange = { playing ->
                            if (isCurrentPage) currentIsPlaying = playing
                        },
                        onSeekingChange = { seeking ->
                            if (isCurrentPage) currentIsSeeking = seeking
                        },
                        onDismiss = onDismiss
                    )
                } else {
                    // Image pages don't auto-hide; keep `currentIsPlaying` false
                    // when an image is current so the timer never arms.
                    if (isCurrentPage) {
                        LaunchedEffect(page) {
                            currentIsPlaying = false
                            currentIsSeeking = false
                        }
                    }
                    FullscreenImageViewer(
                        url = item.url,
                        caption = item.caption,
                        onDismiss = onDismiss,
                        onSurfaceTap = toggleControls
                    )
                }
            }
        }

        // Chevron back — wrapped in AnimatedVisibility so it fades out with
        // the rest of the chrome when `showControls` is false. Tap-toggle on
        // the video surface revives it.
        androidx.compose.animation.AnimatedVisibility(
            visible = showControls,
            enter = fadeIn(animationSpec = tween(200)),
            exit = fadeOut(animationSpec = tween(200)),
            modifier = Modifier.align(Alignment.TopStart)
        ) {
            Box(
                modifier = Modifier
                    .windowInsetsPadding(
                        WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Start)
                    )
                    .padding(start = 16.dp, top = 12.dp)
                    .size(44.dp)
                    .glass(outerBackdrop, rememberGlassState(outerBackdrop))
                    .clip(CircleShape)
                    .clickable(onClick = onDismiss),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    AppIcons.ArrowBackIosNew,
                    contentDescription = "Close",
                    tint = Color.White,
                    modifier = Modifier.size(18.dp)
                )
            }
        }

        // More-menu — present on BOTH video and image pages, anchored
        // to the top-right via safe-area insets so it sits next to the
        // chevron at the same height. The option list adapts to the
        // currently-paged item's media type: videos get Save / Share /
        // Copy URL aimed at the video file; images get the same trio
        // aimed at the image file. Hidden in lockstep with the chevron
        // when `showControls` collapses.
        val currentItem = items.getOrNull(pagerState.currentPage)
        val ctx = androidx.compose.ui.platform.LocalContext.current
        val coroutineScope = rememberCoroutineScope()
        androidx.compose.animation.AnimatedVisibility(
            visible = showControls && currentItem != null,
            enter = fadeIn(animationSpec = tween(200)),
            exit = fadeOut(animationSpec = tween(200)),
            modifier = Modifier.align(Alignment.TopEnd)
        ) {
            val item = currentItem
            if (item != null) {
                Box(
                    modifier = Modifier
                        .windowInsetsPadding(
                            WindowInsets.safeDrawing.only(
                                WindowInsetsSides.Top + WindowInsetsSides.End
                            )
                        )
                        .padding(end = 16.dp, top = 12.dp),
                    contentAlignment = Alignment.TopEnd
                ) {
                    val isVid = item.isVideo
                    val saveLabel = if (isVid) "Save Video" else "Save Image"
                    val shareLabel = if (isVid) "Share Video" else "Share Image"
                    val shareChooserTitle = if (isVid) "Share video" else "Share image"
                    val savedToast = if (isVid) "Saved to Movies" else "Saved to Photos"
                    val saveFailedToast =
                        if (isVid) "Failed to save video" else "Failed to save image"
                    AppDropdown(
                        backdrop = outerBackdrop,
                        onOpenStateChange = { open ->
                            isMenuOpen = open
                            // Opening the menu counts as user
                            // interaction — keep the chrome alive
                            // even if the timer was about to fire.
                            if (open) markInteraction()
                        },
                        closeRequest = menuCloseRequest,
                        options = listOf(
                            AppDropdownOption(
                                label = saveLabel,
                                icon = AppIcons.Download
                            ) {
                                coroutineScope.launch {
                                    val ok = if (isVid)
                                        saveVideoToGallery(ctx, item.url)
                                    else
                                        saveImageToGallery(ctx, item.url)
                                    android.widget.Toast.makeText(
                                        ctx,
                                        if (ok) savedToast else saveFailedToast,
                                        android.widget.Toast.LENGTH_SHORT
                                    ).show()
                                }
                            },
                            AppDropdownOption(
                                label = shareLabel,
                                icon = AppIcons.Share
                            ) {
                                val intent = android.content.Intent(
                                    android.content.Intent.ACTION_SEND
                                ).apply {
                                    type = "text/plain"
                                    putExtra(
                                        android.content.Intent.EXTRA_TEXT,
                                        item.url
                                    )
                                }
                                ctx.startActivity(
                                    android.content.Intent.createChooser(intent, shareChooserTitle)
                                )
                            },
                            AppDropdownOption(
                                label = "Copy URL",
                                icon = AppIcons.ContentCopy
                            ) {
                                val cb = ctx.getSystemService(
                                    android.content.Context.CLIPBOARD_SERVICE
                                ) as android.content.ClipboardManager
                                cb.setPrimaryClip(
                                    android.content.ClipData.newPlainText("media url", item.url)
                                )
                                android.widget.Toast.makeText(
                                    ctx,
                                    "URL copied",
                                    android.widget.Toast.LENGTH_SHORT
                                ).show()
                            }
                        )
                    )
                }
            }
        }
    }
}

/**
 * Fullscreen video player overlay with playback controls:
 *  - Center play/pause button (icon swaps with the underlying VideoView state).
 *  - Bottom progress bar (Material3 Slider) with elapsed / total time labels;
 *    the user can scrub by dragging.
 *  - Top-left liquid-glass chevron to exit (replaces the old X).
 *
 * The position is polled on a 150ms loop while the view is alive — short enough to
 * keep the slider thumb tracking smoothly without burning CPU. `isSeeking` parks the
 * polled write while the user drags so the thumb doesn't snap back mid-gesture.
 */
@Composable
fun FullscreenVideoViewer(
    url: String,
    thumbUrl: String?,
    caption: String?,
    onDismiss: () -> Unit,
    isCurrent: Boolean = true,
    // Hoisted control-visibility state — owned by FullscreenMediaViewer so the
    // outer chevron hides in lockstep with the in-page controls. Defaults keep
    // this composable standalone-usable.
    showControls: Boolean = true,
    onMarkInteraction: () -> Unit = {},
    onToggleControls: () -> Unit = {},
    // Per-page play/seek state reported back up so the wrapper's auto-hide
    // timer counts down off the *current* page's playback, not stale neighbours.
    onPlayStateChange: (Boolean) -> Unit = {},
    onSeekingChange: (Boolean) -> Unit = {}
) {

    val videoBackdrop = rememberGlassBackdrop()
    val context = androidx.compose.ui.platform.LocalContext.current
    // Short identifier derived from the URL so debug logs can disambiguate the
    // current page from its preloaded pager neighbours (without exploding the
    // line width). Last 6 chars of the URL's last path segment, sans extension.
    val tag = remember(url) { shortUrlTag(url) }
    // Hand-off into the session-scoped player cache. If this URL has been opened
    // before in this process, `get` returns the already-prepared MediaPlayer with
    // its buffer + position intact; otherwise it spins up a fresh one and stores
    // it for next time. The viewer never re-prepares the player itself.
    val player = remember(url) { VideoPlayerCache.get(context, url) }

    // Seed state from the cached player so an immediate reopen renders at the
    // correct prepared/duration/position without a flicker through "loading".
    var isPrepared by remember(url) { mutableStateOf(player.isPrepared) }
    var isPlaying by remember(url) { mutableStateOf(player.isPlaying) }
    var isEnded by remember(url) { mutableStateOf(player.isCompleted) }
    var currentMs by remember(url) { mutableIntStateOf(player.currentPosition) }
    var durationMs by remember(url) { mutableIntStateOf(player.duration) }
    var videoSize by remember(url) {
        mutableStateOf(
            if (player.videoWidth > 0 && player.videoHeight > 0)
                player.videoWidth to player.videoHeight else null
        )
    }
    var isSeeking by remember { mutableStateOf(false) }

    // Short local aliases for the hoisted callbacks so the in-body call sites
    // (`markInteraction()`, `toggleControls`) read naturally.
    val markInteraction = onMarkInteraction
    val toggleControls = onToggleControls

    // Forward play/seek state to the wrapper so its auto-hide timer can key on it.
    LaunchedEffect(isPlaying, isCurrent) {
        if (isCurrent) onPlayStateChange(isPlaying)
    }
    LaunchedEffect(isSeeking, isCurrent) {
        if (isCurrent) onSeekingChange(isSeeking)
    }
    // When the viewer is first mounted as the current page, report initial state.
    LaunchedEffect(isCurrent) {
        if (isCurrent) {
            onPlayStateChange(isPlaying)
            onSeekingChange(isSeeking)
        }
    }

    // Single polling loop: pulls position / play-state / prepared-ness off the
    // cached player every 100ms. No listeners to wire up & tear down — when the
    // viewer leaves composition this LaunchedEffect cancels cleanly.
    LaunchedEffect(player) {
        val openedAt = System.currentTimeMillis()
        DebugState.log(
            "VideoView",
            "[$tag] open: prepared=${player.isPrepared} pos=${player.currentPosition} dur=${player.duration}"
        )
        var preparedReportedAt = if (player.isPrepared) 0L else -1L
        var playingReportedAt = -1L
        while (true) {
            if (!isPrepared && player.isPrepared) {
                isPrepared = true
                durationMs = player.duration
                if (preparedReportedAt < 0) {
                    preparedReportedAt = System.currentTimeMillis() - openedAt
                    DebugState.log("VideoView", "[$tag] prepared @${preparedReportedAt}ms")
                }
            }
            if (videoSize == null && player.videoWidth > 0 && player.videoHeight > 0) {
                videoSize = player.videoWidth to player.videoHeight
            }
            if (!isSeeking) currentMs = player.currentPosition
            isPlaying = player.isPlaying
            isEnded = player.isCompleted
            if (playingReportedAt < 0 && isPlaying) {
                playingReportedAt = System.currentTimeMillis() - openedAt
                DebugState.log("VideoView", "[$tag] playing @${playingReportedAt}ms (pos=${player.currentPosition})")
            }
            kotlinx.coroutines.delay(100L)
        }
    }

    // Pager play/pause gate. The viewer is now hosted inside a HorizontalPager,
    // so multiple pages can be composed at once (current + neighbours for smooth
    // swipe). Only the page the user is actually on should be playing —
    // neighbours stay paused (and their cached MediaPlayer keeps its frame
    // buffered for instant resume on swipe-back).
    LaunchedEffect(isCurrent, player) {
        // Two independent reasons to open on a still frame instead of playing:
        //  - Battery → "Pause media on low battery" (below 20%, on battery),
        //  - Media Controlling → "Autoplay videos" turned off.
        // Neither blocks playback itself; both just withhold the automatic start.
        if (isCurrent && !BatterySettings.mediaPaused && MediaSettings.autoplayVideos) {
            // Wait briefly for prepare so we don't call start() in Idle state.
            while (!player.isPrepared && !player.hasError) {
                kotlinx.coroutines.delay(40)
            }
            if (!player.hasError) player.play()
        } else {
            player.pause()
        }
    }

    Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
        Box(
            modifier = Modifier.fillMaxSize().glassSource(videoBackdrop),
            contentAlignment = Alignment.Center
        ) {
            val mediaModifier = videoSize?.let { (w, h) ->
                Modifier.fillMaxWidth().aspectRatio(w.toFloat() / h.toFloat())
            } ?: Modifier.fillMaxSize()

            // Thumbnail placeholder layer — first-frame PNG that the message
            // bubble already cached. Always drawn underneath the TextureView so
            // the viewer is never blank: on first open it's visible while the
            // player prepares; on reopen it bridges the moment between
            // composable mount and the TextureView's first frame; once the
            // video draws, the opaque video frames cover the still image.
            if (thumbUrl != null) {
                val thumbRequest = remember(thumbUrl, context) {
                    coil.request.ImageRequest.Builder(context)
                        .data(thumbUrl)
                        .crossfade(false)
                        .memoryCachePolicy(coil.request.CachePolicy.ENABLED)
                        .diskCachePolicy(coil.request.CachePolicy.ENABLED)
                        .build()
                }
                coil.compose.AsyncImage(
                    model = thumbRequest,
                    contentDescription = null,
                    contentScale = androidx.compose.ui.layout.ContentScale.Fit,
                    modifier = mediaModifier
                )
            }

            androidx.compose.ui.viewinterop.AndroidView(
                factory = { ctx ->
                    android.view.TextureView(ctx).apply {
                        // TextureView's background is the parent's; set transparent
                        // explicitly so the thumbnail layer remains visible until
                        // the first video frame is drawn on top.
                        isOpaque = false
                        // SurfaceTexture is detached whenever the TextureView leaves
                        // the window — i.e., when the user closes the viewer. We
                        // detach the player from that surface but keep the player
                        // itself alive; the cache holds it for next time.
                        surfaceTextureListener = object : android.view.TextureView.SurfaceTextureListener {
                            override fun onSurfaceTextureAvailable(
                                st: android.graphics.SurfaceTexture, w: Int, h: Int
                            ) {
                                DebugState.log("VideoView", "[$tag] surfaceAvailable ${w}x$h")
                                player.setSurface(android.view.Surface(st))
                                // Play/pause is driven by the LaunchedEffect on
                                // `isCurrent` so non-current pager pages don't
                                // auto-start when their surface attaches.
                                DebugState.log("VideoView", "[$tag] surface attached: isPlaying=${player.isPlaying} pos=${player.currentPosition}")
                            }
                            override fun onSurfaceTextureSizeChanged(
                                st: android.graphics.SurfaceTexture, w: Int, h: Int
                            ) {}
                            override fun onSurfaceTextureDestroyed(
                                st: android.graphics.SurfaceTexture
                            ): Boolean {
                                DebugState.log("VideoView", "[$tag] surfaceDestroyed pos=${player.currentPosition}")
                                player.pause()
                                player.setSurface(null)
                                return true
                            }
                            override fun onSurfaceTextureUpdated(
                                st: android.graphics.SurfaceTexture
                            ) {}
                        }
                    }
                },
                modifier = mediaModifier
            )
        }

        // Loading state: spinner sits over the thumbnail layer. We no longer
        // dim the screen to black during prepare — the thumbnail is a perfectly
        // good "we have something to show" state, so we just float the loader
        // on top until the live video covers it.
        if (!isPrepared) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center
            ) {
                AppLoader(size = 40.dp)
            }
        }

        // Tap-target overlay. Sits between the video and the controls in the z-
        // order; the controls' own clickables still take priority in their own
        // bounds. A tap on otherwise-empty video surface *toggles* the chrome —
        // shows it when hidden, hides it immediately when already shown — so the
        // user doesn't have to wait the 3s timer out to clear the screen.
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = toggleControls
                )
        )

        // Center play/pause. Translucent disc that reads the live player state so
        // looped playback still flips the icon correctly at the loop boundary.
        // Hidden while loading — there's nothing to play/pause yet. Also hidden
        // when the auto-hide timer expires.
        androidx.compose.animation.AnimatedVisibility(
            visible = isPrepared && showControls,
            enter = fadeIn(animationSpec = tween(200)),
            exit = fadeOut(animationSpec = tween(200)),
            modifier = Modifier.align(Alignment.Center)
        ) {
            Box(
                modifier = Modifier
                    .size(80.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.42f))
                    .clickable {
                        markInteraction()
                        when {
                            isEnded -> {
                                player.restart()
                                isEnded = false
                                isPlaying = true
                            }
                            player.isPlaying -> {
                                player.pause()
                                isPlaying = false
                            }
                            else -> {
                                player.play()
                                isPlaying = true
                            }
                        }
                    },
                contentAlignment = Alignment.Center
            ) {
            // Icon morph: previous glyph scales down to 0 (and fades) while the new
            // glyph scales from 0 up to full size. 125ms each way = 250ms total to
            // match the brief the user asked for. `AnimatedContent` cross-keyed on
            // a tri-state (ended/playing/paused) reruns the transition exactly on the
            // state flip — Replay takes precedence when playback hit the end.
            val centerIconState = when {
                isEnded -> 2
                isPlaying -> 1
                else -> 0
            }
            androidx.compose.animation.AnimatedContent(
                targetState = centerIconState,
                transitionSpec = {
                    (androidx.compose.animation.scaleIn(
                        animationSpec = androidx.compose.animation.core.tween(125),
                        initialScale = 0f
                    ) + androidx.compose.animation.fadeIn(
                        animationSpec = androidx.compose.animation.core.tween(125)
                    )) togetherWith (androidx.compose.animation.scaleOut(
                        animationSpec = androidx.compose.animation.core.tween(125),
                        targetScale = 0f
                    ) + androidx.compose.animation.fadeOut(
                        animationSpec = androidx.compose.animation.core.tween(125)
                    ))
                },
                label = "play-pause-morph"
            ) { state ->
                val (vec, desc) = when (state) {
                    2 -> AppIcons.Replay to "Replay"
                    1 -> AppIcons.Pause to "Pause"
                    else -> AppIcons.PlayArrow to "Play"
                }
                Icon(
                    imageVector = vec,
                    contentDescription = desc,
                    tint = Color.White,
                    modifier = Modifier.size(44.dp)
                )
            }
            }   // ← close the Box content lambda
        }   // ← close the AnimatedVisibility content lambda

        // Chevron back is drawn by the outer FullscreenMediaViewer pager wrapper
        // so it stays in place across swipes between attachments.

        // Bottom dock: optional caption above, then the time labels and the
        // gradient progress bar. Hidden while loading (numbers would be zeros)
        // and while the auto-hide timer is collapsed.
        androidx.compose.animation.AnimatedVisibility(
            visible = isPrepared && showControls,
            enter = fadeIn(animationSpec = tween(200)),
            exit = fadeOut(animationSpec = tween(200)),
            modifier = Modifier.align(Alignment.BottomCenter)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp, vertical = 24.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                if (!caption.isNullOrBlank()) {
                    Text(
                        text = caption,
                        color = Color.White,
                        fontSize = 15.sp,
                        modifier = Modifier.padding(bottom = 8.dp)
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(formatPlaybackTime(currentMs), color = Color.White, fontSize = 12.sp)
                    Text(formatPlaybackTime(durationMs), color = Color.White.copy(alpha = 0.85f), fontSize = 12.sp)
                }
                // Smooth the polled position between 100ms ticks so the thumb
                // glides instead of stepping. While the user is scrubbing we snap
                // to whatever they're dragging towards — animating that would
                // fight finger input.
                val smoothedMs by androidx.compose.animation.core.animateFloatAsState(
                    targetValue = currentMs.toFloat()
                        .coerceIn(0f, durationMs.coerceAtLeast(1).toFloat()),
                    animationSpec = if (isSeeking)
                        androidx.compose.animation.core.snap()
                    else
                        androidx.compose.animation.core.tween(
                            durationMillis = 100,
                            easing = androidx.compose.animation.core.LinearEasing
                        ),
                    label = "slider-smooth"
                )
                GradientSlider(
                    value = smoothedMs,
                    valueRange = 0f..(durationMs.coerceAtLeast(1).toFloat()),
                    onValueChange = {
                        markInteraction()
                        isSeeking = true
                        currentMs = it.toInt()
                    },
                    onValueChangeFinished = {
                        player.seekTo(currentMs)
                        isSeeking = false
                        markInteraction()
                    }
                )
            }
        }
    }
}

fun formatPlaybackTime(ms: Int): String {
    val total = (ms / 1000).coerceAtLeast(0)
    val m = total / 60
    val s = total % 60
    return "%d:%02d".format(m, s)
}

/**
 * Video-player progress bar drawn from scratch. The track has a blue→purple
 * horizontal gradient that fills left→right as the value advances; the thumb
 * is a white circle that animates from 14dp to 20dp while the user is holding
 * or scrubbing it. Tap-to-seek and drag-to-scrub are both wired up.
 */
@Composable
fun GradientSlider(
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit,
    onValueChangeFinished: () -> Unit,
    modifier: Modifier = Modifier
) {
    val density = LocalDensity.current
    val thumbIdleDp = 18.dp
    val thumbActiveDp = 26.dp
    var isDragging by remember { mutableStateOf(false) }
    val thumbSize by androidx.compose.animation.core.animateDpAsState(
        targetValue = if (isDragging) thumbActiveDp else thumbIdleDp,
        animationSpec = tween(durationMillis = 140),
        label = "thumb-scale"
    )
    val maxThumbPx = with(density) { thumbActiveDp.toPx() }
    var widthPx by remember { mutableFloatStateOf(0f) }

    // Map a touch-x to the slider's value range, accounting for the inset that
    // keeps the thumb fully visible at the ends.
    fun positionToValue(x: Float): Float {
        val effectiveWidth = (widthPx - maxThumbPx).coerceAtLeast(1f)
        val clamped = (x - maxThumbPx / 2f).coerceIn(0f, effectiveWidth)
        val frac = clamped / effectiveWidth
        return valueRange.start + frac * (valueRange.endInclusive - valueRange.start)
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(36.dp)
            .onSizeChanged { widthPx = it.width.toFloat() }
            .pointerInput(valueRange) {
                detectTapGestures(
                    onPress = { offset ->
                        isDragging = true
                        onValueChange(positionToValue(offset.x))
                        val released = tryAwaitRelease()
                        isDragging = false
                        if (released) onValueChangeFinished()
                    }
                )
            }
            .pointerInput(valueRange) {
                detectDragGestures(
                    onDragStart = { offset ->
                        isDragging = true
                        onValueChange(positionToValue(offset.x))
                    },
                    onDragEnd = {
                        isDragging = false
                        onValueChangeFinished()
                    },
                    onDragCancel = {
                        isDragging = false
                        onValueChangeFinished()
                    }
                ) { change, _ ->
                    change.consume()
                    onValueChange(positionToValue(change.position.x))
                }
            }
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val trackY = this.size.height / 2f
            val trackHeight = 6.dp.toPx()
            val trackStartX = maxThumbPx / 2f
            val trackEndX = this.size.width - maxThumbPx / 2f
            val trackWidth = (trackEndX - trackStartX).coerceAtLeast(0f)
            val fraction = ((value - valueRange.start) /
                (valueRange.endInclusive - valueRange.start))
                .coerceIn(0f, 1f)
            val filledEndX = trackStartX + trackWidth * fraction

            // Unfilled remainder.
            drawRoundRect(
                color = Color.White.copy(alpha = 0.22f),
                topLeft = Offset(trackStartX, trackY - trackHeight / 2f),
                size = androidx.compose.ui.geometry.Size(trackWidth, trackHeight),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(trackHeight / 2f, trackHeight / 2f)
            )

            // Filled portion drawn over a brush whose extents span the full
            // track so the gradient itself doesn't stretch/compress as the
            // user scrubs — what reveals is more *of* the gradient.
            val gradient = Brush.horizontalGradient(
                colors = listOf(AppTheme.accent, Color(0xFFAF52DE)),
                startX = trackStartX,
                endX = trackEndX
            )
            drawRoundRect(
                brush = gradient,
                topLeft = Offset(trackStartX, trackY - trackHeight / 2f),
                size = androidx.compose.ui.geometry.Size(
                    (filledEndX - trackStartX).coerceAtLeast(0f),
                    trackHeight
                ),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(trackHeight / 2f, trackHeight / 2f)
            )

            // White thumb. `thumbSize` animates 14↔20 so holding/scrubbing
            // makes it visibly larger without snapping.
            drawCircle(
                color = Color.White,
                radius = thumbSize.toPx() / 2f,
                center = Offset(filledEndX, trackY)
            )
        }
    }
}

/**
 * Short debug-log tag derived from a media URL — the last 6 characters of the
 * URL's final path segment, with any extension stripped. Lets concurrent pager
 * pages be told apart in the `SEND TO FILE` dumps without bloating each line
 * with the full URL.
 */
fun shortUrlTag(url: String): String {
    val noQuery = url.substringBefore('?')
    val seg = noQuery.substringAfterLast('/')
    val withoutExt = seg.substringBeforeLast('.', seg)
    return withoutExt.takeLast(6).ifBlank { "?" }
}

/**
 * Call-history card — "Canceled Call" / "Missed video call" / "Video call
 * ended (3:12)". The same server-written record is read by both
 * participants but means something different to each, so direction (↗/↙)
 * and wording are derived per-viewer by comparing [CallEvent.caller]
 * against the signed-in username rather than baked in at write time.
 */
@Composable
fun CallLogBubble(msg: ChatMessage, info: CallEvent, currentUser: String) {
    // True when THIS viewer placed the call.
    val outbound = info.caller.isNotBlank() &&
        info.caller.equals(currentUser, ignoreCase = true)
    val kindLabel = if (info.isVideo) "video" else "voice"
    val title = when (info.outcome) {
        CallEvent.Outcome.NO_ANSWER -> if (outbound) "Canceled Call" else "Missed ${kindLabel} call"
        CallEvent.Outcome.DECLINED -> if (outbound) "Call Declined" else "Declined Call"
        CallEvent.Outcome.ENDED -> "${kindLabel.replaceFirstChar { it.uppercase() }} call ended"
    }
    val isNegative = (info.outcome == CallEvent.Outcome.NO_ANSWER && !outbound) ||
        (info.outcome == CallEvent.Outcome.DECLINED && outbound)
    val durationLabel = if (info.outcome == CallEvent.Outcome.ENDED && info.durationSec > 0) {
        val m = info.durationSec / 60
        val s = info.durationSec % 60
        " (%d:%02d)".format(m, s)
    } else ""

    Box(
        modifier = Modifier
            .widthIn(max = 260.dp)
            .clip(RoundedCornerShape(20.dp))
            // Was a hardcoded copy of the old violet bubble gradient, so it
            // stayed purple no matter what the accent was — and would now be
            // the only purple left in a chat of flat accent bubbles.
            .background(AppTheme.accent)
            .padding(horizontal = 16.dp, vertical = 14.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Column(modifier = Modifier.weight(1f, fill = false)) {
                Text(
                    title + durationLabel,
                    color = if (isNegative) Color(0xFFFFC2C2) else Color.White,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold
                )
                Spacer(Modifier.height(4.dp))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    Icon(
                        if (outbound) AppIcons.NorthEast else AppIcons.SouthWest,
                        contentDescription = null,
                        tint = Color.White.copy(alpha = 0.85f),
                        modifier = Modifier.size(13.dp)
                    )
                    Text(
                        serviceTimeLabel(msg.timestamp),
                        color = Color.White.copy(alpha = 0.85f),
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
            }
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.22f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    if (info.isVideo) AppIcons.Videocam else AppIcons.Phone,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(19.dp)
                )
            }
        }
    }
}

// Old static TypingBubble removed — ChatTypingBubble in TypingIndicator.kt
// renders the new animated dots + floating-circle-tail form, with the
// typing → message morph wired through ChatTypingState.

/** "8:23 PM" from an ISO timestamp; "" if unparseable. */
fun serviceTimeLabel(iso: String): String = runCatching {
    val fmt = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", java.util.Locale.US)
        .apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }
    val ms = fmt.parse(iso)?.time ?: return ""
    java.text.SimpleDateFormat("h:mm a", java.util.Locale.US).format(java.util.Date(ms))
}.getOrDefault("")

/**
 * Telegram-style centered service message: a small time pill on top, then a
 * rounded text pill below (e.g. "8:23 PM" / "Channel was created"). Used for
 * channel events and inactivity time gaps.
 */
@Composable
fun ServicePill(time: String, text: String) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        if (time.isNotBlank()) {
            Text(
                time,
                color = AppTheme.textPrimary.copy(0.5f),
                fontSize = 11.sp, fontWeight = FontWeight.SemiBold, fontFamily = SFFontFamily
            )
            Spacer(Modifier.height(4.dp))
        }
        if (text.isNotBlank()) {
            Text(
                text,
                color = AppTheme.textPrimary.copy(0.7f),
                fontSize = 12.sp, fontWeight = FontWeight.Medium, fontFamily = SFFontFamily,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                modifier = Modifier
                    .clip(RoundedCornerShape(percent = 50))
                    .background(AppTheme.textPrimary.copy(0.08f))
                    .padding(horizontal = 14.dp, vertical = 5.dp)
            )
        }
    }
}

/**
 * A shared playlist: one bubble listing the whole thing, rather than a stack
 * of file attachments. Names only — sharing a playlist says what someone is
 * listening to, it doesn't ship the audio.
 */
@Composable
fun PlaylistMessageBubble(info: PlaylistShare.Info, isFromMe: Boolean) {
    val bubbleColor = if (isFromMe) AppTheme.accent else AppTheme.incomingBubble
    val fg = if (isFromMe) Color.White else AppTheme.textOnLightBubble
    Column(
        modifier = Modifier
            .widthIn(max = 280.dp)
            .clip(RoundedCornerShape(20.dp))
            .background(bubbleColor)
            .padding(14.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier.size(38.dp).clip(RoundedCornerShape(10.dp))
                    .background(fg.copy(alpha = 0.18f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(AppIcons.Playlist, null, tint = fg, modifier = Modifier.size(20.dp))
            }
            Spacer(Modifier.width(11.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    info.owner.ifBlank { "Playlist" },
                    fontSize = 15.sp, fontWeight = FontWeight.Bold,
                    color = fg, fontFamily = SFFontFamily, maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                )
                Text(
                    "Playlist · ${info.tracks.size} song${if (info.tracks.size == 1) "" else "s"}",
                    fontSize = 12.sp, color = fg.copy(alpha = 0.7f), fontFamily = SFFontFamily
                )
            }
        }
        if (info.tracks.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            // Caps the list so a 200-track playlist can't produce a bubble
            // taller than the screen; the count above still tells the truth.
            info.tracks.take(6).forEachIndexed { i, t ->
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "${i + 1}",
                        fontSize = 12.sp, color = fg.copy(alpha = 0.5f),
                        fontFamily = SFFontFamily, modifier = Modifier.width(18.dp)
                    )
                    Text(
                        t.title,
                        fontSize = 13.5.sp, fontWeight = FontWeight.Medium, color = fg,
                        fontFamily = SFFontFamily, maxLines = 1,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        t.artist,
                        fontSize = 12.sp, color = fg.copy(alpha = 0.6f),
                        fontFamily = SFFontFamily, maxLines = 1,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                    )
                }
            }
            if (info.tracks.size > 6) {
                Spacer(Modifier.height(4.dp))
                Text(
                    "+${info.tracks.size - 6} more",
                    fontSize = 12.sp, color = fg.copy(alpha = 0.6f), fontFamily = SFFontFamily
                )
            }
        }
    }
}

/**
 * "Alline Chat / End-to-end encrypted [lock]" provenance card that lives at
 * the very oldest position of the message list. Rendered as a single softly-
 * tinted pill so it reads as background chrome — barely visible, never
 * competing with actual bubbles for attention. Both lines share the pill;
 * "Alline Chat" stays thin (Normal weight) so the eye flows straight to the
 * "encrypted" affordance.
 */
@Composable
fun E2EBanner() {
    // Outer Box anchors the pill horizontally. Negative top offset lifts the
    // banner up against the chat header so it sits as high as it can without
    // colliding with the header chrome, then bottom padding restores a small
    // breathing gap before the first message bubble.
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .offset(y = (-12).dp)
            .padding(top = 0.dp, bottom = 10.dp),
        contentAlignment = Alignment.Center
    ) {
        val muted = Color.Black.copy(alpha = 0.45f)
        Column(
            modifier = Modifier
                .clip(RoundedCornerShape(14.dp))
                // Solid iOS-style light grey — opaque, not a tint over the
                // chat background, so the pill is unmistakably an object.
                .background(Color(0xFFE5E5EA))
                .padding(horizontal = 14.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = "Alline Chat",
                color = muted,
                fontSize = 12.sp,
                fontFamily = SFFontFamily,
                fontWeight = FontWeight.Normal,
                textAlign = TextAlign.Center,
                style = TextStyle(platformStyle = PlatformTextStyle(emojiSupportMatch = EmojiSupportMatch.None))
            )
            Spacer(Modifier.height(2.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "End-to-end encrypted",
                    color = muted,
                    fontSize = 11.sp,
                    fontFamily = SFFontFamily,
                    fontWeight = FontWeight.Normal,
                    style = TextStyle(platformStyle = PlatformTextStyle(emojiSupportMatch = EmojiSupportMatch.None))
                )
                Spacer(Modifier.width(4.dp))
                Icon(
                    AppIcons.Lock,
                    contentDescription = null,
                    tint = muted,
                    modifier = Modifier.size(11.dp)
                )
            }
        }
    }
}

/**
 * Full-screen sheet that lets the user fan one chat message out into any
 * number of their existing notes. Triggered from the message context
 * menu's "Save to Notes" action.
 *
 * Layout: slides up from the bottom, stops just under the status bar so
 * a sliver of the chat is still visible behind the rounded top corners.
 * Header has an X (left, dismiss) and a narrow checkmark (right, blue,
 * confirm) — both liquid-glass surfaces matching the chat header pills.
 * Body is a scrollable list of note cards with a checkbox each, plus a
 * "Create new note" option pinned at the top.
 *
 * On confirm: appends [messageText] to every selected existing note's
 * body and saves; if "Create new note" was ticked, spawns a fresh draft
 * with [messageText] as the body. Selection state is local — the user
 * can cancel out with the X and nothing changes.
 */
@Composable
private fun SendToNotesSheet(
    messageText: String,
    userId: String,
    masterBackdrop: GlassBackdrop,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    // Snapshot of existing notes at sheet-open time. Newest first.
    val notes = remember(userId) {
        NotesStore.list(context, userId).sortedByDescending { it.updatedAt }
    }
    var selectedIds by remember { mutableStateOf(setOf<String>()) }
    var createNew by remember { mutableStateOf(false) }
    var working by remember { mutableStateOf(false) }
    // Editable body — the user can tweak the text before it lands in any
    // of the target notes. Edit button on the message preview toggles
    // [editing], which swaps the read-only preview for a BasicTextField.
    var bodyText by remember { mutableStateOf(RichText.plain(messageText)) }
    var editing by remember { mutableStateOf(false) }
    val canConfirm = (selectedIds.isNotEmpty() || createNew) && !working

    // ─── Sheet position animation ─────────────────────────────────────
    // Single Animatable drives both the open slide-in AND every close
    // path (X click, swipe-down past threshold, scrim tap, confirm
    // success). 0 = at rest position; offScreenPx = fully slid off
    // bottom. The previous AnimatedVisibility wrapper fought this state
    // and caused the X-button dismiss to look instant. Now everything
    // funnels through `closeSheet()`, which animates this value out
    // over 0.25s and only then calls onDismiss.
    val offScreenPx = with(density) { 1100.dp.toPx() }
    val dragOffsetPx = remember { androidx.compose.animation.core.Animatable(offScreenPx) }
    val dismissThresholdPx = with(density) { 120.dp.toPx() }

    LaunchedEffect(Unit) {
        // Slide the sheet up from off-screen on first mount.
        dragOffsetPx.animateTo(0f, tween(280, easing = FastOutSlowInEasing))
    }

    val closeSheet: () -> Unit = closeSheet@{
        if (working) return@closeSheet
        scope.launch {
            dragOffsetPx.animateTo(offScreenPx, tween(250, easing = FastOutSlowInEasing))
            onDismiss()
        }
    }

    // Route hardware back through closeSheet so the press animates the
    // slide-out instead of yanking the composable out of the tree.
    // While "working" (saving) we lock the back press too — finishing
    // mid-save would split the persistence.
    androidx.activity.compose.BackHandler(enabled = !working) {
        closeSheet()
    }

    // Scrim alpha tracks how far off-screen we are — taps scrim to dim
    // back as the sheet slides away. Reads dragOffsetPx.value inside a
    // composable scope so this auto-recomposes on every animation tick.
    val scrimAlpha = ((1f - dragOffsetPx.value / offScreenPx) * 0.40f)
        .coerceIn(0f, 0.40f)

    // System inset values for the LazyColumn's bottom contentPadding so
    // list items can scroll above the gesture pill / nav bar.
    val navBottom = WindowInsets.navigationBars
        .asPaddingValues().calculateBottomPadding()

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = scrimAlpha))
            .clickable(
                interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                indication = null,
                enabled = !working,
                onClick = closeSheet
            )
    ) {
        // Sheet card. windowInsetsPadding handles BOTH the status bar
        // inset AND the display cutout (notches/punch-holes) — same
        // approach NotesChatScreen uses. The 14.dp top gap keeps the
        // rounded corners visible against the dim scrim.
        Column(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(
                    WindowInsets.systemBars.union(WindowInsets.displayCutout)
                )
                .padding(top = 14.dp)
                .offset { IntOffset(0, dragOffsetPx.value.roundToInt()) }
                .clip(RoundedCornerShape(topStart = 36.dp, topEnd = 36.dp))
                .background(Color(0xFFF7F9FF))
                .clickable(
                    interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                    indication = null,
                    onClick = {}
                )
        ) {
            // === Header row ===
            // Drag handle is the whole header. List inside scrolls
            // independently. X (close) — Notes avatar + title + App
            // badge — narrow check (confirm).
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .pointerInput(Unit) {
                        detectVerticalDragGestures(
                            onDragEnd = {
                                scope.launch {
                                    if (dragOffsetPx.value > dismissThresholdPx) {
                                        // Past threshold — same 0.25s
                                        // exit as the X button.
                                        dragOffsetPx.animateTo(
                                            offScreenPx,
                                            tween(250, easing = FastOutSlowInEasing)
                                        )
                                        onDismiss()
                                    } else {
                                        dragOffsetPx.animateTo(
                                            0f,
                                            androidx.compose.animation.core.spring(
                                                dampingRatio = androidx.compose.animation.core.Spring.DampingRatioMediumBouncy,
                                                stiffness = androidx.compose.animation.core.Spring.StiffnessMediumLow
                                            )
                                        )
                                    }
                                }
                            },
                            onDragCancel = {
                                scope.launch {
                                    dragOffsetPx.animateTo(0f, tween(180))
                                }
                            },
                            onVerticalDrag = { _, dy ->
                                scope.launch {
                                    dragOffsetPx.snapTo(
                                        (dragOffsetPx.value + dy).coerceAtLeast(0f)
                                    )
                                }
                            }
                        )
                    }
                    .padding(start = 12.dp, end = 12.dp, top = 12.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                GlassIconButton(
                    onClick = closeSheet,
                    backdrop = masterBackdrop,
                    icon = AppIcons.Close,
                    contentDescription = null,
                    size = 44.dp,
                    iconSize = 22.dp
                )
                Spacer(Modifier.width(10.dp))
                // Title chunk: blue notepad avatar + "Notes" + App badge
                // (identical to the inbox row in HomeScreen so the user
                // recognises this as the same destination).
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    NotesAvatar(modifier = Modifier.size(36.dp))
                    Spacer(Modifier.width(10.dp))
                    Text(
                        "Notes",
                        color = Color(0xFF1C1C1E),
                        fontSize = 17.sp,
                        fontFamily = SFFontFamily,
                        fontWeight = FontWeight.ExtraBold,
                        style = TextStyle(platformStyle = PlatformTextStyle(emojiSupportMatch = EmojiSupportMatch.None))
                    )
                    Spacer(Modifier.width(6.dp))
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(percent = 50))
                            .background(Color(0xFFE5E5EA))
                            .padding(start = 8.dp, end = 3.dp, top = 2.dp, bottom = 2.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "App",
                            color = Color(0xFF1C1C1E),
                            fontSize = 11.sp,
                            fontFamily = SFFontFamily,
                            fontWeight = FontWeight.ExtraBold
                        )
                        Spacer(Modifier.width(3.dp))
                        Icon(
                            AppIcons.Verified,
                            contentDescription = null,
                            tint = AppTheme.accent,
                            modifier = Modifier.size(15.dp)
                        )
                    }
                }
                GlassIconButton(
                    onClick = onConfirm@{
                        if (!canConfirm) return@onConfirm
                        working = true
                        scope.launch {
                            for (n in notes) {
                                if (n.id !in selectedIds) continue
                                val newBody = if (n.body.isBlank()) bodyText
                                else n.body.trimEnd() + "\n\n" + bodyText
                                NotesStore.save(context, userId, n.copy(body = newBody))
                            }
                            if (createNew) {
                                val draft = NotesStore.newDraft().copy(body = bodyText)
                                NotesStore.save(context, userId, draft)
                            }
                            android.widget.Toast.makeText(
                                context,
                                "Saved to Notes",
                                android.widget.Toast.LENGTH_SHORT
                            ).show()
                            // Play the exit animation BEFORE removing
                            // ourselves from composition so the success
                            // tap feels continuous with the swipe-out.
                            dragOffsetPx.animateTo(
                                offScreenPx,
                                tween(250, easing = FastOutSlowInEasing)
                            )
                            onDismiss()
                        }
                    },
                    backdrop = masterBackdrop,
                    icon = ImageVector.vectorResource(R.drawable.ic_check_narrow),
                    contentDescription = null,
                    style = if (canConfirm) GlassStyles.tinted(AppTheme.accent) else GlassStyles.Regular,
                    size = 44.dp,
                    iconSize = 28.dp
                )
            }

            // === Source message preview ===
            // Read-only by default with an Edit pill on the right; tap
            // Edit to swap into a BasicTextField so the user can tweak
            // the text before it lands in their notes. Tap the check
            // (which replaces the pencil while editing) to commit.
            Row(
                modifier = Modifier
                    .padding(horizontal = 16.dp, vertical = 8.dp)
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(24.dp))
                    .background(Color.White)
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.Top
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        "Message",
                        color = Color.Black.copy(alpha = 0.5f),
                        fontSize = 11.sp,
                        fontFamily = SFFontFamily,
                        fontWeight = FontWeight.ExtraBold
                    )
                    Spacer(Modifier.height(4.dp))
                    if (editing) {
                        androidx.compose.foundation.text.BasicTextField(
                            value = bodyText,
                            onValueChange = { bodyText = it },
                            textStyle = TextStyle(
                                color = Color(0xFF1C1C1E),
                                fontSize = 14.sp,
                                fontFamily = SFFontFamily
                            ),
                            modifier = Modifier.fillMaxWidth()
                        )
                    } else {
                        Text(
                            MessageDisplay.preview(bodyText),
                            color = Color(0xFF1C1C1E),
                            fontSize = 14.sp,
                            fontFamily = SFFontFamily,
                            maxLines = 4,
                            overflow = TextOverflow.Ellipsis,
                            style = TextStyle(platformStyle = PlatformTextStyle(emojiSupportMatch = EmojiSupportMatch.None))
                        )
                    }
                }
                Spacer(Modifier.width(10.dp))
                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .clip(CircleShape)
                        .background(
                            if (editing) AppTheme.accent else Color(0xFFEDEDF2)
                        )
                        .clickable { editing = !editing },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        if (editing) AppIcons.Check else AppIcons.Edit,
                        contentDescription = if (editing) "Done" else "Edit message",
                        tint = if (editing) Color.White else AppTheme.accent,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }

            // === Note list ===
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    start = 16.dp,
                    end = 16.dp,
                    top = 4.dp,
                    // Stack our visual breathing room on top of the
                    // navigation-bar inset so the last note doesn't sit
                    // under the gesture pill.
                    bottom = 24.dp + navBottom
                ),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                // "Create new note" pinned at the top — the most likely
                // destination if the user hasn't taken notes yet.
                item(key = "create-new") {
                    NoteSelectableCard(
                        checked = createNew,
                        onToggle = { createNew = !createNew },
                        title = "Create new note",
                        subtitle = "Drops the message into a fresh note",
                        isCreate = true
                    )
                }
                if (notes.isNotEmpty()) {
                    item(key = "existing-header") {
                        Text(
                            "Existing notes",
                            color = Color.Black.copy(alpha = 0.5f),
                            fontSize = 12.sp,
                            fontFamily = SFFontFamily,
                            fontWeight = FontWeight.ExtraBold,
                            modifier = Modifier.padding(top = 12.dp, start = 4.dp, bottom = 2.dp)
                        )
                    }
                }
                items(notes, key = { it.id }) { note ->
                    val isSelected = note.id in selectedIds
                    NoteSelectableCard(
                        checked = isSelected,
                        onToggle = {
                            selectedIds = if (isSelected) selectedIds - note.id
                            else selectedIds + note.id
                        },
                        title = note.title.ifBlank { stringResource(R.string.notes_untitled) },
                        subtitle = note.body.lineSequence().firstOrNull()
                            .orEmpty().take(80).ifBlank { "Empty note" },
                        isCreate = false
                    )
                }
            }
        }
    }
}

/**
 * Selectable card row used by [SendToNotesSheet] — left-aligned circular
 * checkbox + two lines of text (title / subtitle). Whole card is
 * tappable, the checkbox is purely visual feedback.
 */
@Composable
private fun NoteSelectableCard(
    checked: Boolean,
    onToggle: () -> Unit,
    title: String,
    subtitle: String,
    isCreate: Boolean
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            // As round as possible while still being a row, not a
            // capsule — 28.dp on a ~64dp-tall row reads as "very
            // rounded" without losing the horizontal text alignment.
            .clip(RoundedCornerShape(28.dp))
            .background(Color.White)
            .clickable(onClick = onToggle)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Checkbox circle — blue when checked, neutral outline when not.
        Box(
            modifier = Modifier
                .size(22.dp)
                .clip(CircleShape)
                .background(
                    if (checked) AppTheme.accent
                    else Color.Black.copy(alpha = 0.06f)
                ),
            contentAlignment = Alignment.Center
        ) {
            if (checked) {
                Icon(
                    AppIcons.Check,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(14.dp)
                )
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                title,
                color = if (isCreate) AppTheme.accent else Color(0xFF1C1C1E),
                fontSize = 15.sp,
                fontFamily = SFFontFamily,
                fontWeight = FontWeight.ExtraBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = TextStyle(platformStyle = PlatformTextStyle(emojiSupportMatch = EmojiSupportMatch.None))
            )
            Spacer(Modifier.height(2.dp))
            Text(
                subtitle,
                color = Color.Black.copy(alpha = 0.5f),
                fontSize = 12.sp,
                fontFamily = SFFontFamily,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
/** Text colours offered in the Richer text field. */
private val RichColors = listOf(0xFF3B30, 0xFF9500, 0xFFCC00, 0x34C759, 0x00C7BE, 0x007AFF, 0xAF52DE, 0xFF2D55)

/** The Richer text field's top row. Whatever is switched on sits in a solid accent box. */
@Composable
private fun RichToolbar(
    modifier: Modifier = Modifier,
    current: RichText.Style,
    colorsOpen: Boolean,
    onBold: () -> Unit,
    onItalic: () -> Unit,
    onUnderline: () -> Unit,
    onStrike: () -> Unit,
    onColors: () -> Unit,
    onColor: (Int?) -> Unit
) {
    Column(modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 6.dp, end = 6.dp, top = 3.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            RichToolButton(current.bold, "Bold", onBold) { tint ->
                Text("B", color = tint, fontSize = 14.sp, fontWeight = FontWeight.Bold)
            }
            RichToolButton(current.italic, "Italic", onItalic) { tint ->
                Text(
                    "I", color = tint, fontSize = 14.sp,
                    fontStyle = androidx.compose.ui.text.font.FontStyle.Italic
                )
            }
            RichToolButton(current.underline, "Underline", onUnderline) { tint ->
                Text(
                    "U", color = tint, fontSize = 14.sp,
                    textDecoration = androidx.compose.ui.text.style.TextDecoration.Underline
                )
            }
            RichToolButton(current.strike, "Strikethrough", onStrike) { tint ->
                Text(
                    "S", color = tint, fontSize = 14.sp,
                    textDecoration = androidx.compose.ui.text.style.TextDecoration.LineThrough
                )
            }
            RichToolButton(colorsOpen || current.color != null, "Text color", onColors) { tint ->
                Box(
                    Modifier
                        .size(17.dp)
                        .clip(CircleShape)
                        .background(current.color?.let { Color(0xFF000000.toInt() or it) } ?: tint)
                        .border(1.5.dp, tint, CircleShape)
                )
            }
        }
        AnimatedVisibility(
            visible = colorsOpen,
            enter = fadeIn() + expandVertically(),
            exit = fadeOut() + shrinkVertically()
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    Modifier
                        .weight(1f)
                        .height(46.dp)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClickLabel = "Default color"
                        ) { onColor(null) },
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        Modifier.size(28.dp).clip(CircleShape).background(AppTheme.textPrimary.copy(0.08f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(AppIcons.Close, contentDescription = "Default color", tint = AppTheme.textPrimary, modifier = Modifier.size(13.dp))
                    }
                }
                RichColors.forEach { c ->
                    Box(
                        Modifier
                            .weight(1f)
                            .height(46.dp)
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClickLabel = "Text color"
                            ) { onColor(c) },
                        contentAlignment = Alignment.Center
                    ) {
                        Box(
                            Modifier
                                .size(28.dp)
                                .clip(CircleShape)
                                .then(if (current.color == c) Modifier.border(2.dp, AppTheme.accent, CircleShape) else Modifier),
                            contentAlignment = Alignment.Center
                        ) {
                            Box(Modifier.size(20.dp).clip(CircleShape).background(Color(0xFF000000.toInt() or c)))
                        }
                    }
                }
            }
        }
        Box(Modifier.fillMaxWidth().padding(horizontal = 14.dp).height(0.5.dp).background(AppTheme.textPrimary.copy(0.1f)))
    }
}

@Composable
private fun RichToolButton(on: Boolean, label: String, onClick: () -> Unit, content: @Composable (Color) -> Unit) {
    // Drawn at 30, tapped across the whole cell: compact, and still easy to hit.
    Box(
        modifier = Modifier
            .size(width = 46.dp, height = 40.dp)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClickLabel = label,
                onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .size(30.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(if (on) AppTheme.accent else Color.Transparent),
            contentAlignment = Alignment.Center
        ) { content(if (on) Color.White else AppTheme.textPrimary) }
    }
}

/**
 * Offline mode's strip inside the input bar: the three ways a message can go
 * phone-to-phone, the link's state in plain words, and a way out.
 */
@Composable
private fun OfflineWaysRow(
    session: com.alline.chat.nearby.OfflineSession,
    peerName: String,
    onPick: (com.alline.chat.nearby.OfflineWay) -> Unit
) {
    val state = session.state
    Column(Modifier.fillMaxWidth().padding(start = 12.dp, end = 8.dp, top = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                com.alline.chat.nearby.OfflineWay.entries.forEach { w ->
                    val on = session.way == w && session.running
                    Box(
                        Modifier
                            .height(30.dp)
                            .clip(RoundedCornerShape(15.dp))
                            .background(if (on) Color(0xFF5856D6) else AppTheme.textPrimary.copy(0.07f))
                            .clickable { onPick(w) }
                            .padding(horizontal = 11.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            w.label, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, fontFamily = SFFontFamily,
                            color = if (on) Color.White else AppTheme.textPrimary.copy(0.7f),
                            maxLines = 1, softWrap = false
                        )
                    }
                }
            }
        }
        val (dot, label) = when (state) {
            is com.alline.chat.nearby.OfflineLinkState.Connected ->
                Color(0xFF34C759) to ("Connected to $peerName" + (state.code?.let { " \u00B7 code $it" } ?: ""))
            com.alline.chat.nearby.OfflineLinkState.Connecting -> Color(0xFFFF9F0A) to "Found $peerName, connecting\u2026"
            com.alline.chat.nearby.OfflineLinkState.Searching -> Color(0xFF5856D6) to "Looking for $peerName nearby\u2026"
            is com.alline.chat.nearby.OfflineLinkState.Error -> Color(0xFFFF3B30) to state.message
            com.alline.chat.nearby.OfflineLinkState.Off -> AppTheme.textPrimary.copy(0.3f) to "Pick a way to reach $peerName"
        }
        Row(Modifier.padding(top = 6.dp, start = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(7.dp).clip(CircleShape).background(dot))
            Spacer(Modifier.width(7.dp))
            Text(label, fontSize = 12.sp, color = AppTheme.textPrimary.copy(0.6f), fontFamily = SFFontFamily, maxLines = 1)
        }
    }
}

/** Offline mode for one chat: on/off, the session, and the permission prompt. */
class OfflineChatState(
    val session: com.alline.chat.nearby.OfflineSession,
    private val context: android.content.Context
) {
    var mode by mutableStateOf(false)
    internal var pendingWay: com.alline.chat.nearby.OfflineWay? = null
    internal var askPermissions: (Array<String>) -> Unit = {}

    fun start(w: com.alline.chat.nearby.OfflineWay) {
        mode = true
        val missing = session.requiredPermissions(w).filter {
            androidx.core.content.ContextCompat.checkSelfPermission(context, it) != android.content.pm.PackageManager.PERMISSION_GRANTED
        }
        if (missing.isEmpty()) session.start(w)
        else { pendingWay = w; askPermissions(missing.toTypedArray()) }
    }

    fun stop() { mode = false; session.stop() }

    internal fun onPermissions(granted: Boolean) {
        val w = pendingWay ?: return
        pendingWay = null
        if (granted) session.start(w)
        else android.widget.Toast.makeText(context, "Offline messages need Nearby devices permission", android.widget.Toast.LENGTH_LONG).show()
    }
}

@Composable
fun rememberOfflineChat(me: String, peer: String): OfflineChatState {
    val context = LocalContext.current
    val state = remember(me, peer) {
        OfflineChatState(com.alline.chat.nearby.OfflineSession.get(context, me, peer), context.applicationContext)
    }
    val launcher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions()
    ) { res -> state.onPermissions(res.values.all { it }) }
    SideEffect { state.askPermissions = { launcher.launch(it) } }
    // Leaving the chat turns the radio off; the transcript stays.
    DisposableEffect(state) { onDispose { state.session.stop() } }
    return state
}

/**
 * Keeps this chat's offline transcript inside the thread's own message list:
 * each offline message is an ordinary [ChatMessage] (flagged [ChatMessage.offline]
 * for its bubble colour), added the way a send adds one, so a message you send
 * animates in exactly like any other. Re-adds them if the list is replaced by a
 * history reload, since they never exist on the server.
 */
@Composable
private fun SyncOfflineIntoThread(
    session: com.alline.chat.nearby.OfflineSession,
    me: String,
    peer: String,
    messages: () -> List<ChatMessage>,
    setMessages: (List<ChatMessage>) -> Unit,
    animateOnEntry: () -> MutableSet<String>
) {
    val context = LocalContext.current
    val seen = remember(session) { HashSet<Long>() }
    val toldFailed = remember(session) { HashSet<Long>() }
    LaunchedEffect(session) {
        snapshotFlow { session.transcript.toList() to messages() }.collect { (transcript, current) ->
            val have = current.mapTo(HashSet()) { it.id }
            val missing = transcript.filter { "offline-${it.id}" !in have }
            if (missing.isNotEmpty()) {
                for (om in missing) {
                    // Only a message that has just appeared animates in, and only
                    // your own, the same rule as an online send.
                    if (seen.add(om.id) && om.mine) animateOnEntry().add("offline-${om.id}")
                }
                setMessages(current + missing.map { om ->
                    ChatMessage(
                        id = "offline-${om.id}",
                        sender = if (om.mine) me else peer,
                        text = om.text,
                        timestamp = java.time.Instant.ofEpochMilli(om.at).toString(),
                        isFromMe = om.mine,
                        offline = true
                    )
                })
            }
            transcript.firstOrNull { it.mine && it.status == com.alline.chat.nearby.OfflineMsg.Status.FAILED && toldFailed.add(it.id) }?.let {
                android.widget.Toast.makeText(context, "Couldn't deliver offline. Check that you're connected.", android.widget.Toast.LENGTH_SHORT).show()
            }
        }
    }
}

/**
 * Flat components only: a solid, page-coloured bar behind the chat's header
 * ([top]) or its message bar, running under the status / navigation bar, with a
 * hairline toward the messages. Liquid Glass and Floating keep their open look.
 */
private fun Modifier.flatChromeBar(top: Boolean): Modifier = composed {
    if (!com.alline.liquidglass.GlassMaterial.flat) return@composed this
    val line = if (AppTheme.dark) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.08f)
    val bg = AppTheme.screenBg
    this
        .fillMaxWidth()
        .background(bg)
        .drawBehind {
            val y = if (top) size.height else 0f
            drawLine(line, androidx.compose.ui.geometry.Offset(0f, y), androidx.compose.ui.geometry.Offset(size.width, y), strokeWidth = 1.dp.toPx())
        }
        .padding(bottom = if (top) 8.dp else 0.dp, top = if (top) 0.dp else 6.dp)
}

/** Space under the chat's bottom bars: Flat's docked bar already clears the nav bar. */
internal fun footerGap(): androidx.compose.ui.unit.Dp =
    if (com.alline.liquidglass.GlassMaterial.flat) 8.dp else 34.dp

/** The default chat wallpaper (the Alline doodle), dimmed like the rest while offline. */
@Composable
private fun BoxScope.ChatDefaultWallpaper(show: Boolean, dim: Boolean) {
    if (!show) return
    ChatDoodleBackground()
    if (dim) Box(Modifier.matchParentSize().background(Color.Black.copy(alpha = if (AppTheme.dark) 0.32f else 0.22f)))
}

/**
 * The other person's banner behind the chat header pill, under a page-coloured
 * veil heaviest where the name sits. Lives outside ChatScreen on purpose: that
 * function is at ART's per-method compile limit, and growing it makes the
 * whole screen run interpreted (laggy).
 */
@Composable
private fun Modifier.peerBanner(url: String?): Modifier {
    if (url.isNullOrBlank()) return this
    val veil = AppTheme.screenBg
    val ctx = androidx.compose.ui.platform.LocalContext.current
    // A fixed request size: drawn behind the pill it is never measured, and
    // without one the painter waits for a draw size that never comes.
    val request = remember(url) {
        coil.request.ImageRequest.Builder(ctx)
            .data(NetworkModule.absoluteUrl(url))
            .size(900, 300)
            .build()
    }
    val painter = coil.compose.rememberAsyncImagePainter(request)
    return this
        // Drawn, never measured: the photo must not size the pill.
        .drawBehind {
            val src = painter.intrinsicSize
            if (src.width > 0f && src.height > 0f) {
                val k = maxOf(size.width / src.width, size.height / src.height)
                val w = src.width * k
                val h = src.height * k
                translate((size.width - w) / 2f, (size.height - h) / 2f) {
                    with(painter) { draw(androidx.compose.ui.geometry.Size(w, h)) }
                }
            }
        }
        .background(
            Brush.horizontalGradient(
                // Light: enough under the name to read it, the banner clear past it.
                0f to veil.copy(alpha = 0.5f),
                0.65f to veil.copy(alpha = 0.3f),
                1f to veil.copy(alpha = 0.12f)
            )
        )
}

/** The chat wallpaper (the plain page, a colour, a photo or the doodle) as one layer. */
@Composable
private fun BoxScope.ChatWallpaperLayer(
    wallpaperColor: Color?,
    wallpaperIsPhoto: Boolean,
    doodle: Boolean,
    chatFullHeight: () -> Int,
    offline: Boolean,
    auraName: String,
    auraAvatar: String?,
    /** Whether the aura drifts right now (not while opening or scrolling: ProfileAura). */
    auraDrift: Boolean,
) {
    // The default wallpaper is the other person's colours — their profile's
    // aura (ChatAura.kt) — instead of a plain page.
    val aura = if (wallpaperColor == null && !wallpaperIsPhoto && !doodle) rememberProfileAuraColors(auraName, auraAvatar) else null
    val auraBg = if (wallpaperColor == null && !wallpaperIsPhoto && !doodle) Modifier.profileAura(aura, drift = auraDrift) else Modifier
    Box(
        modifier = Modifier
            .matchParentSize()
            .then(
                when {
                    wallpaperColor != null -> Modifier.background(wallpaperColor)
                    !wallpaperIsPhoto && !doodle -> auraBg
                    // Dark mode default: deep grey with a faint purple lean.
                    AppTheme.dark -> Modifier.background(androidx.compose.ui.graphics.Brush.linearGradient(listOf(AppTheme.pageTop, AppTheme.pageBottom)))
                    else -> Modifier.background(Color.White)
                }
            )
            // Custom photo wallpaper: the whole chat, status bar included,
            // cropped to fill (never stretched), anchored at the top. Drawn
            // at the chat's full height, so the keyboard covers it instead of
            // re-cropping it. Read in the draw phase only: nothing recomposes.
            .then(if (wallpaperIsPhoto) Modifier.drawBehind {
                val img = ChatPhotoWallpaper.image ?: return@drawBehind
                val w = size.width
                val h = maxOf(chatFullHeight().toFloat(), size.height)
                if (w <= 0f || h <= 0f) return@drawBehind
                // the largest part of the photo with the chat's shape, centred
                val s = minOf(img.width / w, img.height / h)
                val sw = (w * s).toInt().coerceIn(1, img.width)
                val sh = (h * s).toInt().coerceIn(1, img.height)
                drawImage(
                    img,
                    srcOffset = androidx.compose.ui.unit.IntOffset((img.width - sw) / 2, (img.height - sh) / 2),
                    srcSize = androidx.compose.ui.unit.IntSize(sw, sh),
                    dstSize = androidx.compose.ui.unit.IntSize(w.toInt(), h.toInt()),
                )
            } else Modifier)
            // Offline mode: the whole background a shade darker, so it's
            // obvious these messages aren't going through the internet.
            .then(if (offline) Modifier.drawBehind { drawRect(Color.Black.copy(alpha = if (AppTheme.dark) 0.32f else 0.22f)) } else Modifier)
    ) {
        // The Alline doodle (ChatDoodle.kt), only when chosen as the wallpaper.
        ChatDefaultWallpaper(show = doodle, dim = offline)
    }
}

/**
 * Disappearing messages count down from when they are read. Tells the server
 * the thread is on screen; not a read receipt, so it goes for groups and with
 * receipts off too (server: startDisappearingClocks). Kept out of ChatScreen,
 * which sits at the JVM method-size limit.
 */
fun emitDisappearSeen(s: io.socket.client.Socket, ttlMs: Long, chatId: String?, peer: String) {
    if (ttlMs <= 0L) return
    s.emit("disappear_seen", org.json.JSONObject().apply {
        if (chatId != null) put("chatId", chatId) else put("peer", peer)
    })
}

/** The line under the name in the chat header (moved out of ChatScreen, which is at the JVM method-size limit). */
@Composable
private fun ChatHeaderPresence(
    isComments: Boolean, isGroup: Boolean, chatIsChannel: Boolean, memberCount: Int,
    recipientBlockedByMe: Boolean, liveLocationLine: String?, recipientOnline: Boolean, profileMorph: ProfileMorph,
    /** Their status (MyStatus.kt): shown in place of Online / Last seen, as on the web. */
    peerStatus: UserStatus? = null,
) {
        // Presence row is suppressed entirely while we have the
        // recipient blocked: with no communication channel left,
        // "Online" / "Last seen" would be misleading chrome.
        if (isComments) {
            // Single-line title only — no subtitle.
        } else if (isGroup) {
            Text(
                // Channel FOMO preview inflates the audience.
                if (chatIsChannel && FomoState.channelEnabled) FomoState.fakeMemberLabel
                else "$memberCount members",
                color = AppTheme.textPrimary.copy(alpha = 0.5f),
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                letterSpacing = (-0.1).sp
            )
        } else if (!recipientBlockedByMe && liveLocationLine != null) {
            // While someone is sharing live location, where they
            // are IS their presence — "Erebuni Mall · 3 minutes
            // ago" says more than "Online", and putting it here
            // rather than in a banner of its own keeps one line
            // in the header saying one thing.
            Text(
                liveLocationLine,
                color = Color(0xFF34C759),
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = (-0.1).sp,
                maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
            )
        } else if (!recipientBlockedByMe) {
            // Presence cross-fades + slides one line-height
            // between states so Online <-> Last seen recently
            // feels intentional rather than a hard swap.
            androidx.compose.animation.AnimatedContent(
                targetState = peerStatus ?: recipientOnline,
                modifier = Modifier
                    .onGloballyPositioned { profileMorph.headStatus = it.boundsInRoot() }
                    .graphicsLayer { alpha = profileMorph.headerHeroAlpha() },
                transitionSpec = {
                    (fadeIn(tween(260)) +
                        slideInVertically(tween(260)) { -it }) togetherWith
                        (fadeOut(tween(200)) +
                            slideOutVertically(tween(200)) { it })
                },
                label = "PresenceLine"
            ) { state ->
                if (state is UserStatus) {
                    PeerStatusLine(state)
                } else if (state == true) {
                    Text(
                        stringResource(R.string.chat_online),
                        color = Color(0xFF23C965),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = (-0.1).sp
                    )
                } else {
                    Text(
                        stringResource(R.string.chat_last_seen_recently),
                        color = AppTheme.textPrimary.copy(alpha = 0.5f),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        letterSpacing = (-0.1).sp
                    )
                }
            }
        }
}

/** Voice + video in one capsule; morphs into the profile's ⋯ (ProfileMorph.kt). */
@Composable
private fun ChatHeaderCallPill(profileMorph: ProfileMorph, chatContentBackdrop: GlassBackdrop, onStartVoiceCall: () -> Unit, onStartCall: () -> Unit) {
    CallPillMorph(profileMorph, profileMorph.glassFor(chatContentBackdrop)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            HeaderPillAction(AppIcons.Call, "Voice call", 20.dp, onStartVoiceCall)
            // Hairline so the capsule reads as two buttons rather
            // than one wide one with a pair of glyphs on it.
            Box(
                Modifier
                    .width(0.5.dp)
                    .height(20.dp)
                    .background(LocalGlassContentColor.current.copy(alpha = 0.14f))
            )
            HeaderPillAction(AppIcons.Videocam, "Video call", 21.dp, onStartCall)
        }
    }
}

/** The chat header's identity capsule: avatar, name, presence. Out of ChatScreen (JVM method-size limit). */
@Composable
private fun RowScope.ChatHeaderIdentity(
    chatContentBackdrop: GlassBackdrop, profileMorph: ProfileMorph, isComments: Boolean, isGroup: Boolean,
    recipient: String, groupAvatarState: String?, recipientAvatar: String?, recipientBanner: String?,
    recipientBlockedByMe: Boolean, messageCount: Int, chatIsChannel: Boolean, memberCount: Int,
    liveLocationLine: String?, recipientOnline: Boolean, onOpen: () -> Unit,
) {
    val identityGlass = rememberGlassState(chatContentBackdrop)
    val identityPress = rememberGlassPress(identityGlass)
    Row(
        modifier = Modifier
            // fill = true: the capsule takes every pixel left between
            // the back chevron and the call pill. The 8 dp on each
            // side is the breathing room that keeps it from actually
            // touching either of them.
            .weight(1f)
            .padding(horizontal = 8.dp)
            // Same height as the chevron and the call capsule, so
            // the three read as one row of controls rather than a
            // tall pill flanked by two short ones. heightIn rather
            // than a fixed height: at normal font scale the content
            // is well under 42 dp so this IS 42 dp, but a user on a
            // large system font gets a taller pill instead of
            // clipped text.
            .heightIn(min = 42.dp)
            // The capsule goes as its avatar and name fly off.
            .graphicsLayer { alpha = 1f - (profileMorph.p * 3f).coerceIn(0f, 1f) }
            .glass(chatContentBackdrop, identityGlass)
            .clip(Capsule())
            .peerBanner(if (isGroup || isComments || recipientBlockedByMe) null else recipientBanner)
            // Comments thread has no settings page behind it.
            .glassPressable(identityPress) { if (!isComments) onOpen() }
            // 3 dp all round the avatar: it now sits INSIDE the
            // capsule's rounded end rather than filling it, which
            // needs an even inset or it reads as off-centre.
            .padding(start = 3.dp, end = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (isComments) {
            // Comments thread: no identity avatar — a letter "C"
            // for "Comments" reads as a bogus contact.
            Spacer(Modifier.width(14.dp))
        } else {
            LiquidAvatar(
                name = if (isGroup) recipient else ContactStore.displayName(recipient),
                // Groups show their uploaded photo; 1:1 falls back to
                // the peer's name initial (avatarUrl null).
                avatarUrl = if (isGroup) groupAvatarState else recipientAvatar,
                modifier = Modifier
                    .size(36.dp)
                    .onGloballyPositioned { profileMorph.headAvatar = it.boundsInRoot() }
                    .graphicsLayer { alpha = profileMorph.headerHeroAlpha() }
                    .clip(CircleShape),
                fontSize = 15.sp
            )
            Spacer(Modifier.width(9.dp))
        }
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    // Telegram-style single-line comments
                    // title: "117 Comments".
                    if (isComments) {
                        val n = (messageCount - 1).coerceAtLeast(0)
                        "$n Comment${if (n == 1) "" else "s"}"
                    } else if (isGroup) recipient
                    // Their name from the user's own address
                    // book when there is one, like a phone's
                    // caller ID. Display only — `recipient`
                    // still routes everything.
                    else ContactStore.displayName(recipient),
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    color = AppTheme.textPrimary,
                    letterSpacing = (-0.3).sp,
                    modifier = Modifier
                        .onGloballyPositioned { profileMorph.headName = it.boundsInRoot() }
                        .graphicsLayer { alpha = profileMorph.headerHeroAlpha() },
                    maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                )
                if (!isComments && !isGroup) {
                    PlusBadgeFor(recipient, size = 13, leadingSpace = 4.dp)
                }
            }
            ChatHeaderPresence(isComments, isGroup, chatIsChannel, memberCount, recipientBlockedByMe, liveLocationLine, recipientOnline, profileMorph,
                peerStatus = if (isGroup || isComments) null else PeerStatuses.of(recipient))
        }
    }
}
