package com.alline.chat

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Long-press peek for an inbox row: what the conversation looks like, and what
 * you can do to it, without opening it.
 *
 * The row you pressed stays where it was and lifts out of the list — everything
 * behind it blurs away, a small live preview of the last messages grows above
 * it, and the actions fan out below. Holding position is the whole point: a
 * menu that teleports the row to the middle of the screen makes you re-find
 * what you were pointing at.
 */

/** Everything the overlay needs to redraw the pressed row identically. */
data class ChatPeekTarget(
    val chat: ChatPreview,
    /** Row bounds in compose-root pixels, captured at the moment of the press. */
    val anchor: Rect,
    val unreadCount: Int = 0,
    val isOnline: Boolean = false
)

/**
 * Open/closing lifecycle, hoisted so the *page* can react too — the background
 * blur is applied by the caller to its own content, and has to fade out in step
 * with the overlay rather than snapping back the instant a menu item is tapped.
 */
class ChatPeekController {
    var target by mutableStateOf<ChatPeekTarget?>(null)
        private set
    var closing by mutableStateOf(false)
        private set

    /** True while the peek should be *shown* — drives the caller's blur. */
    val active: Boolean get() = target != null && !closing

    fun open(t: ChatPeekTarget) {
        target = t
        closing = false
    }

    /** Begin the exit animation. [finish] unmounts once it has played out. */
    fun close() {
        if (target != null) closing = true
    }

    fun finish() {
        target = null
        closing = false
    }
}

@Composable
fun rememberChatPeekController(): ChatPeekController = remember { ChatPeekController() }

// Layout constants. Fixed rather than measured so the resting place can be
// computed before the first frame — a preview that measures itself and then
// jumps into position is exactly the flicker this exists to avoid.
// How long the exit takes. The unmount delay and every outgoing animation
// read this same value: when they disagreed, the card was still mid-flight
// home at the moment it was torn out of the tree, which is what read as it
// vanishing rather than landing.
private const val PEEK_EXIT_MS = 260

private val PEEK_PREVIEW_HEIGHT = 216.dp
private val PEEK_MENU_ROW_HEIGHT = 44.dp
private val PEEK_MENU_HEIGHT = PEEK_MENU_ROW_HEIGHT * 5 + 12.dp
private val PEEK_MENU_WIDTH = 232.dp
private val PEEK_GAP = 10.dp
private val PEEK_SIDE_MARGIN = 12.dp
private val PEEK_TOP_SAFE = 64.dp
private val PEEK_BOTTOM_SAFE = 36.dp
private val PEEK_CARD_SHAPE = RoundedCornerShape(26.dp)
private val PEEK_PANEL_SHAPE = RoundedCornerShape(22.dp)

