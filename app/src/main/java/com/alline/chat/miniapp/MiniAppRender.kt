package com.alline.chat.miniapp

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.alline.chat.profileAura
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.zIndex
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.alline.chat.AppIcons
import com.alline.chat.AppTheme
import com.alline.chat.LiquidBottomTab
import com.alline.chat.LiquidBottomTabs
import com.alline.chat.SFFontFamily
import com.alline.chat.SFRoundedFontFamily
import com.alline.liquidglass.GlassBackdrop
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.getValue
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.alline.liquidglass.components.GlassIconButton
import com.alline.liquidglass.GlassStyles
import com.alline.liquidglass.LocalGlassContentColor
import com.alline.liquidglass.components.GlassButton

/**
 * The Android renderer for Alline Mini Apps — real Jetpack Compose.
 *
 * A Mini App names a registry tag; this file decides what that means on Android. The
 * app never supplies markup, never gets a view handle, and never chooses a colour,
 * radius or font — so an Alline redesign lands here once and reaches every published
 * Mini App for free.
 *
 * Everything is drawn with Alline's own theme and typefaces, which is the entire
 * point of going native: real Compose scrolling, real text rendering, real ripples
 * and real sheets, instead of a WebView that looks right and moves wrong.
 */

/** One Alline spacing unit. Every gap a Mini App asks for is a multiple of this, so
 *  rhythm stays Alline's decision rather than each developer's. */
private val UNIT = 4.dp

/** Clamped so a Mini App cannot push content off-screen with an absurd gap. */
private fun spacing(units: Int?): Dp = UNIT * (units ?: 2).coerceIn(0, 24)

/** Reported back to the host when the user interacts. */
typealias MiniAppEvent = (nodeId: Int, event: String, payload: Map<String, Any?>) -> Unit

/**
 * The layer Mini App glass controls refract.
 *
 * A CompositionLocal rather than a parameter threaded through every Render* function:
 * only two components currently need it, and a dozen extra signatures would be pure
 * noise. The provided layer is always a SIBLING BELOW the content, never the content
 * itself — a glass control sampling the layer it lives in is a render-tree cycle and
 * crashes.
 */
val LocalMiniAppBackdrop = staticCompositionLocalOf<GlassBackdrop> {
    error("No Mini App backdrop provided")
}

/**
 * True inside a full sheet painted with an image's colours (AllineModal
 * `ambient`): text and icons turn white over it, as on Apple Music's player.
 */
val LocalMiniAppOnArt = staticCompositionLocalOf { false }

/** The renderer's text colour: the theme's, or white over artwork colours. */
private val miniInk: Color
    @Composable get() = if (LocalMiniAppOnArt.current) Color.White else AppTheme.textPrimary

/** Secondary text: the theme's, or translucent white over artwork colours. */
private val miniInkDim: Color
    @Composable get() = if (LocalMiniAppOnArt.current) Color.White.copy(alpha = 0.62f) else AppTheme.textSecondary

/** The Mini App's scroll position, so `following` headers can pin themselves. */
val LocalMiniAppScroll = staticCompositionLocalOf<ScrollState?> { null }

/**
 * The visible viewport the content scrolls inside.
 *
 * A following header needs its position relative to what the user can see, and the
 * header may be nested arbitrarily deep, so it asks the viewport rather than trying to
 * walk parents.
 */
val LocalMiniAppViewport = staticCompositionLocalOf<() -> LayoutCoordinates?> { { null } }

/**
 * Pin this node to the top of the viewport once the scroll passes it.
 *
 * The offset is recorded once, in content space, and the actual translation is
 * computed inside [graphicsLayer] — that block re-runs on scroll WITHOUT
 * recomposition, so a pinned header costs nothing per frame beyond a matrix update.
 */
@Composable
private fun Modifier.following(enabled: Boolean): Modifier {
    if (!enabled) return this
    val scroll = LocalMiniAppScroll.current ?: return this
    val viewport = LocalMiniAppViewport.current
    var offsetInContent by remember { mutableFloatStateOf(Float.NaN) }

    return this
        .onGloballyPositioned { coords ->
            val vp = viewport() ?: return@onGloballyPositioned
            // Position relative to the viewport, converted back to content space by
            // adding the current scroll — giving a value that does not move as the
            // user scrolls.
            val y = vp.localPositionOf(coords, Offset.Zero).y + scroll.value
            if (offsetInContent.isNaN()) offsetInContent = y
        }
        .graphicsLayer {
            val anchor = offsetInContent
            if (!anchor.isNaN()) {
                val past = scroll.value - anchor
                translationY = if (past > 0f) past else 0f
            }
        }
        // Above the content it is pinned over, or it would scroll underneath.
        .zIndex(1f)
}

@Composable
fun MiniAppContent(
    tree: MiniAppTree,
    onEvent: MiniAppEvent,
    modifier: Modifier = Modifier
) {
    // Modals are drawn above everything rather than inline, so a sheet declared deep
    // in the tree still covers the whole Mini App like a real sheet.
    Box(modifier = modifier) {
        Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(spacing(2))
        ) {
            for (child in tree.root.children) {
                if (child.tag != "modal") RenderNode(child, tree, onEvent)
            }
        }
    }
}

/**
 * The Mini App's sheets, drawn at screen level — over the scrolling content, the
 * tab bar and the mini player. Inside the scrolling column a sheet had no height
 * to fill (a full-height one crashed on the unbounded constraint), and it sat at
 * the end of the content rather than covering the screen.
 */
@Composable
fun MiniAppModals(tree: MiniAppTree, onEvent: MiniAppEvent) {
    for (child in collectModals(tree.root)) RenderModal(child, tree, onEvent)
}

/** Modals anywhere in the tree, so they can be hoisted out of the flow. */
private fun collectModals(node: MiniAppNode): List<MiniAppNode> {
    val out = mutableListOf<MiniAppNode>()
    fun walk(n: MiniAppNode) {
        for (c in n.children) {
            if (c.tag == "modal") out.add(c) else walk(c)
        }
    }
    walk(node)
    return out
}

@Composable
private fun RenderNode(node: MiniAppNode, tree: MiniAppTree, onEvent: MiniAppEvent) {
    when (node.tag) {
        "text" -> RenderText(node)
        "button" -> RenderButton(node, onEvent)
        "field" -> RenderField(node, tree, onEvent)
        "image" -> RenderImage(node)
        "dropdown" -> RenderDropdown(node, tree, onEvent)
        "card" -> RenderCard(node, tree, onEvent)
        "list" -> RenderList(node, tree, onEvent)
        "row" -> RenderRow(node, tree, onEvent)
        "column" -> RenderColumn(node, tree, onEvent)
        "back" -> RenderBack(node, onEvent)
        "spacer" -> RenderSpacer(node)
        "chart" -> RenderChart(node)
        "musicprogress" -> RenderMusicProgress(node)
        "footer" -> RenderFooter(node, tree, onEvent)
        "video" -> RenderVideo(node, onEvent)
        "empty" -> RenderEmptyState(node, tree, onEvent)
        "grid" -> RenderGrid(node, tree, onEvent)
        "chips" -> RenderChips(node, tree, onEvent)
        "avatar" -> RenderAvatar(node)
        "icon" -> MiniAppIconView(
            node.str("name"),
            if (node.bool("muted")) miniInkDim else miniInk,
            when (node.str("size")) { "small" -> 12.dp; "large" -> 24.dp; else -> 18.dp }
        )
        "modal" -> Unit // hoisted; see MiniAppContent
    }
}

@Composable
private fun RenderChildren(node: MiniAppNode, tree: MiniAppTree, onEvent: MiniAppEvent) {
    for (child in node.children) {
        if (child.tag != "modal") RenderNode(child, tree, onEvent)
    }
}

/**
 * A sizeless spacer means "expand", which in Compose is `Modifier.weight` — and
 * weight only exists inside a Row/Column scope. These scoped variants are why
 * containers render their children themselves instead of sharing [RenderChildren].
 */
