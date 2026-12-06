package com.alline.chat

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.alline.liquidglass.GlassBackdrop
import com.alline.liquidglass.GlassShape
import com.alline.liquidglass.GlassStyles
import com.alline.liquidglass.components.GlassIconButton
import com.alline.liquidglass.GlassSurface
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.ui.graphics.vector.ImageVector
import com.alline.liquidglass.glass
import com.alline.liquidglass.rememberGlassBackdrop
import com.alline.liquidglass.rememberGlassState
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned

/**
 * What a long press on a message opens, in the app's own glass:
 *
 *  - the chat frosts over (a full-screen blur of what is behind, dimmed);
 *  - the bubble lifts out of the list, a little, as iOS Messages does;
 *  - a glass capsule of quick reactions above it, each emoji popping in in turn,
 *    its chevron swelling the capsule into the full emoji picker;
 *  - the actions on a liquid-glass panel under the bubble, fading and
 *    swelling in from the bubble's corner.
 *
 * The overlay takes every touch: the list behind it cannot scroll while it is up
 * (which left the lifted bubble hanging over a moved list before). A touch that
 * nothing on the overlay answers — on the frost — closes it. Kept out of ChatScreen.kt, which is past the compiler's
 * method-size limit.
 */
@Composable
internal fun MessageContextOverlay(
    msg: ChatMessage,
    anchorRect: Rect,
    backdrop: GlassBackdrop,
    onDismiss: () -> Unit,
    onReply: () -> Unit,
    onEdit: () -> Unit,
    onCopy: () -> Unit,
    onForward: () -> Unit,
    onSaveToNotes: () -> Unit,
    onDelete: () -> Unit,
    pinLabel: String? = null,
    onPin: () -> Unit = {},
    onSaveImage: () -> Unit = {},
    onShareImage: () -> Unit = {},
    onSaveVideo: () -> Unit = {},
    onShareVideo: () -> Unit = {},
    compact: Boolean = false,
    onReact: ((String) -> Unit)? = null,
    currentReaction: String? = null,
) {
    val density = LocalDensity.current
    val isFromMe = msg.isFromMe
    val screenWDp = LocalConfiguration.current.screenWidthDp.dp

    var visible by remember { mutableStateOf(false) }
    var exiting by remember { mutableStateOf(false) }
    var fullTextMode by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { visible = true }
    val progress by animateFloatAsState(
        targetValue = if (visible && !exiting) 1f else 0f,
        animationSpec = tween(if (exiting) 260 else 280, easing = FastOutSlowInEasing),
        label = "menuProgress",
    )
    // 0 = the bubble where it sits in the chat, 1 = lifted. It goes all the way
    // home before the overlay is removed, so the real bubble takes over exactly
    // where the copy stops — no pause, no snap.
    val move = remember { Animatable(0f) }
    // a reaction waiting for the bubble to be back in the chat, so its badge
    // appears where it can be seen
    var pendingReaction by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(exiting) {
        if (!exiting) {
            move.animateTo(1f, spring(dampingRatio = 0.78f, stiffness = Spring.StiffnessMediumLow))
        } else {
            move.animateTo(0f, tween(300, easing = FastOutSlowInEasing))
            val e = pendingReaction
            if (e != null) ReactionLanding.messageId = msg.id
            onDismiss()
            if (e != null) onReact?.invoke(e)
        }
    }

    // Glass over the frost sees the frost, not the sharp chat under it.
    val frost = rememberGlassBackdrop()
    val beginExit: () -> Unit = { if (!exiting) exiting = true }
    fun wrap(action: () -> Unit): () -> Unit = { action(); beginExit() }

    val isVoice = msg.text.startsWith("[VOICE]")
    val isImage = msg.text.startsWith("[IMAGE]")
    val isVideo = msg.text.startsWith("[VIDEO]")
    val isMedia = isVoice || isImage || isVideo
    val actions = remember(msg.id, compact, pinLabel) {
        val items = ArrayList<BubbleAction>()
        if (compact) {
            if (!isMedia) items += BubbleAction("Copy", AppIcons.ContentCopy, wrap(onCopy))
            items += BubbleAction("Forward", AppIcons.Send, wrap(onForward))
            items += BubbleAction("Save to Notes", AppIcons.BookmarkBorder, wrap(onSaveToNotes))
            items += BubbleAction("Delete", AppIcons.DeleteOutline, wrap(onDelete), destructive = true)
        } else {
            items += BubbleAction("Reply", AppIcons.Reply, wrap(onReply))
            if (msg.isFromMe && !isMedia) items += BubbleAction("Edit", AppIcons.DriveFileRenameOutline, wrap(onEdit))
            if (!isMedia) items += BubbleAction("Copy", AppIcons.ContentCopy, wrap(onCopy))
            if (isImage) {
                items += BubbleAction("Save Image", AppIcons.Download, wrap(onSaveImage))
                items += BubbleAction("Share Image", AppIcons.Share, wrap(onShareImage))
            }
            if (isVideo) {
                items += BubbleAction("Save Video", AppIcons.Download, wrap(onSaveVideo))
                items += BubbleAction("Share Video", AppIcons.Share, wrap(onShareVideo))
            }
            items += BubbleAction("Forward", AppIcons.Send, wrap(onForward))
            items += BubbleAction("Save to Notes", AppIcons.BookmarkBorder, wrap(onSaveToNotes))
            if (pinLabel != null) items += BubbleAction(pinLabel, AppIcons.Bookmark, wrap(onPin))
            if (msg.isFromMe) items += BubbleAction("Delete", AppIcons.DeleteOutline, wrap(onDelete), destructive = true)
        }
        items
    }

    // ── Where things sit ────────────────────────────────────────────────────
    val screenHDp = LocalConfiguration.current.screenHeightDp.dp
    val anchorLeftDp = with(density) { anchorRect.left.toDp() }
    val anchorRightDp = with(density) { anchorRect.right.toDp() }
    val widthDp = with(density) { anchorRect.width.toDp() }
    val bubbleHDp = with(density) { anchorRect.height.toDp() }
    val xDp = if (isFromMe) anchorRightDp - widthDp else anchorLeftDp
    val panelH = ROW_H * actions.size + 12.dp
    // lifted, but kept where the bar above and the panel below both fit on screen
    val homeY = with(density) { anchorRect.top.toDp() }
    val liftedY = (homeY - 72.dp)
        .coerceAtMost(screenHDp - 28.dp - panelH - PANEL_GAP - bubbleHDp)
        .coerceAtLeast(132.dp)
    val yDp = homeY + (liftedY - homeY) * move.value

    // ── The reaction capsule (quick emojis, or the whole picker) ────────────
    var reactionsExpanded by remember { mutableStateOf(false) }
    // the emoji just tapped: it swells, the rest fade, then the reaction lands and the overlay goes
    var picked by remember { mutableStateOf<String?>(null) }
    val emojiCenters = remember { HashMap<String, Offset>() }
    var flyFrom by remember { mutableStateOf(Offset.Zero) }
    val fly = remember { Animatable(0f) }
    var landed by remember { mutableStateOf(false) }
    val pick: (String, Offset) -> Unit = { e, from ->
        if (picked == null && !exiting) {
            picked = e
            flyFrom = from
        }
    }
    LaunchedEffect(picked) {
        val e = picked ?: return@LaunchedEffect
        pendingReaction = e
        if (e == currentReaction) { beginExit(); return@LaunchedEffect }   // taking it back: just go
        fly.animateTo(1f, tween(420, easing = FastOutSlowInEasing))
        landed = true
        delay(260)
        beginExit()
    }
    val reactSpring = spring<Dp>(dampingRatio = Spring.DampingRatioLowBouncy, stiffness = Spring.StiffnessMediumLow)
    val barW by animateDpAsState(if (reactionsExpanded) 320.dp else 304.dp, reactSpring, label = "reactBarW")
    val barH by animateDpAsState(if (reactionsExpanded) 380.dp else 50.dp, reactSpring, label = "reactBarH")
    val barX = (if (isFromMe) anchorRightDp - barW else anchorLeftDp).coerceIn(10.dp, (screenWDp - barW - 10.dp).coerceAtLeast(10.dp))
    val barY = (yDp - barH - 10.dp).coerceAtLeast(56.dp)
    val showBar = onReact != null && !fullTextMode && !compact

    val bubbleColor = if (isFromMe) AppTheme.accent else AppTheme.incomingBubble
    val onBubbleColor = if (isFromMe) Color.White else AppTheme.textOnLightBubble
    val bubbleShape = RoundedCornerShape(AppTheme.bubbleCorner)
    val origin = if (isFromMe) TransformOrigin(1f, 1f) else TransformOrigin(0f, 1f)
    val scale = 1f + 0.03f * move.value

    Box(
        Modifier
            .fillMaxSize()
            // every touch is the overlay's: nothing behind it scrolls or taps. One
            // that nothing on the overlay took (a tap on the frost) closes it.
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    var answered = down.isConsumed
                    down.consume()
                    var up = false
                    while (!up) {
                        val e = awaitPointerEvent()
                        if (e.changes.any { it.isConsumed }) answered = true
                        e.changes.forEach { it.consume() }
                        up = e.changes.all { !it.pressed }
                    }
                    if (!answered) beginExit()
                }
            }
    ) {
        // The frost: the chat blurred and dimmed, fading in.
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer { alpha = progress }
                .glass(
                    backdrop, rememberGlassState(backdrop, FROST), GlassShape.rounded(0.dp), FROST,
                    export = frost,
                )
        ) {
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = if (AppTheme.dark) 0.34f else 0.18f)))
        }

        // The bubble, lifted out of the list.
        Box(
            Modifier
                .offset(x = xDp, y = yDp)
                .width(widthDp)
                .graphicsLayer {
                    scaleX = scale; scaleY = scale
                    transformOrigin = origin
                }
        ) {
          Box(
            Modifier
                .background(bubbleColor, bubbleShape)
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}
          ) {
            when {
                isVoice -> VoiceMessageBubble(msg)
                isImage -> ImageMessageBubble(msg) { _, _ -> }
                isVideo -> VideoMessageBubble(msg) { _, _, _ -> }
                else -> {
                    var hasOverflow by remember(msg.id) { mutableStateOf(false) }
                    Box(
                        Modifier
                            .padding(horizontal = 14.dp, vertical = 10.dp)
                            .let { if (fullTextMode) it.heightIn(max = 420.dp).verticalScroll(rememberScrollState()) else it }
                    ) {
                        Column {
                            Text(
                                RichText.plain(msg.text),
                                color = onBubbleColor,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = if (fullTextMode) Int.MAX_VALUE else 8,
                                overflow = if (fullTextMode) TextOverflow.Clip else TextOverflow.Ellipsis,
                                onTextLayout = { if (!fullTextMode) hasOverflow = it.hasVisualOverflow },
                            )
                            if (hasOverflow && !fullTextMode) {
                                Text(
                                    "Show more",
                                    color = onBubbleColor.copy(alpha = 0.85f),
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier
                                        .padding(top = 4.dp)
                                        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {
                                            fullTextMode = true
                                        },
                                )
                            }
                            if (msg.isEdited) {
                                Text("edited", color = onBubbleColor.copy(alpha = 0.55f), fontSize = 10.sp, modifier = Modifier.padding(top = 2.dp))
                            }
                        }
                    }
                }
            }
          }
            // The reaction, landed on the bubble: it rides home with it.
            val e = picked
            if (landed && e != null) {
                val others = LinkedHashMap<String, Int>()
                msg.reactions.forEach { (k, users) ->
                    val n = users.size - (if (k == currentReaction) 1 else 0)
                    if (n > 0) others[k] = n
                }
                val emojis = (listOf(e) + others.keys.filter { it != e }).take(3)
                val total = others.values.sum() - (others[e] ?: 0) + (others[e] ?: 0) + 1
                val settle = remember { Animatable(1.35f) }
                LaunchedEffect(Unit) { settle.animateTo(1f, spring(dampingRatio = 0.42f, stiffness = Spring.StiffnessMedium)) }
                Box(
                    Modifier
                        .align(if (isFromMe) Alignment.TopStart else Alignment.TopEnd)
                        .offset(x = if (isFromMe) (-10).dp else 10.dp, y = (-14).dp)
                        .graphicsLayer {
                            scaleX = settle.value; scaleY = settle.value
                            transformOrigin = if (isFromMe) TransformOrigin(1f, 1f) else TransformOrigin(0f, 1f)
                        }
                ) { ReactionCapsule(emojis, total, mine = true) }
            }
        }

        // The emoji in flight, from the bar to the bubble's corner, on an arc.
        val flying = picked
        if (flying != null && !landed && flying != currentReaction) {
            val toX = with(density) { (if (isFromMe) xDp + 6.dp else xDp + widthDp - 6.dp).toPx() }
            val toY = with(density) { (yDp - 4.dp).toPx() }
            val t = fly.value
            val x = flyFrom.x + (toX - flyFrom.x) * t
            val arc = with(density) { 46.dp.toPx() } * kotlin.math.sin(Math.PI * t).toFloat()
            val y = flyFrom.y + (toY - flyFrom.y) * t - arc
            val k = 1.45f - 0.85f * t
            Text(
                flying,
                fontSize = 26.sp,
                modifier = Modifier
                    .offset { androidx.compose.ui.unit.IntOffset((x - 18.dp.toPx()).toInt(), (y - 18.dp.toPx()).toInt()) }
                    .graphicsLayer { scaleX = k; scaleY = k }
                    .zIndex(5f),
            )
        }

        // The reaction capsule.
        if (showBar) {
            GlassSurface(
                frost,
                Modifier
                    .offset(x = barX, y = barY)
                    .size(barW, barH)
                    .graphicsLayer {
                        alpha = progress
                        val s = 0.7f + 0.3f * progress
                        scaleX = s; scaleY = s
                        transformOrigin = if (isFromMe) TransformOrigin(1f, 1f) else TransformOrigin(0f, 1f)
                    }
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {},
                shape = GlassShape.rounded(25.dp),
                style = GlassStyles.Regular,
                contentAlignment = Alignment.TopStart,
            ) {
                if (!reactionsExpanded) {
                    Row(
                        Modifier.fillMaxSize().padding(horizontal = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        QUICK_REACTIONS.forEachIndexed { i, e ->
                            // each one fades and rises in a beat after the last, and out with the overlay
                            var on by remember { mutableStateOf(false) }
                            LaunchedEffect(Unit) { delay(50L + i * 30L); on = true }
                            val shown = on && !exiting
                            val fade by animateFloatAsState(if (shown) 1f else 0f, tween(if (shown) 220 else 160), label = "reactFade")
                            val pop by animateFloatAsState(
                                if (shown) 1f else 0.4f,
                                spring(dampingRatio = 0.55f, stiffness = Spring.StiffnessMediumLow),
                                label = "reactPop",
                            )
                            val isPicked = picked == e
                            val swell by animateFloatAsState(
                                if (isPicked) 1.45f else 1f,
                                spring(dampingRatio = 0.45f, stiffness = Spring.StiffnessMedium),
                                label = "reactSwell",
                            )
                            val mine = currentReaction == e
                            Box(
                                Modifier
                                    .requiredSize(34.dp)
                                    .graphicsLayer {
                                        val k = pop * swell
                                        scaleX = k; scaleY = k
                                        alpha = when {
                                            isPicked && e != currentReaction -> 0f   // it is the one flying
                                            picked != null -> fade * 0.35f
                                            else -> fade
                                        }
                                        translationY = (1f - pop) * 10.dp.toPx()
                                    }
                                    .onGloballyPositioned { emojiCenters[e] = it.boundsInRoot().center }
                                    .clip(CircleShape)
                                    .background(if (mine) AppTheme.accent.copy(alpha = 0.24f) else Color.Transparent)
                                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {
                                        pick(e, emojiCenters[e] ?: Offset.Zero)
                                    },
                                contentAlignment = Alignment.Center,
                            ) { Text(e, fontSize = 23.sp) }
                        }
                        Box(
                            Modifier
                                .requiredSize(30.dp)
                                .clip(CircleShape)
                                .background(AppTheme.textPrimary.copy(alpha = 0.08f))
                                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {
                                    reactionsExpanded = true
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(AppIcons.KeyboardArrowDown, "More reactions", tint = AppTheme.textPrimary.copy(alpha = 0.6f), modifier = Modifier.size(16.dp))
                        }
                    }
                } else {
                    // The whole picker, in a bounded box (an unbounded grid is what crashed).
                    Box(Modifier.size(barW, barH).clip(RoundedCornerShape(25.dp))) {
                        EmojiPickerSheet(onPick = { e ->
                            val c = with(density) { Offset((barX + barW / 2).toPx(), (barY + 40.dp).toPx()) }
                            reactionsExpanded = false
                            pick(e, c)
                        }, bare = true)
                    }
                }
            }
        }

        // The actions: a glass panel under the bubble, swelling in from its corner.
        if (!fullTextMode) {
            val panelX = (if (isFromMe) anchorRightDp - PANEL_W else anchorLeftDp)
                .coerceIn(10.dp, (screenWDp - PANEL_W - 10.dp).coerceAtLeast(10.dp))
            val panelY = yDp + bubbleHDp + PANEL_GAP
            GlassSurface(
                frost,
                Modifier
                    .offset(x = panelX, y = panelY)
                    .width(PANEL_W)
                    .graphicsLayer {
                        alpha = progress
                        val s = 0.86f + 0.14f * progress
                        scaleX = s; scaleY = s
                        transformOrigin = if (isFromMe) TransformOrigin(1f, 0f) else TransformOrigin(0f, 0f)
                    }
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {},
                shape = GlassShape.rounded(26.dp),
                style = GlassStyles.Thick,
                contentAlignment = Alignment.TopStart,
            ) {
                Column(Modifier.padding(vertical = 6.dp)) {
                    actions.forEachIndexed { i, a ->
                        if (i > 0) {
                            Box(
                                Modifier
                                    .padding(horizontal = 16.dp)
                                    .fillMaxWidth()
                                    .height(0.5.dp)
                                    .background(AppTheme.textPrimary.copy(alpha = 0.12f))
                            )
                        }
                        val ink = if (a.destructive) Color(0xFFFF453A) else AppTheme.textPrimary
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .height(ROW_H)
                                .clickable(onClick = a.onClick)
                                .padding(horizontal = 18.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(a.label, color = ink, fontSize = 16.sp, fontWeight = FontWeight.Medium, fontFamily = SFFontFamily)
                            Icon(a.icon, null, tint = ink, modifier = Modifier.size(19.dp))
                        }
                    }
                }
            }
        }

        // Reading the whole message: the way back.
        AnimatedVisibility(
            visible = fullTextMode && !exiting,
            enter = fadeIn(tween(180)) + scaleIn(initialScale = 0.7f, animationSpec = tween(180)),
            exit = fadeOut(tween(140)) + scaleOut(targetScale = 0.7f, animationSpec = tween(140)),
            modifier = Modifier.align(Alignment.TopEnd).statusBarsPadding().padding(top = 18.dp, end = 18.dp),
        ) {
            GlassIconButton(
                onClick = beginExit,
                backdrop = frost,
                icon = AppIcons.KeyboardArrowDown,
                contentDescription = "Close",
                size = 46.dp,
                iconSize = 22.dp,
            )
        }
    }
}