@Composable
fun ChatPeekOverlay(
    controller: ChatPeekController,
    account: String,
    archived: Boolean,
    favorite: Boolean,
    muted: Boolean,
    /** Turns a stored (possibly E2E) message body into readable text. */
    decrypt: (String) -> String,
    onOpen: () -> Unit,
    onArchive: () -> Unit,
    onEdit: () -> Unit,
    onFavorite: () -> Unit,
    onMute: () -> Unit,
    onDelete: () -> Unit
) {
    val target = controller.target ?: return
    val chat = target.chat
    val density = LocalDensity.current
    val configuration = LocalConfiguration.current
    val screenW = configuration.screenWidthDp.dp
    val screenH = configuration.screenHeightDp.dp
    val reduceMotion = AppTheme.motionReduced

    // Three phases — mounted-but-hidden, shown, exiting. The exit has to keep
    // the overlay on screen while it plays, so the controller isn't cleared
    // until the animation is actually over.
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { shown = true }
    val open = shown && !controller.closing
    // An action that OPENS something waits here until the exit has played.
    // Several of those destinations - the contact sheet, the delete
    // confirmation, the mute picker - are mounted EARLIER in the parent's tree
    // than this overlay, so opening one while the peek is still fading would
    // leave it painting underneath until the peek unmounts.
    var pending by remember { mutableStateOf<(() -> Unit)?>(null) }
    LaunchedEffect(controller.closing) {
        if (controller.closing) {
            kotlinx.coroutines.delay(if (reduceMotion) 90L else PEEK_EXIT_MS.toLong())
            // Run before finish(): finish() unmounts this composable, and with
            // it the coroutine we are standing in.
            pending?.invoke()
            controller.finish()
        }
    }
    androidx.activity.compose.BackHandler(enabled = !controller.closing) { controller.close() }

    // In-place changes run immediately, so the list re-sorts BEHIND the blur
    // and the result has already settled by the time the overlay clears.
    fun act(action: () -> Unit): () -> Unit = {
        action()
        controller.close()
    }

    // Navigation waits for the exit - see [pending].
    fun navigate(action: () -> Unit): () -> Unit = {
        pending = action
        controller.close()
    }

    // Coming in, everything arrives together. Going out it is staged: the
    // preview and menu collapse first, then the card flies home and fades as
    // it lands, so the real list row underneath takes over without a seam.
    val scrim by animateFloatAsState(
        targetValue = if (open) 1f else 0f,
        animationSpec = tween(
            durationMillis = if (reduceMotion) 90 else if (open) 200 else PEEK_EXIT_MS,
            easing = FastOutSlowInEasing
        ),
        label = "peekScrim"
    )
    val panels by animateFloatAsState(
        targetValue = if (open) 1f else 0f,
        animationSpec = tween(
            durationMillis = if (reduceMotion) 90 else if (open) 200 else 140,
            easing = FastOutSlowInEasing
        ),
        label = "peekPanels"
    )
    // Keyed on `closing`, not on `open`: `open` is false for the first frame
    // too, and a card that faded UP from nothing would flash on the way in.
    // It is a continuation of a row already on screen, so it starts solid.
    val cardAlpha by animateFloatAsState(
        targetValue = if (controller.closing) 0f else 1f,
        animationSpec = when {
            reduceMotion -> tween(90)
            !controller.closing -> snap()
            // Held solid for a beat so the card is unmistakably travelling
            // back, then out - reaching zero exactly as it touches down.
            else -> tween(
                durationMillis = PEEK_EXIT_MS - 60,
                delayMillis = 60,
                easing = FastOutSlowInEasing
            )
        },
        label = "peekCardAlpha"
    )

    // ── Where everything lands ──────────────────────────────────────────────
    // The card starts at the row's real position and moves only as far as it
    // must for the preview above and the menu below to fit on screen.
    val cardW = screenW - PEEK_SIDE_MARGIN * 2
    val anchorTop = with(density) { target.anchor.top.toDp() }
    val rowH = with(density) { target.anchor.height.toDp() }.coerceAtLeast(64.dp)

    val minCardY = PEEK_TOP_SAFE + PEEK_PREVIEW_HEIGHT + PEEK_GAP
    val maxCardY = screenH - PEEK_BOTTOM_SAFE - PEEK_MENU_HEIGHT - PEEK_GAP - rowH
    val restingY = if (minCardY <= maxCardY) anchorTop.coerceIn(minCardY, maxCardY) else minCardY

    val cardY by animateDpAsState(
        targetValue = if (open) restingY else anchorTop,
        animationSpec = when {
            reduceMotion -> tween(90)
            open -> spring(
                dampingRatio = Spring.DampingRatioLowBouncy,
                stiffness = Spring.StiffnessMediumLow
            )
            // A plain ease on the way out. The same bouncy spring would still
            // be settling well past PEEK_EXIT_MS, so the card would be yanked
            // out of the tree while it was still wobbling short of home.
            else -> tween(PEEK_EXIT_MS, easing = FastOutSlowInEasing)
        },
        label = "peekCardY"
    )
    // "Make that contact bigger" — a real but restrained lift. 1.05 on a
    // near-full-width card is ~18dp of growth: enough to read as picked up,
    // not enough to run the edges off the screen.
    val cardScale by animateFloatAsState(
        targetValue = if (open) 1.05f else 1f,
        animationSpec = when {
            reduceMotion -> tween(90)
            open -> spring(
                dampingRatio = Spring.DampingRatioLowBouncy,
                stiffness = Spring.StiffnessMediumLow
            )
            else -> tween(PEEK_EXIT_MS, easing = FastOutSlowInEasing)
        },
        label = "peekCardScale"
    )

    // ── Preview contents ────────────────────────────────────────────────────
    // Seeded synchronously from the in-memory cache so a warm thread has
    // bubbles in frame one, then topped up from disk for threads that weren't
    // warm. Falls back to the inbox row's own last message — already decrypted
    // upstream — so the box is never empty for a real conversation.
    val threadKey = remember(chat.id) {
        ChatCache.threadKey(
            recipient = chat.name,
            groupId = if (chat.isGroup) chat.id else null,
            secretChatId = if (chat.secret) chat.id else null
        )
    }
    fun render(list: List<Message>): List<ChatMessage> =
        list.sortedBy { it.timestamp }
            .filterNot { it.isDeleted }
            // The box scrolls now, so six messages would be a scroll bar with
            // nothing under it. Forty is real depth and still well inside the
            // cache's 120-per-thread ceiling.
            .takeLast(40)
            .map { m ->
                ChatMessage(
                    id = m.id,
                    sender = m.sender,
                    text = decrypt(m.text),
                    timestamp = m.timestamp,
                    isFromMe = m.sender.equals(account, ignoreCase = true)
                )
            }

    var preview by remember(threadKey) {
        mutableStateOf(ChatCache.peekMessages(account, threadKey)?.let(::render).orEmpty())
    }
    val context = LocalContext.current
    LaunchedEffect(threadKey) {
        if (preview.isEmpty()) {
            ChatCache.loadMessages(context, account, threadKey)
                ?.let(::render)
                ?.takeIf { it.isNotEmpty() }
                ?.let { preview = it }
        }
    }
    val fallback = remember(chat.id, chat.lastMessage) {
        chat.lastMessage.takeIf { it.isNotBlank() }?.let {
            listOf(ChatMessage(id = "peek_last", sender = chat.name, text = it, timestamp = ""))
        }.orEmpty()
    }
    val bubbles = preview.ifEmpty { fallback }

    Box(
        modifier = Modifier
            .fillMaxSize()
            // The page behind is blurred by the caller; this scrim is what makes
            // the blur read as depth rather than as a rendering fault, and it is
            // also the only dimming that lands on Android 11 and older, where
            // Modifier.blur has no hardware path and quietly does nothing.
            .background(Color.Black.copy(alpha = 0.34f * scrim))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = { controller.close() }
            )
    ) {
        // ── The preview, above the row ──
        Box(
            modifier = Modifier
                .offset(x = PEEK_SIDE_MARGIN, y = cardY - PEEK_GAP - PEEK_PREVIEW_HEIGHT)
                .width(cardW)
                .height(PEEK_PREVIEW_HEIGHT)
                .graphicsLayer {
                    alpha = panels
                    // Grows out of the row's top edge, so the preview reads as
                    // pulled from the conversation rather than dropped onto it.
                    transformOrigin = TransformOrigin(0.5f, 1f)
                    scaleX = 0.9f + 0.1f * panels
                    scaleY = 0.82f + 0.18f * panels
                }
                .clip(PEEK_PANEL_SHAPE)
                // A tap anywhere in the preview means the same thing as a tap
                // on the row above it. Drags still reach the scroller inside:
                // clickable fires on tap only, so the two do not fight.
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = navigate(onOpen)
                )
        ) {
            PeekConversation(bubbles)
        }

        // ── The row itself, lifted ──
        Box(
            modifier = Modifier
                .offset(x = PEEK_SIDE_MARGIN, y = cardY)
                .width(cardW)
                .graphicsLayer {
                    scaleX = cardScale
                    scaleY = cardScale
                    // Above .shadow in the chain on purpose: this layer wraps
                    // the shadow one, so the drop shadow fades with the card
                    // rather than hanging on beneath a vanishing surface.
                    alpha = cardAlpha
                }
                .clip(PEEK_CARD_SHAPE)
        ) {
            ChatListItem(
                chat = chat,
                unreadCount = target.unreadCount,
                isOnline = target.isOnline,
                // A lifted copy is not a list row: swiping it would reveal a
                // delete panel behind a card that has nothing behind it.
                swipeToDelete = false,
                surface = AppTheme.card,
                onClick = navigate(onOpen)
            )
        }

        // ── The actions, below the row ──
        Box(
            modifier = Modifier
                .offset(x = PEEK_SIDE_MARGIN, y = cardY + rowH + PEEK_GAP)
                .width(PEEK_MENU_WIDTH)
                .graphicsLayer {
                    alpha = panels
                    transformOrigin = TransformOrigin(0f, 0f)
                    scaleX = 0.88f + 0.12f * panels
                    scaleY = 0.7f + 0.3f * panels
                }
                .clip(PEEK_PANEL_SHAPE)
                .background(AppTheme.card)
                .padding(vertical = 6.dp)
        ) {
            Column {
                PeekMenuRow(
                    label = if (archived) "Unarchive" else "Archive",
                    icon = AppIcons.Archive,
                    onClick = act(onArchive)
                )
                PeekMenuDivider()
                PeekMenuRow(label = "Edit", icon = AppIcons.Edit, onClick = navigate(onEdit))
                PeekMenuDivider()
                PeekMenuRow(
                    label = if (favorite) "Unfavorite" else "Favorite",
                    icon = if (favorite) AppIcons.StarFill else AppIcons.Star,
                    tint = if (favorite) Color(0xFFFFB300) else null,
                    onClick = act(onFavorite)
                )
                PeekMenuDivider()
                PeekMenuRow(
                    label = if (muted) "Unmute" else "Mute",
                    icon = if (muted) AppIcons.Notifications else AppIcons.NotificationsOff,
                    onClick = navigate(onMute)
                )
                PeekMenuDivider()
                PeekMenuRow(
                    label = "Delete",
                    icon = AppIcons.DeleteOutline,
                    destructive = true,
                    onClick = navigate(onDelete)
                )
            }
        }
    }
}