@Composable
private fun RowScope.RenderRowChildren(node: MiniAppNode, tree: MiniAppTree, onEvent: MiniAppEvent) {
    for (child in node.children) {
        when {
            child.tag == "modal" -> Unit
            child.tag == "spacer" && child.int("size") == null -> Spacer(Modifier.weight(1f))
            // A field takes the room its neighbours leave (a field + Send), as on web.
            child.tag == "field" -> Box(Modifier.weight(1f)) { RenderNode(child, tree, onEvent) }
            // A rail: its content (an avatar), then a line down to the row's bottom.
            child.tag == "column" && child.bool("rail") -> Column(
                modifier = Modifier.fillMaxHeight(),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                for (c in child.children) if (c.tag != "modal") RenderNode(c, tree, onEvent)
                Spacer(Modifier.height(6.dp))
                Box(Modifier.width(2.dp).weight(1f).clip(RoundedCornerShape(1.dp)).background(AppTheme.divider))
            }
            // A column that only holds an avatar or icon keeps its own width…
            child.tag == "column" && child.children.all { it.tag == "avatar" || it.tag == "icon" } ->
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    for (c in child.children) RenderNode(c, tree, onEvent)
                }
            // …any other column shares the row, instead of filling it and
            // squeezing its neighbours to nothing.
            child.tag == "column" -> Box(Modifier.weight(1f)) { RenderNode(child, tree, onEvent) }
            else -> RenderNode(child, tree, onEvent)
        }
    }
}

@Composable
private fun ColumnScope.RenderColumnChildren(node: MiniAppNode, tree: MiniAppTree, onEvent: MiniAppEvent) {
    for (child in node.children) {
        when {
            child.tag == "modal" -> Unit
            child.tag == "spacer" && child.int("size") == null -> Spacer(Modifier.weight(1f))
            else -> RenderNode(child, tree, onEvent)
        }
    }
}

// ─── Footer ──────────────────────────────────────────────────────────────────

private val VIDEO_SHAPES = setOf("square", "rounded")

/** An icon a Mini App named, or null. The vocabulary is generated from the SDK
 *  registry (MiniAppRegistry.ICONS), the same table the web runtime draws from. */
internal fun miniAppIcon(name: String?): androidx.compose.ui.graphics.vector.ImageVector? =
    name?.takeIf { it.isNotBlank() }?.let { MiniAppRegistry.ICONS[it.lowercase()] }

/**
 * The footer's PAGES. The bar itself is drawn by [MiniAppFooterBar], pinned to
 * the bottom of the screen — see the note there.
 *
 * Children map to tabs BY POSITION: the first child is the first option's page.
 * A page with no matching option can never be reached, so it is not drawn.
 */
@Composable
private fun RenderFooter(node: MiniAppNode, tree: MiniAppTree, onEvent: MiniAppEvent) {
    val options = node.strings("options")
    if (options.isEmpty()) return
    val selected = footerSelection(node)
    val pages = node.children.filter { it.tag != "modal" }
    // No fillMaxSize and no weight: this is inside a vertically scrolling column,
    // where both mean zero height. The page is ordinary flow content.
    pages.getOrNull(selected)?.let { page ->
        Column(verticalArrangement = Arrangement.spacedBy(spacing(2))) {
            RenderNode(page, tree, onEvent)
        }
    }
}

/** The open tab, clamped — an index past the end is a bug, not a blank screen. */
internal fun footerSelection(node: MiniAppNode): Int {
    val count = node.strings("options").size
    if (count == 0) return 0
    return (node.int("selected") ?: 0).coerceIn(0, count - 1)
}

/** The first footer anywhere in the tree, or null. */
internal fun findFooter(node: MiniAppNode): MiniAppNode? {
    if (node.tag == "footer") return node
    for (child in node.children) findFooter(child)?.let { return it }
    return null
}

/**
 * The tab bar, drawn as Alline's own footer.
 *
 * Rendered by MiniAppScreen OUTSIDE the scrolling content and aligned to the
 * bottom of the screen, because a tab bar that scrolls away with the content is
 * not a tab bar. This is [LiquidBottomTabs] — the same component the home
 * screen's footer is built from — so a Mini App's tabs match the app's tabs
 * without a Mini App being able to draw something that merely resembles them.
 */
@Composable
fun MiniAppFooterBar(
    node: MiniAppNode,
    tree: MiniAppTree,
    backdrop: GlassBackdrop,
    onEvent: MiniAppEvent,
    modifier: Modifier = Modifier
) {
    val options = node.strings("options")
    if (options.isEmpty()) return
    val icons = node.strings("icons")
    val selected = footerSelection(node)

    Box(
        modifier = modifier
            .padding(bottom = 32.dp, start = 20.dp, end = 20.dp)
            .widthIn(max = 340.dp)
    ) {
        LiquidBottomTabs(
            selectedTabIndex = { selected },
            onTabSelected = { index -> selectFooterTab(node, tree, onEvent, index) },
            backdrop = backdrop,
            tabsCount = options.size
        ) {
            val unselected = if (AppTheme.dark) Color.White else Color(0xFF8E8E93)
            options.forEachIndexed { index, label ->
                val isSelected = index == selected
                LiquidBottomTab(onClick = { selectFooterTab(node, tree, onEvent, index) }) {
                    miniAppIcon(icons.getOrNull(index))?.let { vector ->
                        Icon(
                            imageVector = vector,
                            contentDescription = label,
                            tint = if (isSelected) AppTheme.accent else unselected,
                            modifier = Modifier.size(26.dp)
                        )
                    }
                    Text(
                        label,
                        fontSize = 10.sp,
                        color = if (isSelected) AppTheme.accent else unselected,
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                        maxLines = 1
                    )
                }
            }
        }
    }
}

/**
 * Reflect the tap locally, then tell the Mini App.
 *
 * Local first so the tab never waits on the guest round trip; the Mini App can
 * still override by assigning `selected` itself.
 */
private fun selectFooterTab(node: MiniAppNode, tree: MiniAppTree, onEvent: MiniAppEvent, index: Int) {
    if (index == footerSelection(node)) return
    tree.setLocal(node.id, "selected", index)
    onEvent(node.id, "change", mapOf("selected" to index))
}

// ─── Video ───────────────────────────────────────────────────────────────────

/**
 * VideoView rather than ExoPlayer, matching what the chat's own media viewer
 * uses. It reports 0px height until the media is prepared, so the box has an
 * explicit aspect ratio and the view fills it — otherwise the player collapses
 * to nothing and the user sees a gap where the video should be.
 */