/**
 * The frost over the chat: only a blur. Thick glass here laid its white tint and
 * rim light over the whole screen — the "white shadow" over everything.
 */
private val FROST = GlassStyles.Thick.copy(
    blur = 22.dp, bevel = 0.dp, refraction = 0.dp, saturation = 1.25f,
    highlight = 0f, rim = 0.dp, edge = 0f, fill = 0f,
    lightTint = Color.Transparent, darkTint = Color.Transparent,
)

/** Space between the bubble and the actions panel under it. */
private val PANEL_GAP = 22.dp

/** One row of the actions panel. */
private class BubbleAction(val label: String, val icon: ImageVector, val onClick: () -> Unit, val destructive: Boolean = false)

private val PANEL_W = 250.dp
private val ROW_H = 46.dp

/** A reaction the long-press menu just flew onto a bubble: its badge is already showing. */
internal object ReactionLanding {
    var messageId: String? = null
    fun take(id: String): Boolean = (messageId == id).also { if (it) messageId = null }
}

/** The reaction capsule's look: up to three emojis, overlapping, and the count. */
@Composable
internal fun ReactionCapsule(emojis: List<String>, total: Int, mine: Boolean, onClick: (() -> Unit)? = null) {
    val accent = AppTheme.accent
    val shape = RoundedCornerShape(50)
    val fill = if (AppTheme.dark) Color(0xFF2C2C2E) else Color.White
    Row(
        Modifier
            .shadow(5.dp, shape, ambientColor = Color.Black.copy(alpha = 0.22f), spotColor = Color.Black.copy(alpha = 0.22f))
            .clip(shape)
            .background(fill)
            .then(if (mine) Modifier.border(1.5.dp, accent, shape) else Modifier)
            .then(if (onClick != null) Modifier.clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClick) else Modifier)
            .padding(start = 7.dp, end = if (total > 1) 8.dp else 7.dp, top = 3.dp, bottom = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        emojis.forEachIndexed { i, e -> Text(e, fontSize = 15.sp, modifier = Modifier.offset(x = (-4 * i).dp)) }
        if (total > 1) {
            Text(
                formatCount(total),
                color = if (mine) accent else AppTheme.textPrimary.copy(alpha = 0.75f),
                fontSize = 12.sp, fontFamily = SFFontFamily, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.offset(x = (-4 * (emojis.size - 1) + 3).dp),
            )
        }
    }
}

