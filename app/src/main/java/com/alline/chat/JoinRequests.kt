package com.alline.chat

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.compose.ui.zIndex
import com.alline.liquidglass.GlassBackdrop
import kotlinx.coroutines.delay
import com.alline.liquidglass.GlassShape
import com.alline.liquidglass.glass
import com.alline.liquidglass.rememberGlassState

// ─────────────────────────────────────────────────────────────────────────
//  Join requests — people asking to join a group through its invite link
//  while "Require approval to join" is on. Only the owner ever sees these.
//
//  • JoinRequestCard: the box pinned under the chat header. One request gets
//    its own Approve / Reject; several collapse into overlapping avatars and
//    a Manage button.
//  • JoinRequestsManageDialog: the Manage popup — pick people with round
//    checkmarks, then Approve or Decline them together.
// ─────────────────────────────────────────────────────────────────────────

private val RejectRed = Color(0xFFFF3B30)

/** How long a settled row takes to fade and fold away. */
private const val LEAVE_MS = 320

/**
 * The in-chat "New join request" box. Animates in when the first request
 * arrives, morphs between the single and multiple layouts, and animates out
 * once the last one is settled.
 */
@Composable
fun JoinRequestCard(
    requests: List<NetworkModule.MemberRequest>,
    backdrop: GlassBackdrop,
    onApprove: (NetworkModule.MemberRequest) -> Unit,
    onReject: (NetworkModule.MemberRequest) -> Unit,
    onManage: () -> Unit,
    modifier: Modifier = Modifier
) {
    // Latch the last non-empty list so the card leaves showing what it held,
    // instead of blanking out a frame before its exit animation runs.
    var shown by remember { mutableStateOf(requests) }
    if (requests.isNotEmpty() && requests != shown) shown = requests

    AnimatedVisibility(
        visible = requests.isNotEmpty(),
        enter = fadeIn(tween(240)) + expandVertically(tween(300, easing = FastOutSlowInEasing)) +
            scaleIn(tween(280), initialScale = 0.94f),
        exit = fadeOut(tween(200)) + shrinkVertically(tween(280, easing = FastOutSlowInEasing)) +
            scaleOut(tween(220), targetScale = 0.94f),
        modifier = modifier
    ) {
        val list = shown
        val many = list.size > 1
        val shape = RoundedCornerShape(26.dp)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 6.dp)
                .glass(backdrop, rememberGlassState(backdrop), GlassShape.rounded(26.dp))
                .animateContentSize(tween(280, easing = FastOutSlowInEasing))
                .padding(14.dp)
        ) {
            // ── Title ──
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(22.dp)
                        .clip(CircleShape)
                        .background(AppTheme.accent.copy(alpha = 0.16f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(AppIcons.PersonAdd, null, tint = AppTheme.accent, modifier = Modifier.size(13.dp))
                }
                Spacer(Modifier.width(8.dp))
                FadeText(
                    text = if (many) "New join requests" else "New join request",
                    fontSize = 13.sp,
                    weight = FontWeight.Bold,
                    color = AppTheme.textPrimary.copy(alpha = 0.6f)
                )
            }

            Spacer(Modifier.height(12.dp))

            // ── Who ──
            Row(verticalAlignment = Alignment.CenterVertically) {
                AvatarStack(list, avatarSize = 42.dp)
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    FadeText(
                        text = requesterSummary(list),
                        fontSize = 15.sp,
                        weight = FontWeight.Bold,
                        color = AppTheme.textPrimary
                    )
                    Spacer(Modifier.height(2.dp))
                    FadeText(
                        text = if (many) "want to join this group"
                        else "@${list.firstOrNull()?.username.orEmpty()} wants to join",
                        fontSize = 13.sp,
                        weight = FontWeight.Medium,
                        color = AppTheme.textPrimary.copy(alpha = 0.5f)
                    )
                }
            }

            Spacer(Modifier.height(14.dp))

            // ── Actions: Approve / Reject for one, Manage for several ──
            AnimatedContent(
                targetState = many,
                transitionSpec = {
                    (fadeIn(tween(220, delayMillis = 60)) + scaleIn(tween(240), initialScale = 0.96f)) togetherWith
                        fadeOut(tween(140)) using SizeTransform(clip = false)
                },
                label = "joinRequestActions"
            ) { isMany ->
                if (isMany) {
                    CardButton(
                        label = "Manage",
                        bg = AppTheme.accent,
                        fg = Color.White,
                        modifier = Modifier.fillMaxWidth(),
                        onClick = onManage
                    )
                } else {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CardButton(
                            label = "Reject",
                            bg = RejectRed.copy(alpha = 0.12f),
                            fg = RejectRed,
                            modifier = Modifier.weight(1f),
                            onClick = { list.firstOrNull()?.let(onReject) }
                        )
                        CardButton(
                            label = "Approve",
                            bg = AppTheme.accent,
                            fg = Color.White,
                            modifier = Modifier.weight(1f),
                            onClick = { list.firstOrNull()?.let(onApprove) }
                        )
                    }
                }
            }
        }
    }
}