@Composable
private fun RenderVideo(node: MiniAppNode, onEvent: MiniAppEvent) {
    val src = node.str("src")
    if (src.isBlank()) return
    val shape = if (node.oneOf("shape", VIDEO_SHAPES, "rounded") == "square") {
        RoundedCornerShape(0.dp)
    } else {
        RoundedCornerShape(16.dp)
    }
    val autoplay = node.bool("autoplay")
    val loop = node.bool("loop")
    val muted = node.bool("muted") || autoplay
    val id = node.id
    // Alline's own media arrives as a path ("/videos/…"); a player needs the host.
    val url = if (src.startsWith("/")) com.alline.chat.NetworkModule.getServerUrl().trimEnd('/') + src else src
    // A thumbnail is a button, not a player: a dark tile with a play mark that
    // raises `click` for the Mini App to open its own watch page.
    if (node.bool("thumbnail")) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .clip(shape)
                .background(Color.Black)
                .clickable { onEvent(id, "click", emptyMap()) },
            contentAlignment = Alignment.Center
        ) {
            Box(
                modifier = Modifier.size(44.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.45f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(AppIcons.PlayArrow, contentDescription = node.str("title").ifBlank { "Play" }, tint = Color.White, modifier = Modifier.size(18.dp))
            }
        }
        return
    }
    // A feed of twenty clips must not open twenty media players. Nothing loads
    // until it is tapped (or asked to autoplay); a new src resets the poster.
    var started by remember(url) { mutableStateOf(autoplay) }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(16f / 9f)
            .clip(shape)
            .background(Color.Black),
        contentAlignment = Alignment.Center
    ) {
        if (!started) {
            val poster = node.str("poster")
            if (poster.isNotBlank()) {
                coil.compose.AsyncImage(
                    model = if (poster.startsWith("/")) com.alline.chat.NetworkModule.getServerUrl().trimEnd('/') + poster else poster,
                    contentDescription = null,
                    contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            }
            Box(
                Modifier.fillMaxSize().clickable { started = true },
                contentAlignment = Alignment.Center
            ) {
                Box(
                    Modifier.size(56.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.55f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(AppIcons.PlayArrow, "Play", tint = Color.White, modifier = Modifier.size(28.dp))
                }
            }
            val title = node.str("title")
            if (title.isNotBlank()) {
                Text(
                    title, color = Color.White, fontSize = 13.sp, fontFamily = SFFontFamily, fontWeight = FontWeight.SemiBold,
                    maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                    modifier = Modifier.align(Alignment.BottomStart).padding(12.dp)
                )
            }
            return@Box
        }
        androidx.compose.ui.viewinterop.AndroidView(
            factory = { c ->
                android.widget.VideoView(c).apply {
                    setMediaController(android.widget.MediaController(c).also { it.setAnchorView(this) })
                    setOnPreparedListener { mp ->
                        mp.isLooping = loop
                        if (muted) mp.setVolume(0f, 0f)
                        // Reaching here means it was tapped (or is an autoplay): play.
                        start()
                        onEvent(id, "play", emptyMap())
                    }
                    setOnCompletionListener { onEvent(id, "ended", emptyMap()) }
                }
            },
            update = { view ->
                // Re-setting the same URI restarts playback, so only act on a change.
                if (view.tag != url) {
                    view.tag = url
                    view.setVideoURI(android.net.Uri.parse(url))
                }
            },
            modifier = Modifier.fillMaxSize()
        )
    }
}

// ─── Text ────────────────────────────────────────────────────────────────────

private val TEXT_STYLES = setOf("title", "heading", "body", "caption")
private val ALIGNS = setOf("start", "center", "end", "stretch")

@Composable
private fun RenderText(node: MiniAppNode) {
    val style = node.oneOf("style", TEXT_STYLES, "body")
    val following = node.bool("following")
    // Adapts with the theme: white in light, black in dark — the same veil colour
    // the message list fades its edges with.
    val edgeFade = AppTheme.edgeFade
    // Titles and headings use the rounded face, matching Alline's own large titles.
    val (size, weight, family) = when (style) {
        "title" -> Triple(28.sp, FontWeight.ExtraBold, SFRoundedFontFamily)
        "heading" -> Triple(20.sp, FontWeight.Bold, SFRoundedFontFamily)
        "caption" -> Triple(13.sp, FontWeight.Medium, SFFontFamily)
        else -> Triple(16.sp, FontWeight.Normal, SFFontFamily)
    }
    Text(
        text = node.str("text"),
        fontSize = size,
        fontWeight = when (node.str("weight")) {
            "regular" -> FontWeight.Normal
            "bold" -> FontWeight.Bold
            else -> weight
        },
        fontFamily = family,
        color = if (node.bool("muted") || style == "caption") miniInkDim else miniInk,
        textAlign = when (node.oneOf("align", ALIGNS, "start")) {
            "center" -> TextAlign.Center
            "end" -> TextAlign.End
            else -> TextAlign.Start
        },
        lineHeight = size * 1.4f,
        modifier = Modifier
            .following(following)
            // A pinned header OVERLAYS the content — no opaque backing. Instead a
            // soft veil fades whatever scrolls beneath it, using the same
            // AppTheme.edgeFade the message list uses at its edges. Only real
            // headers get it; a pinned caption would just look like a smudge.
            .then(
                if (following && (style == "heading" || style == "title")) Modifier
                    .fillMaxWidth()
                    .drawBehind {
                        drawRect(
                            Brush.verticalGradient(
                                0.0f to edgeFade.copy(alpha = 0.92f),
                                0.55f to edgeFade.copy(alpha = 0.72f),
                                1.0f to Color.Transparent
                            )
                        )
                    }
                    // Asymmetric: the extra room below is where the veil tails off.
                    .padding(top = 6.dp, bottom = 16.dp)
                else Modifier.fillMaxWidth()
            )
    )
}

// ─── Button ──────────────────────────────────────────────────────────────────

private val BUTTON_STYLES = setOf("primary", "secondary", "destructive", "plain")

/**
 * A Mini App button: the glass button every other screen in Alline uses, accent glass for
 * primary, red for destructive, plain glass for secondary.
 */
@Composable
private fun RenderButton(node: MiniAppNode, onEvent: MiniAppEvent) {
    val style = node.oneOf("style", BUTTON_STYLES, "primary")
    val loading = node.bool("loading")
    val disabled = node.bool("disabled") || loading
    // No label, just an icon: a round icon button (play, send…).
    if (node.str("text").isBlank() && node.str("icon").isNotBlank()) { RenderIconButton(node, onEvent, style, disabled); return }
    if (style == "plain") { RenderPlainButton(node, onEvent, loading, disabled); return }

    val glass = when (style) {
        "secondary" -> GlassStyles.Regular
        "destructive" -> GlassStyles.tinted(Color(0xFFFF3B30))
        else -> GlassStyles.tinted(AppTheme.accent)
    }

    val small = node.str("size") == "small"
    GlassButton(
        onClick = { onEvent(node.id, "click", emptyMap()) },
        backdrop = LocalMiniAppBackdrop.current,
        modifier = if (small) Modifier.height(36.dp) else Modifier,
        style = glass,
        enabled = !disabled,
        contentPadding = PaddingValues(horizontal = if (small) 14.dp else 24.dp)
    ) {
        val fg = LocalGlassContentColor.current
        val icon = miniAppIcon(node.str("icon"))
        // The label keeps its space while loading so the row does not jump.
        Box(contentAlignment = Alignment.Center) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(if (small) 6.dp else 8.dp)) {
                if (icon != null) {
                    if (loading) Spacer(Modifier.size(if (small) 15.dp else 18.dp))
                    else MiniAppIconView(node.str("icon"), fg, if (small) 15.dp else 18.dp)
                }
                Text(
                    text = node.str("text"),
                    color = if (loading) Color.Transparent else fg,
                    fontSize = if (small) 14.sp else 16.sp,
                    fontFamily = SFRoundedFontFamily,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1
                )
            }
            if (loading) {
                CircularProgressIndicator(
                    color = fg,
                    strokeWidth = 2.dp,
                    modifier = Modifier.size(if (small) 14.dp else 18.dp)
                )
            }
        }
    }
}

private val LIKE_RED = Color(0xFFFF2D55)

/**
 * A Mini App icon that celebrates becoming its filled twin (heart → heart-fill):
 * a springy pop, and a filled heart is always red — same rule as the web runtime.
 */
@Composable
private fun MiniAppIconView(name: String, tint: Color, size: Dp) {
    val vector = miniAppIcon(name) ?: return
    val scale = remember { androidx.compose.animation.core.Animatable(1f) }
    var last by remember { mutableStateOf(name) }
    LaunchedEffect(name) {
        if (name == last + "-fill") {
            scale.snapTo(0.35f)
            scale.animateTo(1f, androidx.compose.animation.core.spring(dampingRatio = 0.35f, stiffness = 380f))
        }
        last = name
    }
    Icon(
        imageVector = vector,
        contentDescription = null,
        tint = if (name == "heart-fill") LIKE_RED else tint,
        modifier = Modifier.size(size).graphicsLayer { scaleX = scale.value; scaleY = scale.value }
    )
}

