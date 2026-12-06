package com.alline.chat

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.composed
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import com.alline.liquidglass.GlassBackdrop
import com.alline.liquidglass.GlassPress
import com.alline.liquidglass.GlassShape
import com.alline.liquidglass.GlassStyle
import com.alline.liquidglass.GlassStyles
import com.alline.liquidglass.GlassSurface
import com.alline.liquidglass.rememberGlassPress
import com.alline.liquidglass.rememberGlassState
import com.alline.liquidglass.components.onGlass
import com.alline.liquidglass.components.GlassIconButton
import com.alline.liquidglass.components.GlassTabBar
import com.alline.liquidglass.components.GlassTabBarDefaults
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.zIndex

/*
 * Chat folders on the Chats page.
 *
 *   Main · Requests · Unread · Favorite · (your folders…) · +
 *
 * Boxed, horizontally scrolling. "+" opens Select contacts; Next leads back to
 * the Chats page, blurred, with the new folder's box waiting for a name. A
 * long-press on one of your own folders edits, renames or deletes it.
 *
 * View-mode keys (what HomeScreen's `viewMode` holds): "Inbox" (Main),
 * "Requests", "Unread", "Favorite", or "folder:<id>".
 */

const val FOLDER_MAIN = "Inbox"
const val FOLDER_REQUESTS = "Requests"
const val FOLDER_UNREAD = "Unread"
const val FOLDER_FAVORITE = "Favorite"
fun folderKey(f: ChatFolder) = "folder:" + f.id

/** Order of every folder key, for sliding the right way between them. */
fun folderOrder(): List<String> =
    listOf(FOLDER_MAIN, FOLDER_REQUESTS, FOLDER_UNREAD, FOLDER_FAVORITE) + ChatOrganizer.folders.map(::folderKey)

private val BOX_SHAPE = RoundedCornerShape(16.dp)
private val BOX_HEIGHT = 40.dp

/**
 * The folders are a glass tab bar — the footer's own (LiquidBottomTabs →
 * GlassTabBar): the same lens, the same sliding indicator you can grab and
 * drag, the selected label seen through it in the accent. "+" sits beside it
 * as a round glass button, the way iOS puts search beside its tab bar.
 *
 * The bar takes every touch itself (a hold grabs the indicator), so a folder's
 * menu opens by tapping the folder you are already in.
 */