/** "Alice", "Alice and Bob", "Alice, Bob and Carol", "Alice, Bob and 3 others". */
private fun requesterSummary(list: List<NetworkModule.MemberRequest>): String {
    val names = list.map { it.displayName }
    return when (names.size) {
        0 -> ""
        1 -> names[0]
        2 -> "${names[0]} and ${names[1]}"
        3 -> "${names[0]}, ${names[1]} and ${names[2]}"
        else -> "${names[0]}, ${names[1]} and ${names.size - 2} others"
    }
}

/**
 * Up to three overlapping avatars, then a "+N" chip for the rest. Each avatar
 * pops in when it joins the stack and slides into place when one ahead of it
 * leaves, so the stack never jumps.
 */
@Composable
private fun AvatarStack(list: List<NetworkModule.MemberRequest>, avatarSize: Dp) {
    val visible = list.take(3)
    val extra = list.size - visible.size
    val step = avatarSize * 0.62f  // ~38% overlap
    val stackWidth by animateDpAsState(
        targetValue = avatarSize + step * (visible.size - 1).coerceAtLeast(0),
        animationSpec = spring(dampingRatio = 0.8f, stiffness = Spring.StiffnessMediumLow),
        label = "stackWidth"
    )
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(modifier = Modifier.width(stackWidth).height(avatarSize)) {
            visible.forEachIndexed { i, r ->
                key(r.username) {
                    val x by animateDpAsState(
                        targetValue = step * i,
                        animationSpec = spring(dampingRatio = 0.8f, stiffness = Spring.StiffnessMediumLow),
                        label = "avatarX"
                    )
                    val pop = remember { androidx.compose.animation.core.Animatable(0f) }
                    LaunchedEffect(Unit) {
                        pop.animateTo(1f, spring(dampingRatio = 0.6f, stiffness = Spring.StiffnessMediumLow))
                    }
                    LiquidAvatar(
                        name = r.displayName,
                        avatarUrl = r.avatar,
                        fontSize = (avatarSize.value * 0.4f).sp,
                        modifier = Modifier
                            .zIndex((visible.size - i).toFloat())  // first on top
                            .offset(x = x)
                            .graphicsLayer {
                                scaleX = 0.6f + 0.4f * pop.value
                                scaleY = 0.6f + 0.4f * pop.value
                                alpha = pop.value.coerceIn(0f, 1f)
                            }
                            .size(avatarSize)
                            .border(2.dp, AppTheme.card, CircleShape)
                    )
                }
            }
        }
        AnimatedVisibility(
            visible = extra > 0,
            enter = fadeIn(tween(200)) + scaleIn(tween(240), initialScale = 0.7f),
            exit = fadeOut(tween(160)) + scaleOut(tween(180), targetScale = 0.7f)
        ) {
            var lastExtra by remember { mutableIntStateOf(extra) }
            if (extra > 0) lastExtra = extra
            Row {
                Spacer(Modifier.width(6.dp))
                Box(
                    modifier = Modifier
                        .height(26.dp)
                        .clip(RoundedCornerShape(percent = 50))
                        .background(AppTheme.textPrimary.copy(alpha = 0.10f))
                        .padding(horizontal = 9.dp),
                    contentAlignment = Alignment.Center
                ) {
                    AnimatedContent(
                        targetState = lastExtra,
                        transitionSpec = {
                            val up = targetState > initialState
                            (slideInVertically(tween(220)) { if (up) it else -it } + fadeIn(tween(220))) togetherWith
                                (slideOutVertically(tween(220)) { if (up) -it else it } + fadeOut(tween(180)))
                        },
                        label = "extraCount"
                    ) { n ->
                        Text(
                            "+$n",
                            color = AppTheme.textPrimary.copy(alpha = 0.75f),
                            fontSize = 13.sp,
                            fontFamily = SFRoundedFontFamily,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }
    }
}

/** Text that crossfades when its content changes instead of snapping. */
@Composable
private fun FadeText(text: String, fontSize: androidx.compose.ui.unit.TextUnit, weight: FontWeight, color: Color) {
    AnimatedContent(
        targetState = text,
        transitionSpec = { fadeIn(tween(220)) togetherWith fadeOut(tween(160)) using SizeTransform(clip = false) },
        label = "fadeText"
    ) { t ->
        Text(
            t,
            color = color,
            fontSize = fontSize,
            fontFamily = SFFontFamily,
            fontWeight = weight,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun CardButton(label: String, bg: Color, fg: Color, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(
        modifier = modifier
            .height(40.dp)
            .clip(RoundedCornerShape(percent = 50))
            .background(bg)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        Text(label, color = fg, fontSize = 15.sp, fontFamily = SFRoundedFontFamily, fontWeight = FontWeight.Bold)
    }
}

/**
 * The Manage popup. Everyone who asked to join, each with a round checkmark;
 * picking anyone slides up Approve / Decline at the bottom. Settled people
 * fade and fold out of the list right away, and the popup closes itself once
 * nobody is left.
 *
 * [onDecide] gets the usernames, approve (true) or decline (false), and a
 * callback to report whether the server took it — on failure the rows fade
 * back in so nothing silently disappears.
 */
@Composable
fun JoinRequestsManageDialog(
    requests: List<NetworkModule.MemberRequest>,
    onDecide: (usernames: List<String>, approve: Boolean, done: (Boolean) -> Unit) -> Unit,
    onDismiss: () -> Unit
) {
    // Drives both the scrim fade and the card's scale-in/out. Closing runs the
    // exit animation first and only then removes the Dialog window.
    val shown = remember { MutableTransitionState(false) }
    var closing by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { shown.targetState = true }
    val close = {
        closing = true
        shown.targetState = false
    }
    LaunchedEffect(shown.currentState, shown.isIdle, closing) {
        if (closing && shown.isIdle && !shown.currentState) onDismiss()
    }

    var selected by remember { mutableStateOf(setOf<String>()) }
    var leaving by remember { mutableStateOf(setOf<String>()) }
    // Forget selections/leavers for people who are no longer in the list.
    LaunchedEffect(requests) {
        val names = requests.map { it.username }.toSet()
        selected = selected intersect names
        leaving = leaving intersect names
    }
    val remaining = requests.filter { it.username !in leaving }
    // Everyone settled: let the last row finish leaving, then close.
    LaunchedEffect(remaining.isEmpty()) {
        if (remaining.isEmpty() && !closing) {
            delay(LEAVE_MS + 120L)
            close()
        }
    }

    val decide: (Boolean) -> Unit = { approve ->
        val targets = selected.toList()
        if (targets.isNotEmpty()) {
            leaving = leaving + targets
            selected = emptySet()
            onDecide(targets, approve) { ok -> if (!ok) leaving = leaving - targets.toSet() }
        }
    }

    Dialog(
        onDismissRequest = { close() },
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
    ) {
        // We draw our own animated scrim, so turn the window's instant dim off.
        val window = (LocalView.current.parent as? DialogWindowProvider)?.window
        SideEffect { window?.setDimAmount(0f) }

        AnimatedVisibility(
            visibleState = shown,
            enter = fadeIn(tween(220)),
            exit = fadeOut(tween(200))
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.42f))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = { close() }
                    ),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    modifier = Modifier
                        .animateEnterExit(
                            enter = scaleIn(spring(dampingRatio = 0.78f, stiffness = 420f), initialScale = 0.88f) +
                                slideInVertically(tween(260)) { it / 14 },
                            exit = scaleOut(tween(200), targetScale = 0.92f) +
                                slideOutVertically(tween(200)) { it / 18 }
                        )
                        .padding(horizontal = 24.dp)
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(30.dp))
                        .background(AppTheme.card)
                        // Swallow taps so touching the card doesn't hit the scrim.
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = {}
                        )
                        .animateContentSize(tween(260, easing = FastOutSlowInEasing))
                        .padding(top = 20.dp, bottom = 16.dp)
                ) {
                    // ── Header ──
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                "Join requests",
                                color = AppTheme.textPrimary,
                                fontSize = 20.sp,
                                fontFamily = SFFontFamily,
                                fontWeight = FontWeight.ExtraBold
                            )
                            FadeText(
                                text = when (remaining.size) {
                                    0 -> "All caught up"
                                    1 -> "1 person wants to join"
                                    else -> "${remaining.size} people want to join"
                                },
                                fontSize = 13.sp,
                                weight = FontWeight.Medium,
                                color = AppTheme.textPrimary.copy(alpha = 0.5f)
                            )
                        }
                        val allSelected = remaining.isNotEmpty() && selected.size == remaining.size
                        AnimatedVisibility(
                            visible = remaining.size > 1,
                            enter = fadeIn(tween(200)),
                            exit = fadeOut(tween(160))
                        ) {
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(percent = 50))
                                    .clickable(
                                        interactionSource = remember { MutableInteractionSource() },
                                        indication = null,
                                        onClick = {
                                            selected = if (allSelected) emptySet()
                                            else remaining.map { it.username }.toSet()
                                        }
                                    )
                                    .padding(horizontal = 6.dp, vertical = 6.dp)
                            ) {
                                FadeText(
                                    text = if (allSelected) "Deselect all" else "Select all",
                                    fontSize = 14.sp,
                                    weight = FontWeight.SemiBold,
                                    color = AppTheme.accent
                                )
                            }
                        }
                    }

                    Spacer(Modifier.height(10.dp))

                    // ── People ──
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 380.dp)
                            .verticalScroll(rememberScrollState())
                    ) {
                        requests.forEach { r ->
                            key(r.username) {
                                // Starts hidden so rows that arrive while the
                                // popup is open fade in rather than pop.
                                val vis = remember { MutableTransitionState(false) }
                                val stay = r.username !in leaving
                                SideEffect { vis.targetState = stay }
                                AnimatedVisibility(
                                    visibleState = vis,
                                    enter = fadeIn(tween(240)) + expandVertically(tween(280, easing = FastOutSlowInEasing)),
                                    exit = fadeOut(tween(LEAVE_MS - 60)) +
                                        shrinkVertically(tween(LEAVE_MS, easing = FastOutSlowInEasing)) +
                                        scaleOut(tween(LEAVE_MS), targetScale = 0.96f)
                                ) {
                                    RequestRow(
                                        request = r,
                                        checked = r.username in selected,
                                        onToggle = {
                                            selected = if (r.username in selected) selected - r.username
                                            else selected + r.username
                                        }
                                    )
                                }
                            }
                        }
                    }

                    // ── Bottom actions (only while someone is picked) ──
                    AnimatedVisibility(
                        visible = selected.isNotEmpty(),
                        enter = fadeIn(tween(220)) + expandVertically(tween(260, easing = FastOutSlowInEasing)) +
                            slideInVertically(tween(260)) { it / 2 },
                        exit = fadeOut(tween(160)) + shrinkVertically(tween(220, easing = FastOutSlowInEasing)) +
                            slideOutVertically(tween(220)) { it / 2 }
                    ) {
                        var lastCount by remember { mutableIntStateOf(selected.size) }
                        if (selected.isNotEmpty()) lastCount = selected.size
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 20.dp, end = 20.dp, top = 12.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            CountButton(
                                label = "Decline",
                                count = lastCount,
                                bg = RejectRed.copy(alpha = 0.12f),
                                fg = RejectRed,
                                modifier = Modifier.weight(1f),
                                onClick = { decide(false) }
                            )
                            CountButton(
                                label = "Approve",
                                count = lastCount,
                                bg = AppTheme.accent,
                                fg = Color.White,
                                modifier = Modifier.weight(1f),
                                onClick = { decide(true) }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RequestRow(
    request: NetworkModule.MemberRequest,
    checked: Boolean,
    onToggle: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onToggle
            )
            .padding(horizontal = 20.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        LiquidAvatar(
            name = request.displayName,
            avatarUrl = request.avatar,
            fontSize = 18.sp,
            modifier = Modifier.size(46.dp)
        )
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                request.displayName,
                color = AppTheme.textPrimary,
                fontSize = 16.sp,
                fontFamily = SFFontFamily,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                "@${request.username}",
                color = AppTheme.textPrimary.copy(alpha = 0.45f),
                fontSize = 13.sp,
                fontFamily = SFFontFamily,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(Modifier.width(10.dp))
        RoundCheck(checked)
    }
}

/** Round checkmark: an empty ring that fills with the accent and pops a tick. */
@Composable
private fun RoundCheck(checked: Boolean) {
    val fill by animateColorAsState(
        targetValue = if (checked) AppTheme.accent else Color.Transparent,
        animationSpec = tween(200),
        label = "checkFill"
    )
    val ring by animateColorAsState(
        targetValue = if (checked) AppTheme.accent else AppTheme.textPrimary.copy(alpha = 0.25f),
        animationSpec = tween(200),
        label = "checkRing"
    )
    val tick by animateFloatAsState(
        targetValue = if (checked) 1f else 0f,
        animationSpec = spring(dampingRatio = 0.5f, stiffness = Spring.StiffnessMedium),
        label = "checkTick"
    )
    Box(
        modifier = Modifier
            .size(26.dp)
            .clip(CircleShape)
            .background(fill)
            .border(2.dp, ring, CircleShape),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            AppIcons.Check,
            contentDescription = if (checked) "Selected" else null,
            tint = Color.White,
            modifier = Modifier
                .size(15.dp)
                .graphicsLayer {
                    scaleX = tick
                    scaleY = tick
                    alpha = tick.coerceIn(0f, 1f)
                }
        )
    }
}

@Composable
private fun CountButton(
    label: String,
    count: Int,
    bg: Color,
    fg: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Box(
        modifier = modifier
            .height(50.dp)
            .clip(RoundedCornerShape(percent = 50))
            .background(bg)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, color = fg, fontSize = 16.sp, fontFamily = SFRoundedFontFamily, fontWeight = FontWeight.Bold)
            Spacer(Modifier.width(6.dp))
            AnimatedContent(
                targetState = count,
                transitionSpec = {
                    val up = targetState > initialState
                    (slideInVertically(tween(200)) { if (up) it else -it } + fadeIn(tween(200))) togetherWith
                        (slideOutVertically(tween(200)) { if (up) -it else it } + fadeOut(tween(160)))
                },
                label = "countButton"
            ) { n ->
                Text(
                    "$n",
                    color = fg.copy(alpha = 0.75f),
                    fontSize = 16.sp,
                    fontFamily = SFRoundedFontFamily,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}