/** A quiet text action (Like, Reply): icon + label, no surface. */
@Composable
private fun RenderPlainButton(node: MiniAppNode, onEvent: MiniAppEvent, loading: Boolean, disabled: Boolean) {
    val small = node.str("size") == "small"
    val fg = miniInkDim
    Row(
        modifier = Modifier
            .heightIn(min = if (small) 30.dp else 36.dp)
            .clip(CircleShape)
            .clickable(enabled = !disabled) { onEvent(node.id, "click", emptyMap()) }
            .padding(horizontal = if (small) 10.dp else 12.dp)
            .alpha(if (disabled && !loading) 0.45f else 1f),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(if (small) 6.dp else 7.dp)
    ) {
        if (loading) {
            CircularProgressIndicator(color = fg, strokeWidth = 2.dp, modifier = Modifier.size(if (small) 13.dp else 16.dp))
        } else {
            MiniAppIconView(node.str("icon"), fg, if (small) 15.dp else 19.dp)
        }
        Text(text = node.str("text"), color = fg, fontSize = if (small) 13.sp else 14.sp, fontFamily = SFFontFamily, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

/**
 * A round icon-only button. It springs when pressed, and when its icon
 * changes (play → pause) the new one turns in over the old. Plain is just the
 * glyph — no glass, so a list of them scrolls lightly; primary is an accent
 * disc, secondary a glass one.
 */
@Composable
private fun RenderIconButton(node: MiniAppNode, onEvent: MiniAppEvent, style: String, disabled: Boolean) {
    val (box, glyph) = when (node.str("size")) {
        "small" -> 34.dp to 18.dp
        // A plain large icon is just the glyph, filling its box — a player's
        // play / pause, not a button with an icon in it.
        "large" -> if (style == "plain") 60.dp to 58.dp else 68.dp to 32.dp
        else -> 44.dp to 26.dp
    }
    val press = remember { MutableInteractionSource() }
    val pressed by press.collectIsPressedAsState()
    val scale by androidx.compose.animation.core.animateFloatAsState(
        if (pressed) 0.84f else 1f,
        androidx.compose.animation.core.spring(dampingRatio = 0.45f, stiffness = androidx.compose.animation.core.Spring.StiffnessMedium),
        label = "iconPress",
    )
    val fill = when (style) {
        "primary" -> AppTheme.accent
        "destructive" -> Color(0xFFFF3B30)
        "secondary" -> miniInk.copy(alpha = 0.08f)
        else -> Color.Transparent
    }
    val tint = if (style == "primary" || style == "destructive") Color.White else miniInk
    Box(
        modifier = Modifier
            .size(box)
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(CircleShape)
            .background(fill)
            .clickable(interactionSource = press, indication = null, enabled = !disabled) { onEvent(node.id, "click", emptyMap()) }
            .alpha(if (disabled) 0.4f else 1f)
            .semantics { node.str("label").takeIf { it.isNotBlank() }?.let { contentDescription = it } },
        contentAlignment = Alignment.Center
    ) {
        androidx.compose.animation.AnimatedContent(
            targetState = node.str("icon"),
            transitionSpec = {
                (androidx.compose.animation.scaleIn(androidx.compose.animation.core.spring(dampingRatio = 0.5f), initialScale = 0.4f) +
                    androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(120))) togetherWith
                    (androidx.compose.animation.scaleOut(androidx.compose.animation.core.tween(120), targetScale = 0.4f) +
                        androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(100)))
            },
            label = "iconSwap",
        ) { name ->
            miniAppIcon(name)?.let { Icon(it, null, Modifier.size(glyph), tint = tint) }
        }
    }
}

// ─── Field ───────────────────────────────────────────────────────────────────

private val FIELD_TYPES = setOf("text", "number", "password", "email", "multiline")

@Composable
private fun RenderField(node: MiniAppNode, tree: MiniAppTree, onEvent: MiniAppEvent) {
    val type = node.oneOf("type", FIELD_TYPES, "text")
    val disabled = node.bool("disabled")
    val label = node.str("label")
    val value = node.str("value")

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (label.isNotBlank()) {
            Text(
                text = label,
                color = miniInkDim,
                fontSize = 13.sp,
                fontFamily = SFFontFamily,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(start = 8.dp)
            )
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = if (type == "multiline") 96.dp else 48.dp)
                .clip(if (node.str("shape") == "pill" && type != "multiline") CircleShape else RoundedCornerShape(16.dp))
                .background(AppTheme.card)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            contentAlignment = Alignment.CenterStart
        ) {
            if (value.isEmpty()) {
                Text(
                    text = node.str("placeholder"),
                    color = miniInkDim,
                    fontSize = 16.sp,
                    fontFamily = SFFontFamily
                )
            }
            val focus = remember { androidx.compose.ui.focus.FocusRequester() }
            val wantFocus = node.bool("focused")
            LaunchedEffect(wantFocus) { if (wantFocus) runCatching { focus.requestFocus() } }
            BasicTextField(
                value = value,
                onValueChange = { next ->
                    val max = node.int("maxLength")
                    val clipped = if (max != null && max > 0) next.take(max) else next
                    // Reflect locally first so typing never waits on the round trip.
                    tree.setLocal(node.id, "value", clipped)
                    onEvent(node.id, "change", mapOf("value" to clipped))
                },
                enabled = !disabled,
                singleLine = type != "multiline",
                textStyle = TextStyle(
                    color = miniInk,
                    fontSize = 16.sp,
                    fontFamily = SFFontFamily
                ),
                cursorBrush = androidx.compose.ui.graphics.SolidColor(AppTheme.accent),
                visualTransformation = if (type == "password") PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
                keyboardOptions = KeyboardOptions(
                    keyboardType = when (type) {
                        "number" -> KeyboardType.Number
                        "email" -> KeyboardType.Email
                        "password" -> KeyboardType.Password
                        else -> KeyboardType.Text
                    },
                    imeAction = if (type == "multiline") ImeAction.Default else ImeAction.Done
                ),
                keyboardActions = KeyboardActions(
                    onDone = { onEvent(node.id, "submit", mapOf("value" to value)) }
                ),
                modifier = Modifier.fillMaxWidth().focusRequester(focus)
            )
        }
    }
}

// ─── Image ───────────────────────────────────────────────────────────────────

private val SHAPES = setOf("square", "rounded", "circle")
private val FITS = setOf("cover", "contain")

@Composable
private fun RenderImage(node: MiniAppNode) {
    val src = node.str("src")
    if (src.isBlank()) return
    val shape = when (node.oneOf("shape", SHAPES, "rounded")) {
        "circle" -> CircleShape
        "square" -> RoundedCornerShape(0.dp)
        else -> RoundedCornerShape(16.dp)
    }
    AsyncImage(
        model = src,
        contentDescription = node.str("alt").ifBlank { null },
        contentScale = if (node.oneOf("fit", FITS, "cover") == "contain") ContentScale.Fit else ContentScale.Crop,
        modifier = when (node.str("size")) {
            // A square: list rows, or a cover filling the width (a detail page).
            "small" -> Modifier.size(48.dp)
            "medium" -> Modifier.size(72.dp)
            "large" -> Modifier.fillMaxWidth().aspectRatio(1f)
            else -> Modifier.size(64.dp)
        }
            .clip(shape)
            .background(AppTheme.cardAlt)
    )
}

// ─── Dropdown ────────────────────────────────────────────────────────────────

@Composable
private fun RenderDropdown(node: MiniAppNode, tree: MiniAppTree, onEvent: MiniAppEvent) {
    val options = node.strings("options")
    val selected = node.int("selected") ?: -1
    var open by remember { mutableStateOf(false) }

    Box {
        Row(
            modifier = Modifier
                .heightIn(min = 48.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(AppTheme.card)
                .clickable { open = true }
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = options.getOrNull(selected) ?: node.str("placeholder").ifBlank { "Choose" },
                color = miniInk,
                fontSize = 16.sp,
                fontFamily = SFFontFamily,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1
            )
            Icon(
                AppIcons.KeyboardArrowDown,
                contentDescription = null,
                tint = miniInkDim,
                modifier = Modifier.size(14.dp)
            )
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            options.forEachIndexed { index, label ->
                DropdownMenuItem(
                    text = {
                        Text(label, fontFamily = SFFontFamily, color = miniInk)
                    },
                    onClick = {
                        open = false
                        tree.setLocal(node.id, "selected", index)
                        onEvent(node.id, "select", mapOf("selected" to index))
                    }
                )
            }
        }
    }
}

// ─── Containers ──────────────────────────────────────────────────────────────

@Composable
private fun RenderCard(node: MiniAppNode, tree: MiniAppTree, onEvent: MiniAppEvent) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(AppTheme.card)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(spacing(2))
    ) {
        val title = node.str("title")
        if (title.isNotBlank()) {
            Text(
                text = title,
                color = miniInk,
                fontSize = 17.sp,
                fontFamily = SFRoundedFontFamily,
                fontWeight = FontWeight.Bold
            )
        }
        RenderChildren(node, tree, onEvent)
    }
}

/**
 * Nothing to show yet, or it failed to load: icon (or spinner), title, message,
 * then the developer's children as actions. Same anatomy as the web runtime.
 */