@Composable
fun FolderStrip(
    backdrop: GlassBackdrop,
    selected: String,
    requestsCount: Int,
    unreadCount: Int,
    onSelect: (String) -> Unit,
    onAdd: () -> Unit,
    onEditFolder: (ChatFolder) -> Unit,
    onRenameFolder: (ChatFolder) -> Unit,
    onTopInRoot: (Float) -> Unit,
    modifier: Modifier = Modifier,
    /** The pill's height (landscape uses a smaller one). */
    height: Dp = BAR_HEIGHT,
) {
    val BAR_HEIGHT = height
    val folders = ChatOrganizer.folders
    val keys = folderOrder()
    val labels = listOf("Main", "Requests", "Unread", "Favorite") + folders.map { it.name }
    val badges = listOf(0, requestsCount, unreadCount, 0) + folders.map { 0 }
    val index = keys.indexOf(selected).coerceAtLeast(0)
    var menuFor by remember { mutableStateOf<ChatFolder?>(null) }

    // Every label at its natural width: the bar fills the row when they fit,
    // and grows (scrolling sideways) when there are more folders than room.
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val labelStyle = TextStyle(fontSize = 14.sp, fontFamily = SFRoundedFontFamily, fontWeight = FontWeight.Bold)
    val natural = remember(labels, badges) {
        labels.indices.sumOf { i ->
            val w = with(density) { measurer.measure(labels[i], labelStyle).size.width.toDp() }
            (w + 26.dp + if (badges[i] > 0) 25.dp else 0.dp).value.toDouble()
        }.dp
    }

    // A fixed pill: the bar never moves and is never cut off. The folders
    // slide inside it, and only the indicator moves them — drag it towards
    // an edge and the hidden folders come in. A plain swipe does nothing.
    //
    // The pill is the footer's own glass (GlassStyles.Bar under the same
    // container colour GlassTabBar lays over its bar). The tab bar inside is
    // made clear — no glass of its own — so all that shows of it is its labels
    // and its indicator, clipped to the pill.
    val pillStyle = chatsBarGlass()
    val clearBar = remember {
        GlassStyle(
            blur = 0.dp, bevel = 0.dp, refraction = 0.dp, saturation = 1f, lift = 0f,
            innerShadow = 0.dp, innerShadowAlpha = 0f, highlight = 0f, rim = 0.dp, around = 0f,
            edge = 0f, shadowAlpha = 0f, lightTint = Color.Transparent, darkTint = Color.Transparent,
            fill = 0f, adaptive = false, fallbackLight = Color.Transparent, fallbackDark = Color.Transparent,
        )
    }

    BoxWithConstraints(
        modifier
            .fillMaxWidth()
            .onGloballyPositioned { onTopInRoot(it.positionInRoot().y) }
            .padding(horizontal = 16.dp)
    ) {
        val pillWidth = maxWidth - BAR_HEIGHT - 10.dp
        // No extra room at the ends: the indicator sits the footer's 4 dp from
        // the pill on every side, so it is concentric with it.
        val swell = 0.dp
        val barWidth = maxOf(pillWidth - swell * 2, natural + 16.dp)
        val scroll = rememberScrollState()
        val viewport = with(density) { pillWidth.toPx() }
        val margin = with(density) { 64.dp.toPx() }
        val step = with(density) { 3.dp.toPx() }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.width(pillWidth).height(BAR_HEIGHT)) {
                GlassSurface(backdrop = backdrop, modifier = Modifier.matchParentSize(), shape = GlassShape.Capsule, style = pillStyle)
                // Not clipped to the pill. The layer below reaches BLEED past the
                // pill on every side, so the held indicator swells out as the
                // footer's does — at the first and last folder too.
                //
                // Past the pill's ends there is normally nothing but padding; only
                // while the row is scrolled could a folder name slide out there.
                // So each end's overhang is shown only while the row sits at that
                // end, fading out over the first ENDS of scroll; and inside the
                // pill a 5 dp fade melts names into its ends instead of cutting
                // them flat.
                val endsPx = with(density) { ENDS.toPx() }
                val bleedPx = with(density) { BLEED_X.toPx() }
                val edgeFadePx = with(density) { 5.dp.toPx() }
                Box(
                    Modifier
                        .matchParentSize()
                        .bleed(BLEED_X, BLEED)
                        .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
                        .drawWithContent {
                            drawContent()
                            val w = size.width
                            // Only while sitting exactly at that end — scrolled at all,
                            // a name could be out there.
                            val atStart = if (scroll.value <= 0) 1f else 0f
                            val atEnd = if (scroll.value >= scroll.maxValue) 1f else 0f
                            val a = bleedPx / w
                            val f = edgeFadePx / w
                            drawRect(
                                Brush.horizontalGradient(
                                    0f to Color.Black.copy(alpha = atStart),
                                    a to Color.Black.copy(alpha = atStart),
                                    a + f to Color.Black,
                                    1f - a - f to Color.Black,
                                    1f - a to Color.Black.copy(alpha = atEnd),
                                    1f to Color.Black.copy(alpha = atEnd),
                                ),
                                blendMode = BlendMode.DstIn,
                            )
                        }
                        // Moved only by the indicator, never by a swipe.
                        .horizontalScroll(scroll, enabled = false)
                        .padding(horizontal = BLEED_X, vertical = BLEED)
                ) {
                    GlassTabBar(
                        count = keys.size,
                        selected = index,
                        onSelect = { i ->
                            val key = keys.getOrNull(i) ?: return@GlassTabBar
                            val folder = folders.firstOrNull { folderKey(it) == key }
                            if (key == selected && folder != null) menuFor = folder else onSelect(key)
                        },
                        backdrop = backdrop,
                        modifier = Modifier.width(barWidth),
                        accent = AppTheme.accent,
                        style = clearBar,
                        containerColor = Color.Transparent,
                        barHeight = BAR_HEIGHT,
                        // The pill under it is the glass; the bar is only labels and
                        // the indicator (its own glass showed as a grey slab when held).
                        barGlass = false,
                        // Holding grows the indicator only; the folders stay put.
                        holdGrow = false,
                        // The folders follow the indicator: once it comes within
                        // [margin] of the pill's end they slide along with it, a
                        // little per frame, so a held drag glides through them.
                        onIndicatorMoved = { centre ->
                            val x = centre - scroll.value
                            val delta = when {
                                x < margin -> x - margin
                                x > viewport - margin -> x - (viewport - margin)
                                else -> 0f
                            }
                            // Eased: a fraction of how deep it is into the edge zone, so
                            // the folders drift along rather than racing off.
                            if (delta != 0f) scroll.dispatchRawDelta((delta * 0.05f).coerceIn(-step, step))
                        },
                    ) { iconScale, interactive ->
                        CompositionLocalProvider(
                            LocalLiquidBottomTabScale provides iconScale,
                            LocalLiquidBottomTabInteractive provides interactive,
                        ) {
                            labels.forEachIndexed { i, label ->
                                LiquidBottomTab(onClick = { onSelect(keys[i]) }) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(label, style = labelStyle, color = AppTheme.textPrimary, maxLines = 1)
                                        if (badges[i] > 0) {
                                            Spacer(Modifier.width(6.dp))
                                            Box(
                                                Modifier
                                                    .defaultMinSize(minWidth = 19.dp)
                                                    .height(19.dp)
                                                    .clip(CircleShape)
                                                    .background(AppTheme.accent)
                                                    .padding(horizontal = 5.dp),
                                                contentAlignment = Alignment.Center,
                                            ) {
                                                Text(if (badges[i] > 99) "99+" else badges[i].toString(),
                                                    fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Color.White)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                FolderMenu(
                    expanded = menuFor != null,
                    onDismiss = { menuFor = null },
                    onEdit = { menuFor?.let(onEditFolder); menuFor = null },
                    onRename = { menuFor?.let(onRenameFolder); menuFor = null },
                    onDelete = {
                        menuFor?.let { f ->
                            if (selected == folderKey(f)) onSelect(FOLDER_MAIN)
                            ChatOrganizer.deleteFolder(f.id)
                        }
                        menuFor = null
                    },
                )
            }
            Spacer(Modifier.width(10.dp))
            GlassIconButton(
                onClick = onAdd,
                backdrop = backdrop,
                icon = AppIcons.Add,
                contentDescription = "New folder",
                size = BAR_HEIGHT,
                iconSize = 18.dp,
            )
        }
    }
}

private val BAR_HEIGHT = 48.dp

/**
 * The glass of the Chats page's bars — the folder pill and the search field —
 * the footer's own (GlassStyles.Bar under the container colour GlassTabBar
 * lays over its bar), keyed to the APP's dark mode rather than the system's.
 */
@Composable
fun chatsBarGlass(): GlassStyle {
    val dark = AppTheme.dark
    return remember(dark) {
        val container = if (dark) Color(0xFF2C2C2E).copy(alpha = (GlassTabBarDefaults.CONTAINER_ALPHA * 1.1f).coerceIn(0f, 1f))
            else Color(0xFFFAFAFA).copy(alpha = GlassTabBarDefaults.CONTAINER_ALPHA)
        // No drop shadow: it was cut off at the edge of the pill's drawing area
        // and read as a dark band beside it.
        GlassStyles.Bar.copy(lightTint = container, darkTint = container, adaptive = false, shadowAlpha = 0f)
    }
}
/** How far the held indicator may swell past the pill, top and bottom. */
private val BLEED = 18.dp
/** …and past its ends, at the first and last folder. */
private val BLEED_X = 20.dp
/** Scroll over which an end's overhang fades away as the row leaves that end. */
private val ENDS = 24.dp

/** Lays this out [x] wider each side and [y] taller top and bottom than its slot, in place. */
private fun Modifier.bleed(x: Dp, y: Dp): Modifier = layout { measurable, constraints ->
    val px = x.roundToPx()
    val py = y.roundToPx()
    val placeable = measurable.measure(
        constraints.copy(
            minWidth = constraints.minWidth + 2 * px,
            maxWidth = if (constraints.hasBoundedWidth) constraints.maxWidth + 2 * px else constraints.maxWidth,
            minHeight = constraints.minHeight + 2 * py,
            maxHeight = if (constraints.hasBoundedHeight) constraints.maxHeight + 2 * py else constraints.maxHeight,
        )
    )
    layout((placeable.width - 2 * px).coerceAtLeast(0), (placeable.height - 2 * py).coerceAtLeast(0)) {
        placeable.place(-px, -py)
    }
}

@Composable
private fun FolderMenu(expanded: Boolean, onDismiss: () -> Unit, onEdit: () -> Unit, onRename: () -> Unit, onDelete: () -> Unit) {
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(18.dp),
        containerColor = AppTheme.card,
    ) {
        @Composable
        fun item(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, danger: Boolean = false, onClick: () -> Unit) {
            val c = if (danger) Color(0xFFFF3B30) else AppTheme.textPrimary
            DropdownMenuItem(
                text = { Text(label, color = c, fontSize = 16.sp, fontFamily = SFFontFamily, fontWeight = FontWeight.Medium) },
                leadingIcon = { Icon(icon, null, tint = c, modifier = Modifier.size(18.dp)) },
                onClick = onClick,
            )
        }
        item("Edit chats", AppIcons.PersonAdd, onClick = onEdit)
        item("Rename", AppIcons.Edit, onClick = onRename)
        item("Delete folder", AppIcons.DeleteOutline, danger = true, onClick = onDelete)
    }
}

// ─── Select contacts ────────────────────────────────────────────────────────

/** Someone who can go in a folder: username, and the name to show. */
data class FolderCandidate(val username: String, val name: String)

/**
 * "Select contacts" — the New Group member picker (GroupCreate.kt), the same
 * sheet down to the pixel: grab handle, glass close and glass check in the
 * header, search, the chips of who is picked, the white picker card with its
 * round checks. Only the people differ (your contacts and chats, not the whole
 * directory) and one is enough. The glass check is Next.
 */
@Composable
fun SelectContactsSheet(
    candidates: List<FolderCandidate>,
    initial: Set<String>,
    masterBackdrop: GlassBackdrop,
    onClose: () -> Unit,
    onNext: (Set<String>) -> Unit,
) {
    val visibleState = remember { MutableTransitionState(false).apply { targetState = true } }
    var leaving by remember { mutableStateOf<(() -> Unit)?>(null) }
    fun close(then: () -> Unit) { leaving = then; visibleState.targetState = false }
    LaunchedEffect(visibleState.currentState, visibleState.targetState) {
        if (!visibleState.targetState && !visibleState.currentState) leaving?.invoke()
    }
    BackHandler { close(onClose) }

    val directory = remember(candidates) {
        candidates.map { UserInfo(id = it.username, username = it.username, avatar = ProfileCache.avatar(it.username), name = it.name) }
    }
    var query by remember { mutableStateOf("") }
    val selected = remember {
        mutableStateMapOf<String, UserInfo>().apply {
            for (u in directory) if (u.username.lowercase() in initial) put(u.username.lowercase(), u)
        }
    }
    val visibleUsers = remember(query, directory) {
        val q = query.trim().lowercase().removePrefix("@")
        if (q.isEmpty()) directory
        else directory.filter { it.username.lowercase().contains(q) || (it.name ?: "").lowercase().contains(q) }
    }

    Box(modifier = Modifier.fillMaxSize().zIndex(50f)) {
        // Scrim.
        AnimatedVisibility(visibleState = visibleState, enter = fadeIn(tween(220)), exit = fadeOut(tween(180))) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.28f))
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { close(onClose) }
            )
        }

        // The sheet.
        AnimatedVisibility(
            visibleState = visibleState,
            modifier = Modifier.align(Alignment.BottomCenter),
            enter = slideInVertically(tween(320)) { it },
            exit = slideOutVertically(tween(260)) { it }
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .fillMaxHeight(0.94f)
                    .clip(RoundedCornerShape(topStart = 30.dp, topEnd = 30.dp))
                    .background(AppTheme.screenBg)
                    .navigationBarsPadding()
            ) {
                // Grab handle.
                Box(
                    modifier = Modifier
                        .padding(top = 10.dp)
                        .align(Alignment.CenterHorizontally)
                        .size(width = 38.dp, height = 5.dp)
                        .clip(CircleShape)
                        .background(AppTheme.textPrimary.copy(alpha = 0.18f))
                )

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .pageHeaderBackground()
                        .padding(start = 14.dp, end = 14.dp, top = 12.dp, bottom = 16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    GlassIconButton(
                        onClick = { close(onClose) },
                        backdrop = masterBackdrop,
                        icon = AppIcons.Close,
                        contentDescription = null,
                        size = 42.dp,
                        iconSize = 18.dp
                    )
                    Text(
                        "Select contacts",
                        color = AppTheme.textPrimary, fontSize = 22.sp,
                        fontFamily = SFFontFamily, fontWeight = FontWeight.ExtraBold,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.weight(1f)
                    )
                    val canAdvance = selected.isNotEmpty()
                    GlassIconButton(
                        onClick = {
                            if (!canAdvance) return@GlassIconButton
                            val picked = selected.keys.toSet()
                            close { onNext(picked) }
                        },
                        backdrop = masterBackdrop,
                        icon = AppIcons.Check,
                        contentDescription = null,
                        style = if (canAdvance) GlassStyles.tinted(AppTheme.accent) else GlassStyles.Regular,
                        size = 42.dp,
                        iconSize = 20.dp,
                        enabled = canAdvance
                    )
                }

                StepMembers(visibleUsers, selected, query, { query = it }, hint = "Pick the people in this folder")
            }
        }
    }
}