/**
 * A message's reactions, as iOS Messages shows them: one small capsule at the
 * bubble's top corner, overlapping it. It fades and springs in when the first
 * reaction lands, bumps when one joins, and fades out when the last is taken
 * back; your own sends out a soft ring. One the menu just flew in is already
 * there, so it only rings.
 */
@Composable
fun BoxScope.ReactionBadge(
    messageId: String,
    reactions: Map<String, List<String>>,
    currentUser: String,
    isFromMe: Boolean,
    onToggle: (String) -> Unit,
) {
    val live = reactions.filterValues { it.isNotEmpty() }
    var last by remember { mutableStateOf(live) }
    if (live.isNotEmpty()) last = live
    val present = live.isNotEmpty()
    val vis = remember { Animatable(if (present) 1f else 0f) }
    val pop = remember { Animatable(1f) }
    val ring = remember { Animatable(1f) }
    val u = currentUser.lowercase()
    val shownMap = if (present) live else last
    val mine = shownMap.values.any { users -> users.any { it.lowercase() == u } }
    val key = live.entries.joinToString("|") { "${it.key}:${it.value.size}" }
    var seenKey by remember { mutableStateOf(key) }
    LaunchedEffect(key) {
        if (key == seenKey) return@LaunchedEffect   // as it was when first shown: no entrance
        val firstAppearance = seenKey.isEmpty()
        seenKey = key
        if (!present) { vis.animateTo(0f, tween(220)); return@LaunchedEffect }
        if (ReactionLanding.take(messageId)) {
            vis.snapTo(1f); pop.snapTo(1f)
        } else {
            if (firstAppearance) { pop.snapTo(0.4f); vis.animateTo(1f, tween(200)) } else pop.snapTo(0.8f)
        }
        if (mine) {
            ring.snapTo(0f)
            kotlinx.coroutines.coroutineScope {
                launch { ring.animateTo(1f, tween(620, easing = FastOutSlowInEasing)) }
                launch { pop.animateTo(1f, spring(dampingRatio = 0.45f, stiffness = Spring.StiffnessMediumLow)) }
            }
        } else pop.animateTo(1f, spring(dampingRatio = 0.45f, stiffness = Spring.StiffnessMediumLow))
    }
    if (shownMap.isEmpty() || (!present && vis.value == 0f)) return
    val emojis = shownMap.keys.take(3)
    val total = shownMap.values.sumOf { it.size }
    val accent = AppTheme.accent
    Box(
        Modifier
            .align(if (isFromMe) Alignment.TopStart else Alignment.TopEnd)
            .offset(x = if (isFromMe) (-10).dp else 10.dp, y = (-14).dp)
            .zIndex(2f)
            .graphicsLayer {
                val k = pop.value * (0.7f + 0.3f * vis.value)
                scaleX = k; scaleY = k
                alpha = vis.value
                transformOrigin = if (isFromMe) TransformOrigin(1f, 1f) else TransformOrigin(0f, 1f)
            },
        contentAlignment = Alignment.Center,
    ) {
        if (ring.value < 1f) {
            Canvas(Modifier.matchParentSize()) {
                val r = size.maxDimension * (0.5f + 0.8f * ring.value)
                drawCircle(accent.copy(alpha = (1f - ring.value) * 0.4f), radius = r, center = center)
            }
        }
        ReactionCapsule(emojis, total, mine) { onToggle(emojis.first()) }
    }
}