@Composable
private fun RenderEmptyState(node: MiniAppNode, tree: MiniAppTree, onEvent: MiniAppEvent) {
    val loading = node.bool("loading")
    val icon = miniAppIcon(node.str("icon"))
    val message = node.str("message")
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 40.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        if (loading || icon != null) {
            Box(
                modifier = Modifier
                    .padding(bottom = 8.dp)
                    .size(60.dp)
                    .clip(CircleShape)
                    .background(AppTheme.accent.copy(alpha = 0.1f)),
                contentAlignment = Alignment.Center
            ) {
                if (loading) {
                    CircularProgressIndicator(color = AppTheme.accent, strokeWidth = 2.5.dp, modifier = Modifier.size(22.dp))
                } else if (icon != null) {
                    Icon(imageVector = icon, contentDescription = null, tint = AppTheme.accent, modifier = Modifier.size(28.dp))
                }
            }
        }
        Text(
            text = node.str("title"),
            color = miniInk,
            fontSize = 18.sp,
            fontFamily = SFRoundedFontFamily,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center
        )
        if (message.isNotBlank()) {
            Text(
                text = message,
                color = miniInkDim,
                fontSize = 14.sp,
                fontFamily = SFFontFamily,
                textAlign = TextAlign.Center,
                modifier = Modifier.widthIn(max = 300.dp)
            )
        }
        val actions = node.children.filter { it.tag != "modal" }
        if (actions.isNotEmpty()) {
            Row(
                modifier = Modifier.padding(top = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)
            ) {
                for (child in actions) RenderNode(child, tree, onEvent)
            }
        }
    }
}

@Composable
private fun RenderList(node: MiniAppNode, tree: MiniAppTree, onEvent: MiniAppEvent) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(AppTheme.card)
    ) {
        node.children.forEachIndexed { index, child ->
            if (index > 0) HorizontalDivider(color = AppTheme.divider, thickness = 0.5.dp)
            Box(modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                RenderNode(child, tree, onEvent)
            }
        }
    }
}

private val JUSTIFY = setOf("start", "center", "end", "between")

@Composable
private fun RenderRow(node: MiniAppNode, tree: MiniAppTree, onEvent: MiniAppEvent) {
    // A rail needs the row's natural height to run its line down to the bottom.
    val hasRail = node.children.any { it.tag == "column" && it.bool("rail") }
    // A row the Mini App listens to is a list item: the whole row presses.
    val pressable = "click" in node.listeners
    Row(
        modifier = (if (hasRail) Modifier.fillMaxWidth().height(IntrinsicSize.Min) else Modifier.fillMaxWidth())
            .then(
                if (pressable) Modifier
                    .clip(RoundedCornerShape(12.dp))
                    .clickable { onEvent(node.id, "click", emptyMap()) }
                else Modifier
            ),
        horizontalArrangement = when (node.oneOf("justify", JUSTIFY, "start")) {
            "center" -> Arrangement.Center
            "end" -> Arrangement.End
            "between" -> Arrangement.SpaceBetween
            else -> Arrangement.spacedBy(spacing(node.int("gap")))
        },
        verticalAlignment = when (node.oneOf("align", ALIGNS, "center")) {
            "start" -> Alignment.Top
            "end" -> Alignment.Bottom
            else -> Alignment.CenterVertically
        }
    ) {
        RenderRowChildren(node, tree, onEvent)
    }
}

@Composable
private fun RenderColumn(node: MiniAppNode, tree: MiniAppTree, onEvent: MiniAppEvent) {
    Column(
        modifier = (if (node.bool("narrow")) Modifier.fillMaxWidth().widthIn(max = 560.dp) else Modifier.fillMaxWidth())
            .then(if (node.bool("line")) Modifier.miniAppLeadingLine(AppTheme.divider) else Modifier),
        verticalArrangement = when (node.oneOf("justify", JUSTIFY, "start")) {
            "center" -> Arrangement.Center
            "end" -> Arrangement.Bottom
            "between" -> Arrangement.SpaceBetween
            else -> Arrangement.spacedBy(spacing(node.int("gap")))
        },
        horizontalAlignment = when (node.oneOf("align", ALIGNS, "stretch")) {
            "center" -> Alignment.CenterHorizontally
            "end" -> Alignment.End
            else -> Alignment.Start
        }
    ) {
        RenderColumnChildren(node, tree, onEvent)
    }
}

/** A thin line on the leading side, with the content indented past it (as on web). */
private fun Modifier.miniAppLeadingLine(color: Color): Modifier = this
    .padding(start = 11.dp)
    .drawBehind { drawRect(color, size = androidx.compose.ui.geometry.Size(2.dp.toPx(), size.height)) }
    .padding(start = 15.dp)

// ─── Grid / Chips / Avatar ───────────────────────────────────────────────────