// ─── Name your folder ───────────────────────────────────────────────────────

/**
 * The naming step: the Chats page stays behind, blurred (HomeScreen blurs it),
 * and the new folder's box sits exactly where it will live in the strip — an
 * input, waiting for a name. Done creates it; a tap outside goes back.
 */
@Composable
fun NameFolderOverlay(
    stripTop: Dp,
    initialName: String,
    onDone: (String) -> Unit,
    onCancel: () -> Unit,
) {
    var name by remember { mutableStateOf(initialName) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    BackHandler { onCancel() }
    val ready = name.isNotBlank()

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = if (AppTheme.dark) 0.35f else 0.18f))
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onCancel)
    ) {
        Column(
            Modifier
                .padding(top = (stripTop - 34.dp).coerceAtLeast(0.dp), start = 20.dp, end = 20.dp)
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { }
        ) {
            Text(
                "Name your folder",
                fontSize = 15.sp,
                fontFamily = SFRoundedFontFamily,
                fontWeight = FontWeight.Bold,
                color = AppTheme.textPrimary,
                modifier = Modifier.padding(start = 4.dp, bottom = 10.dp),
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                // The folder box itself, as an input — selected-folder glass.
                Box(
                    Modifier
                        .height(BOX_HEIGHT)
                        .widthIn(min = 150.dp, max = 260.dp)
                        .clip(CircleShape)
                        .background(AppTheme.accent)
                        .padding(horizontal = 18.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    if (name.isEmpty()) {
                        Text("Folder name", color = Color.White.copy(alpha = 0.6f), fontSize = 15.sp,
                            fontFamily = SFRoundedFontFamily, fontWeight = FontWeight.Bold)
                    }
                    BasicTextField(
                        value = name,
                        onValueChange = { name = it.take(ChatOrganizer.MAX_FOLDER_NAME) },
                        singleLine = true,
                        textStyle = TextStyle(color = Color.White, fontSize = 15.sp, fontFamily = SFRoundedFontFamily, fontWeight = FontWeight.Bold),
                        cursorBrush = SolidColor(Color.White),
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { if (ready) onDone(name.trim()) }),
                        modifier = Modifier.width(IntrinsicSize.Min).widthIn(min = 118.dp).focusRequester(focus),
                    )
                }
                Spacer(Modifier.width(10.dp))
                // Done.
                Box(
                    Modifier
                        .size(BOX_HEIGHT)
                        .clip(CircleShape)
                        .background(if (ready) AppTheme.accent else AppTheme.card)
                        .clickable(enabled = ready) { onDone(name.trim()) },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(AppIcons.Check, "Create folder", tint = if (ready) Color.White else AppTheme.textSecondary, modifier = Modifier.size(16.dp))
                }
            }
        }
    }
}