/**
 * The last few messages, drawn the way the chat screen draws them — same
 * wallpaper, same bubble colour, same corner radius and font, all read live
 * from the user's own Personalization and Chat Settings. Newest sits at the
 * bottom and older messages run off the top edge, so the box reads as a window
 * onto the conversation rather than a list that happens to be short.
 */
@Composable
private fun PeekConversation(messages: List<ChatMessage>) {
    val context = LocalContext.current
    val wp = ChatSettings.wallpaper
    val wallpaperColor = remember(wp) {
        if (wp.startsWith("#")) runCatching { Color(android.graphics.Color.parseColor(wp)) }.getOrNull()
        else null
    }
    val wallpaperFile = remember(wp) {
        if (wp.startsWith("file://") || wp.startsWith("/"))
            java.io.File(wp.removePrefix("file://")).takeIf { it.exists() }
        else null
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .then(
                when {
                    wallpaperColor != null -> Modifier.background(wallpaperColor)
                    AppTheme.dark -> Modifier.background(
                        Brush.linearGradient(listOf(AppTheme.pageTop, AppTheme.pageBottom))
                    )
                    else -> Modifier.background(Color.White)
                }
            )
    ) {
        if (wp == ChatSettings.WALLPAPER_DOODLE) ChatDoodleBackground()
        if (wallpaperFile != null) {
            coil.compose.AsyncImage(
                model = wallpaperFile,
                contentDescription = null,
                modifier = Modifier.matchParentSize(),
                contentScale = androidx.compose.ui.layout.ContentScale.Crop
            )
        }
        if (messages.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    "No messages yet",
                    color = AppTheme.textPrimary.copy(alpha = 0.35f),
                    fontFamily = SFFontFamily,
                    fontSize = 14.sp
                )
            }
        } else {
            // A tail belongs on the LAST bubble of a run from one sender, and
            // the gap above a bubble says whether it starts a new run - the
            // same two rules the chat screen groups by. Computed once per list
            // rather than per frame, in natural order, then handed to a
            // reversed layout.
            val rows = remember(messages) {
                messages.mapIndexed { i, msg ->
                    val next = messages.getOrNull(i + 1)
                    PeekRow(
                        msg = msg,
                        tail = next == null || !next.sender.equals(msg.sender, ignoreCase = true),
                        gapTop = if (i == 0) 0.dp
                        else if (messages[i - 1].sender.equals(msg.sender, ignoreCase = true)) 2.dp
                        else 8.dp
                    )
                }
            }
            // reverseLayout is what makes this read like a chat: content shorter
            // than the box sits at the BOTTOM, a full box opens on the newest
            // message, and scrolling up walks back through the history. Only
            // the item ORDER is reversed, so each item still lays out normally
            // and its gap stays above it.
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                reverseLayout = true,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp)
            ) {
                items(rows.asReversed(), key = { it.msg.id }) { row ->
                    PeekBubble(row.msg, showTail = row.tail, gapTop = row.gapTop)
                }
            }
        }
    }
}