/** Equal columns, wrapping; never tiles narrower than 168dp (same rule as web). */
@Composable
private fun RenderGrid(node: MiniAppNode, tree: MiniAppTree, onEvent: MiniAppEvent) {
    val gap = spacing(node.int("gap") ?: 3)
    val tiles = node.children.filter { it.tag != "modal" }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val wanted = (node.int("columns") ?: 3).coerceIn(1, 6)
        val fit = ((maxWidth + gap) / (168.dp + gap)).toInt().coerceAtLeast(1)
        val cols = minOf(wanted, fit)
        Column(verticalArrangement = Arrangement.spacedBy(gap)) {
            tiles.chunked(cols).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
                    row.forEach { tile -> Box(Modifier.weight(1f)) { RenderNode(tile, tree, onEvent) } }
                    repeat(cols - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

/** Selectable pills that scroll sideways. Reflects the tap locally, like the footer. */
@Composable
private fun RenderChips(node: MiniAppNode, tree: MiniAppTree, onEvent: MiniAppEvent) {
    val options = node.strings("options")
    if (options.isEmpty()) return
    val selected = (node.int("selected") ?: 0).coerceIn(0, options.size - 1)
    Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        options.forEachIndexed { index, label ->
            val on = index == selected
            Box(
                modifier = Modifier
                    .height(34.dp)
                    .clip(CircleShape)
                    .background(if (on) miniInk else AppTheme.cardAlt)
                    .clickable {
                        if (index != selected) {
                            tree.setLocal(node.id, "selected", index)
                            onEvent(node.id, "change", mapOf("selected" to index))
                        }
                    }
                    .padding(horizontal = 14.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = label,
                    color = if (on) AppTheme.card else miniInk,
                    fontSize = 14.sp,
                    fontFamily = SFFontFamily,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1
                )
            }
        }
    }
}

private val AVATAR_SIZES = setOf("small", "medium", "large")

/** A round profile picture, with initials when there is none. */
@Composable
private fun RenderAvatar(node: MiniAppNode) {
    val size = when (node.oneOf("size", AVATAR_SIZES, "medium")) {
        "small" -> 24.dp
        "large" -> 56.dp
        else -> 36.dp
    }
    val name = node.str("name").trim()
    val src = node.str("src")
    val words = name.split(Regex("\\s+")).filter { it.isNotEmpty() }
    val initials = when {
        words.isEmpty() -> "?"
        words.size == 1 -> words[0].take(1)
        else -> words.first().take(1) + words.last().take(1)
    }.uppercase()
    Box(
        modifier = Modifier
            .size(size)
            .clip(CircleShape)
            .background(AppTheme.accent.copy(alpha = 0.14f)),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = initials,
            color = AppTheme.accent,
            fontSize = (size.value * 0.38f).sp,
            fontFamily = SFRoundedFontFamily,
            fontWeight = FontWeight.Bold
        )
        if (src.startsWith("https://")) {
            AsyncImage(
                model = src,
                contentDescription = name.ifBlank { null },
                contentScale = ContentScale.Crop,
                modifier = Modifier.matchParentSize()
            )
        }
    }
}

// ─── Back / Spacer ───────────────────────────────────────────────────────────

/** Alline's own back control — glass or flat, decided by Personalization, not here. */
@Composable
private fun RenderBack(node: MiniAppNode, onEvent: MiniAppEvent) {
    if (node.props["visible"] == false) return
    // A corner-placed control is chrome and is drawn by MiniAppScreen over the
    // whole screen — see MiniAppBackControlFor. Here it would scroll away with
    // the content, which is not what "corner" means.
    if (node.oneOf("placement", BACK_PLACEMENTS, "inline") == "corner") return
    MiniAppBackControlContent(node, onEvent)
}

internal val BACK_PLACEMENTS = setOf("corner", "inline")
private val BACK_ICONS = setOf("chevron", "arrow", "close", "none")
private val BACK_STYLES = setOf("glass", "plain", "text")

private fun backIcon(name: String) = when (name) {
    "arrow" -> AppIcons.ArrowBack
    "close" -> AppIcons.Close
    else -> AppIcons.ArrowBackIosNew
}

/**
 * The control itself, wherever it has been put.
 *
 * Three styles because a back button is not always a floating circle: an app
 * with its own header wants it inline and plain, and one with a text nav wants
 * bare text. All three are Alline's own drawing — a Mini App still cannot
 * invent a control that merely resembles Alline chrome.
 */
@Composable
internal fun MiniAppBackControlContent(node: MiniAppNode, onEvent: MiniAppEvent) {
    val icon = node.oneOf("icon", BACK_ICONS, "chevron")
    val style = node.oneOf("style", BACK_STYLES, "glass")
    val label = node.str("label")
    val click = { onEvent(node.id, "click", emptyMap()) }

    when {
        // Bare text (or a text+icon row) — no surface at all.
        style == "text" || (style != "glass" && label.isNotBlank()) -> {
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(12.dp))
                    .then(if (style == "plain") Modifier.background(AppTheme.card) else Modifier)
                    .clickable(onClick = click)
                    .padding(horizontal = if (style == "plain") 14.dp else 6.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (icon != "none") {
                    Icon(
                        imageVector = backIcon(icon),
                        contentDescription = label.ifBlank { "Back" },
                        tint = AppTheme.accent,
                        modifier = Modifier.size(17.dp)
                    )
                }
                if (label.isNotBlank()) {
                    Text(
                        label,
                        color = AppTheme.accent,
                        fontSize = 16.sp,
                        fontFamily = SFFontFamily,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }
        // Alline's glass circle — the default, and what the automatic one uses.
        else -> {
            GlassIconButton(
                onClick = click,
                backdrop = LocalMiniAppBackdrop.current,
                icon = backIcon(icon),
                contentDescription = null,
                size = 44.dp,
                iconSize = 17.dp
            )
        }
    }
}

/** The first back button anywhere in the tree, or null. */
internal fun findBack(node: MiniAppNode): MiniAppNode? {
    if (node.tag == "back") return node
    for (child in node.children) findBack(child)?.let { return it }
    return null
}

@Composable
private fun RenderSpacer(node: MiniAppNode) {
    // Outside a Row/Column scope there is nothing to expand into, so a sizeless
    // spacer falls back to one step of Alline spacing. RenderRowChildren /
    // RenderColumnChildren handle the expanding case, which is the common one.
    Spacer(Modifier.size(spacing(node.int("size"))))
}

// ─── Modal ───────────────────────────────────────────────────────────────────

/**
 * Alline's own bottom sheet: round-topped, bottom-anchored, dimmed scrim, grip.
 * The Mini App only says `open = true` — the presentation is entirely ours.
 */
@Composable
private fun RenderModal(node: MiniAppNode, tree: MiniAppTree, onEvent: MiniAppEvent) {
    val open = node.bool("open")
    val full = node.str("size") == "full"
    val ambient = node.str("ambient").takeIf { it.startsWith("https://") }
    if (full) { RenderFullModal(node, tree, onEvent, open, ambient); return }
    // Slides in and out (the scrim fades) rather than appearing and vanishing.
    Box(Modifier.fillMaxSize()) {
        androidx.compose.animation.AnimatedVisibility(
            visible = open,
            enter = androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(220)),
            exit = androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(220)),
        ) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.4f))
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {
                        onEvent(node.id, "close", emptyMap())
                    }
            )
        }
        androidx.compose.animation.AnimatedVisibility(
            visible = open,
            enter = androidx.compose.animation.slideInVertically(
                androidx.compose.animation.core.spring(dampingRatio = 0.86f, stiffness = androidx.compose.animation.core.Spring.StiffnessMediumLow)
            ) { it } + androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(160)),
            exit = androidx.compose.animation.slideOutVertically(androidx.compose.animation.core.tween(240)) { it } +
                androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(200)),
            modifier = Modifier.align(Alignment.BottomCenter),
        ) {
            // The artwork's colours, drifting behind the sheet — the profile aura.
            val aura = if (ambient != null) com.alline.chat.rememberProfileAuraColors(ambient, ambient) else null
            val shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .then(if (full) Modifier.fillMaxHeight(0.94f) else Modifier)
                    .clip(shape)
                    .then(if (ambient != null) Modifier.profileAura(aura) else Modifier.background(AppTheme.screenBg))
                    // Swallow taps inside the sheet so only the scrim dismisses.
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}
                    .then(if (full) Modifier.verticalScroll(rememberScrollState()) else Modifier)
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(spacing(2))
            ) {
                Box(
                    modifier = Modifier
                        .align(Alignment.CenterHorizontally)
                        .size(width = 40.dp, height = 4.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(miniInk.copy(alpha = 0.18f))
                )
                val title = node.str("title")
                if (title.isNotBlank()) {
                    Text(
                        text = title,
                        color = miniInk,
                        fontSize = 20.sp,
                        fontFamily = SFRoundedFontFamily,
                        fontWeight = FontWeight.ExtraBold,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                RenderChildren(node, tree, onEvent)
            }
        }
    }
}

/**
 * A Mini App chart.
 *
 * The palette is Alline's, not the developer's: a Mini App names one of eight
 * slots and Alline supplies the hex. Those eight were validated against this
 * app's own surfaces for colour-blind separation (worst adjacent ΔE 9.1 light /
 * 8.4 dark) and for contrast, and handing out arbitrary colours would throw that
 * guarantee away one Mini App at a time.
 */
private val CHART_LIGHT = mapOf(
    "blue" to Color(0xFF2A78D6), "orange" to Color(0xFFEB6834),
    "aqua" to Color(0xFF1BAF7A), "yellow" to Color(0xFFEDA100),
    "magenta" to Color(0xFFE87BA4), "green" to Color(0xFF008300),
    "violet" to Color(0xFF4A3AA7), "red" to Color(0xFFE34948),
)

/** Dark is SELECTED — the same hues re-stepped for the dark surface, not a flip. */
private val CHART_DARK = mapOf(
    "blue" to Color(0xFF3987E5), "orange" to Color(0xFFD95926),
    "aqua" to Color(0xFF199E70), "yellow" to Color(0xFFC98500),
    "magenta" to Color(0xFFD55181), "green" to Color(0xFF008300),
    "violet" to Color(0xFF9085E9), "red" to Color(0xFFE66767),
)

/** 1284 → "1,284"; 12900 → "12.9K". Axis and label room is scarce. */
private fun chartNum(v: Double): String {
    val abs = kotlin.math.abs(v)
    return when {
        abs >= 1_000_000 -> String.format(if (abs >= 10_000_000) "%.0fM" else "%.1fM", v / 1_000_000)
        abs >= 10_000 -> String.format(if (abs >= 100_000) "%.0fK" else "%.1fK", v / 1000)
        v == kotlin.math.floor(v) -> String.format("%,d", v.toLong())
        else -> String.format("%.2f", v)
    }
}

/** Round the top of the plot to a number a person would actually say. */
private fun niceMax(v: Double): Double {
    if (v <= 0.0) return 1.0
    val mag = Math.pow(10.0, kotlin.math.floor(kotlin.math.log10(v)))
    val n = v / mag
    val step = if (n <= 1) 1.0 else if (n <= 2) 2.0 else if (n <= 5) 5.0 else 10.0
    return step * mag
}