/** Where the folder flow is: choosing people, or naming the folder. */
sealed class FolderFlow {
    /** [editing] is the folder being changed, or null for a new one. */
    data class Selecting(val editing: ChatFolder?) : FolderFlow()
    data class Naming(val editing: ChatFolder?, val members: Set<String>) : FolderFlow()
}


/**
 * Landscape: the page's title, small and centred at the very top over a fade —
 * the pinned header every Settings page has.
 */
@Composable
fun BoxScope.LandscapePageTitle(title: String) {
    Box(
        Modifier
            .align(Alignment.TopCenter)
            .fillMaxWidth()
            .pageHeaderBackground()
            .statusBarsPadding()
            .padding(top = 10.dp, bottom = 16.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            title,
            fontSize = 22.sp,
            fontFamily = SFFontFamily,
            fontWeight = FontWeight.ExtraBold,
            color = AppTheme.textPrimary,
            letterSpacing = (-0.5).sp,
        )
    }
}

/**
 * Landscape: the folders as a rail down the LEFT edge, mirroring the footer's
 * rail on the right, with "+" above it. Built as the portrait pill is, turned
 * on its side: a fixed glass pill of at most [maxLength] that never moves, the
 * folder names sliding inside it, moved only by the indicator (drag it towards
 * an end and the hidden folders come in). Holding grows the indicator only.
 * Tapping the folder you are already in opens its menu.
 */