/** One bubble plus the two things its neighbours decide about it. */
private data class PeekRow(val msg: ChatMessage, val tail: Boolean, val gapTop: Dp)

@Composable
private fun PeekBubble(msg: ChatMessage, showTail: Boolean, gapTop: Dp) {
    val fromMe = msg.isFromMe
    val bubbleColor = if (fromMe) AppTheme.accent else AppTheme.incomingBubble
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = gapTop),
        horizontalArrangement = if (fromMe) Arrangement.End else Arrangement.Start
    ) {
        Box {
            // Same tail as the chat screen (BubbleTail + TailBubbleShape).
            if (showTail) BubbleTail(fromMe, bubbleColor)
            Box(
                modifier = Modifier
                    .widthIn(max = 220.dp)
                    .clip(if (showTail) TailBubbleShape(fromMe, AppTheme.bubbleCorner) else RoundedCornerShape(AppTheme.bubbleCorner))
                    .background(bubbleColor)
                    .padding(horizontal = 11.dp, vertical = 7.dp)
            ) {
                Text(
                    // The same one-line summary the inbox uses, so a photo or a
                    // voice note reads as "Photo" rather than a raw [IMAGE]url.
                    MessageDisplay.preview(msg.text),
                    color = if (fromMe) Color.White else AppTheme.textOnLightBubble,
                    fontSize = 14.sp,
                    fontFamily = AppTheme.chatFontFamily,
                    fontWeight = AppTheme.messageFontWeight,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun PeekMenuDivider() {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 18.dp)
            .height(0.5.dp)
            .background(AppTheme.divider)
    )
}

@Composable
private fun PeekMenuRow(
    label: String,
    icon: ImageVector,
    onClick: () -> Unit,
    destructive: Boolean = false,
    tint: Color? = null
) {
    val color = if (destructive) Color(0xFFFF453A) else AppTheme.textPrimary
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(PEEK_MENU_ROW_HEIGHT)
            .clickable(onClick = onClick)
            .padding(horizontal = 18.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            label,
            color = color,
            fontSize = 16.sp,
            fontFamily = SFFontFamily,
            fontWeight = FontWeight.Medium
        )
        Icon(
            icon,
            contentDescription = null,
            tint = tint ?: color,
            modifier = Modifier.size(19.dp)
        )
    }
}