@Composable
private fun RenderChart(node: MiniAppNode) {
    val values = (node.props["values"] as? List<*>)
        ?.mapNotNull { (it as? Number)?.toDouble() }
        .orEmpty()
    val labels = (node.props["labels"] as? List<*>)?.map { it?.toString().orEmpty() }.orEmpty()
    val type = (node.props["type"] as? String)?.takeIf { it in setOf("line", "bar", "area") } ?: "line"
    val slot = (node.props["color"] as? String)?.takeIf { it in CHART_LIGHT.keys } ?: "blue"
    val unit = (node.props["unit"] as? String).orEmpty()
    val title = (node.props["title"] as? String).orEmpty()
    val caption = (node.props["caption"] as? String).orEmpty()

    val accent = (if (AppTheme.dark) CHART_DARK else CHART_LIGHT).getValue(slot)
    val ink = miniInk
    val dim = miniInk.copy(alpha = 0.55f)
    val surface = AppTheme.card

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(surface)
            // Tighter vertically than horizontally: charts are usually stacked,
            // and this padding twice plus the column gap is what sets how far
            // apart two of them read.
            .padding(horizontal = 16.dp, vertical = 12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Bottom
        ) {
            if (title.isNotBlank()) {
                // Text wears text tokens, never the series colour — the mark below
                // carries identity.
                Text(title, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = dim)
            }
            Spacer(Modifier.weight(1f))
            if (values.isNotEmpty()) {
                // The latest value, always labelled. On the light surface three of
                // the slots sit under 3:1, and this label is the required relief.
                Text(
                    chartNum(values.last()) + if (unit.isBlank()) "" else " $unit",
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Bold,
                    color = ink
                )
            }
        }
        Spacer(Modifier.height(8.dp))

        if (values.isEmpty()) {
            Box(Modifier.fillMaxWidth().height(120.dp), contentAlignment = Alignment.Center) {
                Text("No data yet", fontSize = 13.sp, color = dim)
            }
        } else {
            // Reassigning `values` should read as one thing changing shape rather
            // than redrawing. The scale eases, and so does every point: `progress`
            // runs 0→1 on each new set and the frame is interpolated from the
            // previous one, so a chart that gains a reading extends into it.
            val maxV by animateFloatAsState(
                niceMax(values.maxOrNull() ?: 0.0).toFloat(),
                tween(320, easing = FastOutSlowInEasing), label = "chartMax"
            )
            val minV = kotlin.math.min(values.minOrNull() ?: 0.0, 0.0).toFloat()
            val span = (maxV - minV).takeIf { it > 0f } ?: 1f

            var previous by remember { mutableStateOf(values) }
            val progress = remember { Animatable(1f) }
            LaunchedEffect(values) {
                if (previous != values) {
                    progress.snapTo(0f)
                    progress.animateTo(1f, tween(320, easing = FastOutSlowInEasing))
                    previous = values
                }
            }
            // A point with no predecessor starts where the line already ended.
            val shown = values.mapIndexed { i, v ->
                val from = previous.getOrNull(i) ?: previous.lastOrNull() ?: v
                from + (v - from) * progress.value
            }

            Canvas(Modifier.fillMaxWidth().height(120.dp)) {
                val values = shown   // the animating frame, not the settled numbers
                val w = size.width
                val h = size.height
                fun y(v: Double) = h - ((v.toFloat() - minV) / span) * h

                // Baseline: one hairline, recessive. It is the reference, not data.
                drawLine(
                    color = ink.copy(alpha = 0.10f),
                    start = Offset(0f, y(minV.toDouble())),
                    end = Offset(w, y(minV.toDouble())),
                    strokeWidth = 1f
                )

                if (type == "bar") {
                    // Bars are capped at 24dp and separated by a 2dp surface gap
                    // — never a stroke. Spreading them across the full width left
                    // each bar alone in a wide band, which read as scattered
                    // rather than as one series; they are packed at the fixed gap
                    // and the group is centred.
                    val gap = 2.dp.toPx()
                    val band = w / values.size
                    val bw = kotlin.math.max(kotlin.math.min(band - gap, 24.dp.toPx()), 1f)
                    val groupW = values.size * bw + (values.size - 1) * gap
                    val x0 = kotlin.math.max((w - groupW) / 2f, 0f)
                    values.forEachIndexed { i, v ->
                        val top = kotlin.math.min(y(v), y(minV.toDouble()))
                        val barH = kotlin.math.max(kotlin.math.abs(y(v) - y(minV.toDouble())), 2f)
                        drawRoundRect(
                            color = accent,
                            topLeft = Offset(x0 + i * (bw + gap), top),
                            size = Size(bw, barH),
                            cornerRadius = CornerRadius(4.dp.toPx(), 4.dp.toPx())
                        )
                    }
                } else {
                    // A single reading still has to look like a chart. Two points
                    // at the same height draw it as a level held across the plot —
                    // true to the one value there is — instead of a lone dot with
                    // no line, which reads as broken.
                    val step = if (values.size > 1) w / (values.size - 1) else 0f
                    val pts = if (values.size == 1) {
                        listOf(Offset(0f, y(values[0])), Offset(w, y(values[0])))
                    } else {
                        values.mapIndexed { i, v -> Offset(i * step, y(v)) }
                    }
                    if (type == "area") {
                        val fill = Path().apply {
                            moveTo(pts.first().x, pts.first().y)
                            pts.drop(1).forEach { lineTo(it.x, it.y) }
                            lineTo(pts.last().x, y(minV.toDouble()))
                            lineTo(pts.first().x, y(minV.toDouble()))
                            close()
                        }
                        // A wash, never a saturated block.
                        drawPath(fill, color = accent, alpha = 0.10f)
                    }
                    val line = Path().apply {
                        moveTo(pts.first().x, pts.first().y)
                        pts.drop(1).forEach { lineTo(it.x, it.y) }
                    }
                    drawPath(
                        line,
                        color = accent,
                        style = Stroke(
                            width = 2.dp.toPx(),
                            cap = StrokeCap.Round,
                            join = StrokeJoin.Round
                        )
                    )
                    // One end marker with a 2px surface ring, so it stays legible
                    // where it crosses the line. Not a dot on every point.
                    val last = pts.last()
                    drawCircle(surface, radius = 6.dp.toPx(), center = last)
                    drawCircle(accent, radius = 4.dp.toPx(), center = last)
                }
            }

            // Ticks at the ends only. One under every point is unreadable here.
            if (labels.isNotEmpty()) {
                Spacer(Modifier.height(6.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(labels.first(), fontSize = 11.sp, color = dim)
                    Text(labels[kotlin.math.min(labels.size - 1, values.size - 1)], fontSize = 11.sp, color = dim)
                }
            }
        }

        if (caption.isNotBlank()) {
            Spacer(Modifier.height(6.dp))
            Text(caption, fontSize = 12.sp, color = dim)
        }
    }
}


// ─── Full-screen sheet (AllineModal size "full") ─────────────────────────────

/**
 * A now-playing screen: the whole screen, sliding up from the bottom, with a
 * chevron to bring it back down (system back does the same). Given `ambient`,
 * the image's own colours drift behind it — deep enough for white text, like
 * Apple Music's player.
 */
@Composable
private fun RenderFullModal(node: MiniAppNode, tree: MiniAppTree, onEvent: MiniAppEvent, open: Boolean, ambient: String?) {
    val close = { onEvent(node.id, "close", emptyMap()) }
    androidx.compose.animation.AnimatedVisibility(
        visible = open,
        enter = androidx.compose.animation.slideInVertically(
            androidx.compose.animation.core.spring(dampingRatio = 0.9f, stiffness = androidx.compose.animation.core.Spring.StiffnessMediumLow)
        ) { it } + androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(180)),
        exit = androidx.compose.animation.slideOutVertically(androidx.compose.animation.core.tween(300)) { it } +
            androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(260)),
    ) {
        androidx.activity.compose.BackHandler(enabled = open) { close() }
        val colors = rememberArtworkColors(ambient)
        CompositionLocalProvider(LocalMiniAppOnArt provides (ambient != null)) {
            Box(
                Modifier
                    .fillMaxSize()
                    .then(
                        if (ambient != null) Modifier.background(Color(0xFF1C1C1E)).profileAura(colors)
                        else Modifier.background(AppTheme.screenBg)
                    )
                    // Taps on the page stay on the page.
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .statusBarsPadding()
                        .navigationBarsPadding()
                        .padding(start = 28.dp, end = 28.dp, top = 64.dp, bottom = 28.dp),
                    verticalArrangement = Arrangement.spacedBy(spacing(2))
                ) {
                    val title = node.str("title")
                    if (title.isNotBlank()) {
                        Text(
                            text = title,
                            color = miniInk,
                            fontSize = 20.sp,
                            fontFamily = SFRoundedFontFamily,
                            fontWeight = FontWeight.ExtraBold,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    RenderChildren(node, tree, onEvent)
                }
                // The way back down.
                val press = remember { MutableInteractionSource() }
                val pressed by press.collectIsPressedAsState()
                val scale by androidx.compose.animation.core.animateFloatAsState(
                    if (pressed) 0.85f else 1f,
                    androidx.compose.animation.core.spring(dampingRatio = 0.5f),
                    label = "chevronPress",
                )
                Box(
                    Modifier
                        .statusBarsPadding()
                        .padding(start = 16.dp, top = 10.dp)
                        .size(40.dp)
                        .graphicsLayer { scaleX = scale; scaleY = scale }
                        .clip(CircleShape)
                        .background(miniInk.copy(alpha = 0.14f))
                        .clickable(interactionSource = press, indication = null) { close() }
                        .semantics { contentDescription = "Close" },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(com.alline.chat.SFIcons.ChevronDown, null, Modifier.size(20.dp), tint = miniInk)
                }
            }
        }
    }
}