@Composable
fun FolderRail(
    backdrop: GlassBackdrop,
    selected: String,
    requestsCount: Int,
    unreadCount: Int,
    onSelect: (String) -> Unit,
    onAdd: () -> Unit,
    onEditFolder: (ChatFolder) -> Unit,
    onRenameFolder: (ChatFolder) -> Unit,
    maxLength: Dp,
    modifier: Modifier = Modifier,
) {
    val folders = ChatOrganizer.folders
    val keys = folderOrder()
    val labels = listOf("Main", "Requests", "Unread", "Favorite") + folders.map { it.name }
    val badges = listOf(0, requestsCount, unreadCount, 0) + folders.map { 0 }
    val index = keys.indexOf(selected).coerceAtLeast(0)
    var menuFor by remember { mutableStateOf<ChatFolder?>(null) }
    val density = LocalDensity.current

    val pillStyle = chatsBarGlass()
    val clearBar = remember {
        GlassStyle(
            blur = 0.dp, bevel = 0.dp, refraction = 0.dp, saturation = 1f, lift = 0f,
            innerShadow = 0.dp, innerShadowAlpha = 0f, highlight = 0f, rim = 0.dp, around = 0f,
            edge = 0f, shadowAlpha = 0f, lightTint = Color.Transparent, darkTint = Color.Transparent,
            fill = 0f, adaptive = false, fallbackLight = Color.Transparent, fallbackDark = Color.Transparent,
        )
    }

    // Each folder a fixed slot; the pill holds as many as fit in [maxLength].
    val slot = 48.dp
    val barLength = slot * keys.size
    val pillLength = minOf(maxLength, barLength)
    val scroll = rememberScrollState()
    val viewport = with(density) { pillLength.toPx() }
    // Only right at the pill's end does the rail start to follow, and gently.
    val margin = with(density) { 40.dp.toPx() }
    val step = with(density) { 1.5.dp.toPx() }
    val pillTop = remember { mutableFloatStateOf(0f) }
    val inset = with(density) { 6.dp.toPx() }

    Column(
        modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        GlassIconButton(
            onClick = onAdd,
            backdrop = backdrop,
            icon = AppIcons.Add,
            contentDescription = "New folder",
            size = 46.dp,
            iconSize = 22.dp,
        )
        Box(
            Modifier
                .width(RAIL_WIDTH)
                .height(pillLength)
                .onGloballyPositioned { pillTop.floatValue = it.positionInRoot().y }
        ) {
            GlassSurface(backdrop = backdrop, modifier = Modifier.matchParentSize(), shape = GlassShape.Capsule, style = pillStyle)
            // The scrolling area reaches past the pill on every side, so the held
            // indicator swells out freely. No layer masks it: each folder name
            // fades by its OWN position instead (keptInPill below), so names can
            // never show outside the pill while the indicator is left alone.
            Box(
                Modifier
                    .matchParentSize()
                    .bleed(BLEED, BLEED_X)
                    // Moved only by the indicator, never by a swipe.
                    .verticalScroll(scroll, enabled = false)
                    .padding(horizontal = BLEED, vertical = BLEED_X)
            ) {
                GlassTabBar(
                    count = keys.size,
                    selected = index,
                    onSelect = { i ->
                        val key = keys.getOrNull(i) ?: return@GlassTabBar
                        val folder = folders.firstOrNull { folderKey(it) == key }
                        if (key == selected && folder != null) menuFor = folder else onSelect(key)
                    },
                    backdrop = backdrop,
                    modifier = Modifier.height(maxOf(barLength, pillLength)),
                    accent = AppTheme.accent,
                    style = clearBar,
                    containerColor = Color.Transparent,
                    barHeight = RAIL_WIDTH,
                    barGlass = false,
                    vertical = true,
                    holdGrow = false,
                    // The folders follow the indicator towards either end.
                    onIndicatorMoved = { centre ->
                        val y = centre - scroll.value
                        val delta = when {
                            y < margin -> y - margin
                            y > viewport - margin -> y - (viewport - margin)
                            else -> 0f
                        }
                        // Eased: a fraction of how deep it is into the edge zone, so
                        // the folders drift along rather than racing off.
                        if (delta != 0f) scroll.dispatchRawDelta((delta * 0.05f).coerceIn(-step, step))
                    },
                ) { iconScale, interactive ->
                    CompositionLocalProvider(
                        LocalLiquidBottomTabScale provides iconScale,
                        LocalLiquidBottomTabInteractive provides interactive,
                    ) {
                        keys.forEachIndexed { i, key ->
                            LiquidBottomTab(onClick = { onSelect(key) }) {
                                Text(
                                    labels[i],
                                    fontSize = 11.sp,
                                    fontFamily = SFRoundedFontFamily,
                                    fontWeight = FontWeight.Bold,
                                    color = AppTheme.textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier
                                        .widthIn(max = 54.dp)
                                        .keptInPill({ pillTop.floatValue + inset }, viewport - 2 * inset),
                                )
                                if (badges[i] > 0) {
                                    Box(
                                        Modifier
                                            .padding(top = 2.dp)
                                            .defaultMinSize(minWidth = 15.dp)
                                            .height(15.dp)
                                            .clip(CircleShape)
                                            .background(AppTheme.accent)
                                            .padding(horizontal = 4.dp),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text(if (badges[i] > 99) "99+" else badges[i].toString(),
                                            fontSize = 9.sp, fontWeight = FontWeight.Bold, color = Color.White)
                                    }
                                }
                            }
                        }
                    }
                }
            }
            FolderMenu(
                expanded = menuFor != null,
                onDismiss = { menuFor = null },
                onEdit = { menuFor?.let(onEditFolder); menuFor = null },
                onRename = { menuFor?.let(onRenameFolder); menuFor = null },
                onDelete = {
                    menuFor?.let { f ->
                        if (selected == folderKey(f)) onSelect(FOLDER_MAIN)
                        ChatOrganizer.deleteFolder(f.id)
                    }
                    menuFor = null
                },
            )
        }
    }
}

/** The landscape rails' width — the footer's 64 dp. */
private val RAIL_WIDTH = 64.dp


/**
 * Fades this (a folder name) as it slides past either end of a pill whose
 * inside runs from [top] (root px) for [length] px: fully visible inside, gone
 * once half of it is out. Measured per name, so nothing else is touched.
 */
private fun Modifier.keptInPill(top: () -> Float, length: Float): Modifier = composed {
    val y = remember { mutableFloatStateOf(Float.NaN) }
    val h = remember { mutableFloatStateOf(0f) }
    this
        .onGloballyPositioned {
            y.floatValue = it.positionInRoot().y
            h.floatValue = it.size.height.toFloat()
        }
        .graphicsLayer {
            val t = y.floatValue
            if (t.isNaN() || h.floatValue <= 0f) return@graphicsLayer
            val start = t - top()
            val end = start + h.floatValue
            val out = maxOf(0f, -start) + maxOf(0f, end - length)
            alpha = (1f - out / (h.floatValue * 0.5f)).coerceIn(0f, 1f)
        }
}