/** Artwork colours per image URL, so reopening a song is instant. */
private val artworkColorCache = object : LinkedHashMap<String, List<Int>>(32, 0.75f, true) {
    override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<Int>>?) = size > 64
}

/**
 * The three main colours of a cover, deepened for white text — null until read.
 *
 * Not the profile aura's picking: that one spreads three different HUES and
 * invents neighbours when a picture has fewer, then tones them to pastels in
 * light mode — which is why covers got colours that weren't in them. Here it
 * is the three biggest colour areas that differ visibly, shades of the main
 * one when there are fewer, and always dark and rich (Apple Music's look).
 */
@Composable
internal fun rememberArtworkColors(url: String?): List<Color>? {
    val context = androidx.compose.ui.platform.LocalContext.current
    var raw by remember(url) { mutableStateOf(url?.let { synchronized(artworkColorCache) { artworkColorCache[it] } }) }
    LaunchedEffect(url) {
        if (url == null || raw != null) return@LaunchedEffect
        runCatching {
            val request = coil.request.ImageRequest.Builder(context)
                .data(url)
                .size(96)
                .allowHardware(false)
                .build()
            val bmp = (coil.Coil.imageLoader(context).execute(request).drawable
                as? android.graphics.drawable.BitmapDrawable)?.bitmap ?: return@runCatching
            val picked = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { pickArtwork(bmp) }
            synchronized(artworkColorCache) { artworkColorCache[url] = picked }
            raw = picked
        }
    }
    return raw?.map { artTone(it) }
}

private fun pickArtwork(bitmap: android.graphics.Bitmap): List<Int> {
    val palette = androidx.palette.graphics.Palette.from(bitmap).maximumColorCount(16).generate()
    val swatches = palette.swatches.sortedByDescending { it.population }
    fun dist(a: Int, b: Int): Int {
        val dr = android.graphics.Color.red(a) - android.graphics.Color.red(b)
        val dg = android.graphics.Color.green(a) - android.graphics.Color.green(b)
        val db = android.graphics.Color.blue(a) - android.graphics.Color.blue(b)
        return dr * dr + dg * dg + db * db
    }
    val picked = ArrayList<Int>(3)
    for (s in swatches) {
        if (picked.size == 3) break
        if (picked.all { dist(it, s.rgb) > 42 * 42 }) picked += s.rgb
    }
    if (picked.isEmpty()) picked += palette.getDominantColor(0xFF3A3A3C.toInt())
    // Fewer than three: lighter and darker shades of the main colour, never new hues.
    while (picked.size < 3) {
        val hsl = FloatArray(3).also { androidx.core.graphics.ColorUtils.colorToHSL(picked[0], it) }
        hsl[2] = (hsl[2] * if (picked.size == 1) 0.7f else 1.35f).coerceIn(0f, 1f)
        picked += androidx.core.graphics.ColorUtils.HSLToColor(hsl)
    }
    return picked
}

/** Deep and rich, so white text reads on it; greys stay grey. */
private fun artTone(c: Int): Color {
    val hsl = FloatArray(3).also { androidx.core.graphics.ColorUtils.colorToHSL(c, it) }
    if (hsl[1] > 0.1f) hsl[1] = hsl[1].coerceIn(0.3f, 0.85f)
    hsl[2] = hsl[2].coerceIn(0.14f, 0.42f)
    return Color(androidx.core.graphics.ColorUtils.HSLToColor(hsl))
}

// ─── Music progress (AllineMusicProgress) ────────────────────────────────────

private fun clock(ms: Int): String {
    val s = (ms.coerceAtLeast(0) + 500) / 1000
    return "${s / 60}:${(s % 60).toString().padStart(2, '0')}"
}

/**
 * Apple Music's scrubber: a thin bar, time played on the left and time left on
 * the right. It follows Alline's own player while its song is the one playing,
 * and thickens under a finger to drag through the preview.
 */
@Composable
private fun RenderMusicProgress(node: MiniAppNode) {
    val id = node.str("song")
    val st = MiniAppMusic.state
    val current = id.isNotBlank() && st.song?.optString("id") == id
    var pos by remember { mutableStateOf(0) }
    var dur by remember { mutableStateOf(0) }
    var drag by remember { mutableStateOf<Float?>(null) }
    LaunchedEffect(current, st.playing, st.index) {
        if (!current) { pos = 0; dur = 0; return@LaunchedEffect }
        while (true) {
            pos = MiniAppMusic.positionMs()
            dur = MiniAppMusic.durationMs()
            kotlinx.coroutines.delay(if (st.playing) 100 else 500)
        }
    }
    val total = if (dur > 0) dur else (node.int("durationMs")?.takeIf { it > 0 } ?: 30_000)
    val live = if (total > 0) (pos.toFloat() / total).coerceIn(0f, 1f) else 0f
    // Glides between readings rather than stepping.
    val smooth by androidx.compose.animation.core.animateFloatAsState(
        live,
        androidx.compose.animation.core.tween(if (st.playing && current) 110 else 200, easing = androidx.compose.animation.core.LinearEasing),
        label = "musicProgress",
    )
    val frac = drag ?: smooth
    val thick by androidx.compose.animation.core.animateDpAsState(if (drag != null) 9.dp else 5.dp, label = "musicThick")
    val ink = miniInk
    val shown = (frac * total).toInt()
    Column(Modifier.fillMaxWidth()) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(28.dp)
                .pointerInput(current) {
                    if (!current) return@pointerInput
                    detectHorizontalDragGestures(
                        onDragStart = { o -> drag = (o.x / size.width).coerceIn(0f, 1f) },
                        onHorizontalDrag = { change, _ -> drag = (change.position.x / size.width).coerceIn(0f, 1f) },
                        onDragEnd = { drag?.let { MiniAppMusic.seekTo(it); pos = (it * total).toInt() }; drag = null },
                        onDragCancel = { drag = null },
                    )
                }
                .pointerInput(current) {
                    if (!current) return@pointerInput
                    detectTapGestures { o ->
                        val f = (o.x / size.width).coerceIn(0f, 1f)
                        MiniAppMusic.seekTo(f); pos = (f * total).toInt()
                    }
                },
            contentAlignment = Alignment.CenterStart
        ) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(thick)
                    .clip(CircleShape)
                    .background(ink.copy(alpha = 0.22f))
            ) {
                Box(
                    Modifier
                        .fillMaxWidth(frac)
                        .fillMaxHeight()
                        .background(ink.copy(alpha = if (drag != null) 1f else 0.82f))
                )
            }
        }
        Row(Modifier.fillMaxWidth()) {
            Text(clock(shown), color = ink.copy(alpha = 0.6f), fontSize = 12.sp, fontFamily = SFFontFamily, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.weight(1f))
            Text("-" + clock(total - shown), color = ink.copy(alpha = 0.6f), fontSize = 12.sp, fontFamily = SFFontFamily, fontWeight = FontWeight.SemiBold)
        }
    }
}
