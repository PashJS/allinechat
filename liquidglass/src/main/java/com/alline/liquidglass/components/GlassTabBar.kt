package com.alline.liquidglass.components

import androidx.compose.animation.core.EaseOut
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.Measured
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.HorizontalAlignmentLine
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.alline.liquidglass.glassDark
import com.alline.liquidglass.GlassBackdrop
import com.alline.liquidglass.GlassFrameLoop
import com.alline.liquidglass.GlassInk
import com.alline.liquidglass.GlassMotion
import com.alline.liquidglass.GlassShape
import com.alline.liquidglass.GlassSpring
import com.alline.liquidglass.GlassState
import com.alline.liquidglass.GlassStyle
import com.alline.liquidglass.GlassStyles
import com.alline.liquidglass.GlassWobble
import com.alline.liquidglass.LocalGlassAccessibility
import com.alline.liquidglass.LocalGlassContentColor
import com.alline.liquidglass.glass
import com.alline.liquidglass.glassSource
import com.alline.liquidglass.rememberGlassBackdrop
import com.alline.liquidglass.rememberGlassWobble
import kotlinx.coroutines.CoroutineScope
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sign

@Immutable
data class GlassTab(val label: String, val icon: ImageVector)

object GlassTabBarDefaults {
    /**
     * How much of the container colour lies over the bar (light theme; dark takes 1.2x):
     * iOS 27's bars are milky.
     */
    const val CONTAINER_ALPHA = 0.48f
}

/**
 * Where each tab lies along the bar, in px from the start of the row. As on iOS a tab is as
 * wide as what's on it plus an even share of the room left, so the gaps between them are
 * even and "Accessories" gets far more of the bar than "New"; when even that doesn't fit,
 * each gets the bar in proportion to what's on it. Positions in between are tab indices
 * with a fraction: the indicator at 1.5 sits halfway between the second tab and the third,
 * as wide as halfway between theirs.
 */
private class TabSpans {
    private var lefts = FloatArray(0)
    private var widths = FloatArray(0)
    var version = 0
        private set

    /** Called once the tabs are placed somewhere new. */
    var changed: () -> Unit = {}

    val count: Int get() = widths.size

    fun set(l: FloatArray, w: FloatArray) {
        if (l.contentEquals(lefts) && w.contentEquals(widths)) return
        lefts = l
        widths = w
        version++
    }

    private fun centre(i: Int) = lefts[i] + widths[i] / 2f

    /** The middle of the indicator at [p]. */
    fun centreAt(p: Float): Float {
        val n = count
        if (n == 0) return 0f
        if (p <= 0f) return centre(0) + p * widths[0]
        if (p >= n - 1) return centre(n - 1) + (p - (n - 1)) * widths[n - 1]
        val i = p.toInt()
        val f = p - i
        return centre(i) + (centre(i + 1) - centre(i)) * f
    }

    /** The indicator's width at [p]. */
    fun widthAt(p: Float): Float {
        val n = count
        if (n == 0) return 0f
        val q = p.coerceIn(0f, (n - 1).toFloat())
        val i = q.toInt().coerceAtMost(n - 1)
        if (i == n - 1) return widths[i]
        return widths[i] + (widths[i + 1] - widths[i]) * (q - i)
    }

    /** The position whose middle is at [x]: [centreAt] turned round. */
    fun positionAt(x: Float): Float {
        val n = count
        if (n == 0) return 0f
        if (x <= centre(0)) return (x - centre(0)) / widths[0]
        for (i in 0 until n - 1) {
            if (x <= centre(i + 1)) return i + (x - centre(i)) / (centre(i + 1) - centre(i)).coerceAtLeast(1f)
        }
        return (n - 1) + (x - centre(n - 1)) / widths[n - 1]
    }

    /** The tab under [x]. */
    fun tabAt(x: Float): Int {
        for (i in 0 until count) if (x < lefts[i] + widths[i]) return i
        return (count - 1).coerceAtLeast(0)
    }
}

/**
 * Everything that moves in the tab bar, placed from the animation frames so nothing
 * recomposes: the indicator (its jelly physics live in [wobble]), the bar's grow and lean,
 * and the interactive highlight.
 */
private class TabBarMotion(scope: CoroutineScope, val bar: GlassState, val row: GlassState, val lens: GlassState) {
    var wobble: GlassWobble? = null
    val spans = TabSpans()
    /** Tabs run top to bottom: every "along" below is y, every "across" x. */
    var vertical = false
    /** The bar's length along its tabs (its width, or its height when vertical). */
    var width = 1f
    var pad = 0f
    var reduceMotion = false
    var barH = 1f
    var rowH = 1f
    var grow = 0f
    var leanMost = 0f
    private var drift = 0f

    // The lean follows the drag as the indicator does and eases back with damping 1,
    // stiffness 300 (Kyant's); his highlight fades with damping 0.5, stiffness 300.
    private val lean = GlassSpring(LEAN_FOLLOW, 1f)
    private val glow = GlassSpring(300f, 0.5f)

    // The indicator's width chases the width of the tabs under it a little late and a
    // little past, so going from a short tab to a long one it swells with a small wobble
    // that hides the change, as iOS's does.
    private val span = GlassSpring(SPAN_STIFFNESS, SPAN_DAMPING, Float.NaN)
    private val loop = GlassFrameLoop(scope) { dt -> step(dt) }

    val leaning: Float get() = lean.value

    /** The finger on the indicator dragged [dx] px further. */
    fun drag(dx: Float) {
        drift += dx
        val f = (drift / width).coerceIn(-1f, 1f)
        lean.set(LEAN_FOLLOW, 1f)
        lean.target = leanMost * sign(f) * EaseOut.transform(abs(f))
        loop.start()
    }

    fun hold(on: Boolean) {
        glow.target = if (on) 1f else 0f
        if (!on) {
            drift = 0f
            lean.set(300f, 1f)
            lean.target = 0f
        }
        loop.start()
    }

    private fun step(dt: Float): Boolean {
        lean.step(dt)
        glow.step(dt)
        if (!span.value.isNaN()) span.step(dt)
        val done = lean.settled(0.05f) && glow.settled(0.001f) && (span.value.isNaN() || span.settled(0.1f))
        if (done) {
            lean.snapTo(lean.target)
            glow.snapTo(glow.target)
            if (!span.value.isNaN()) span.snapTo(span.target)
        }
        place()
        return done
    }

    /** The middle of the indicator, in the bar, before it leans. */
    fun indicatorCentre(): Float = pad + spans.centreAt(wobble?.value ?: 0f)

    /** Half the indicator's width as it is now. */
    fun indicatorHalf(): Float = (if (span.value.isNaN()) spans.widthAt(wobble?.value ?: 0f) else span.value) / 2f

    fun place() {
        val w = wobble ?: return
        // not laid out yet: nothing to place it by
        if (spans.count == 0) return
        val p = w.press
        val l = lean.value
        val g = glow.value.coerceAtLeast(0f)
        // the bar grows 16 dp wider while held and leans after the drag, icons and all
        val k = 1f + grow / width * p
        val leanBy = if (vertical) Offset(0f, l) else Offset(l, 0f)
        bar.setScale(k)
        bar.offset = leanBy
        bar.setContent(k, leanBy)
        // the interactive highlight sits on the indicator
        val cx = pad + spans.centreAt(w.value) + l
        bar.glow = g
        bar.glowCenter = if (vertical) Offset(barH / 2f, cx) else Offset(cx, barH / 2f)
        // the hidden accent row gains its own lens while held, and leans too
        row.press = p
        row.morph = p
        row.offset = leanBy
        row.setContent(1f, leanBy)
        row.glow = g
        row.glowCenter = if (vertical) Offset(rowH / 2f, cx) else Offset(cx, rowH / 2f)
        // the indicator: grows to 78/56, squashes with its speed, wobbles — the
        // wobble's X is the direction of travel, so a vertical bar turns it round
        lens.press = p
        lens.morph = p
        lens.scaleX = if (vertical) w.scaleY else w.scaleX
        lens.scaleY = if (vertical) w.scaleX else w.scaleY
        // laid out across the whole bar, it is cut down to the width of the tabs under it
        val target = spans.widthAt(w.value)
        if (span.value.isNaN() || reduceMotion) {
            span.snapTo(target)
        } else if (target != span.target) {
            span.target = target
            loop.start()
        }
        if (vertical) {
            lens.resizeX = 1f
            lens.resizeY = (span.value / width).coerceAtLeast(0.01f)
            lens.offset = Offset(0f, cx - width / 2f)
        } else {
            // Reset the other axis too: after a turn from the side rail it still held
            // the rail's squeeze, and the indicator came back flattened.
            lens.resizeY = 1f
            lens.resizeX = (span.value / width).coerceAtLeast(0.01f)
            lens.offset = Offset(cx - width / 2f, 0f)
        }
    }

    private companion object {
        const val LEAN_FOLLOW = GlassWobble.FOLLOW
        const val SPAN_STIFFNESS = 520f
        const val SPAN_DAMPING = 0.55f
    }
}

/**
 * iOS 26 tab bar, built as Kyant's `LiquidBottomTabs` (what `:app` ships), layer for layer:
 *
 *  - The bar: glass with vibrancy, 8 dp of frost and Kyant's lens (24 dp drawn into a 24 dp
 *    rim), under a faint container colour ([containerAlpha], light or dark with the system
 *    theme; Kyant's is 40 %, which reads as tinted). While the indicator is held it grows
 *    16 dp wider and leans up to 4 dp after the drag.
 *  - A hidden copy of the bar, 56 dp tall: the same glass gaining its own lens while held,
 *    with the icons in the accent colour. Only the indicator sees it.
 *  - The indicator looks through the page and that copy: at rest a faint pill showing the
 *    accent icons; held, it grows to 78/56 and becomes a clear lens (14 dp drawn into a
 *    10 dp rim, chromatic aberration towards its corners, inner shadow, shadow), squashing
 *    and wobbling with its speed ([GlassWobble], Kyant's damped drag). Icons grow 1.2x.
 *  - Drag the indicator to move it; tap a tab to send it there. The highlight brightens the
 *    bar round the indicator while it is dragged.
 *  - Tabs are as wide as what's on them plus an even share of the rest, as iOS's are, and
 *    the indicator is as wide as the tab under it: going between a short tab and a long one
 *    its width follows a little late and a little past, a small wobble that hides the change.
 *
 * [minimized] shrinks the bar to icons only, as when the content scrolls.
 */
@Composable
fun GlassTabBar(
    tabs: List<GlassTab>,
    selected: Int,
    onSelect: (Int) -> Unit,
    backdrop: GlassBackdrop,
    modifier: Modifier = Modifier,
    accent: Color = Color(0xFF0A84FF),
    style: GlassStyle = GlassStyles.Bar,
    minimized: Boolean = false,
    containerAlpha: Float = GlassTabBarDefaults.CONTAINER_ALPHA,
) = TabBar(tabs.size, selected, onSelect, backdrop, modifier, accent, style, minimized, containerAlpha, null, 64.dp, null, true, false, true) { color, iconScale, mini, rowModifier, tappable ->
    TabRow(tabs, selected, color ?: Color.Black, mini, iconScale, rowModifier, onSelect = if (tappable) onSelect else null)
}

/**
 * The same tab bar with tabs of the app's own ([content], one child per tab, as Kyant's
 * `LiquidBottomTabs` takes them; each is as wide as what's on it plus an even share of the
 * rest, whatever weight it asks for): drawn on the bar as they are, and seen by the
 * indicator in the [accent] colour. [content] gets how much the icons grow while the
 * indicator is held, and whether it is the bar's own copy (interactive) or the one only the
 * indicator sees, which must not take touches. [containerColor] replaces the bar's faint
 * container colour.
 */
@Composable
fun GlassTabBar(
    count: Int,
    selected: Int,
    onSelect: (Int) -> Unit,
    backdrop: GlassBackdrop,
    modifier: Modifier = Modifier,
    accent: Color = Color(0xFF0A84FF),
    style: GlassStyle = GlassStyles.Bar,
    containerColor: Color? = null,
    /** The bar's height; the indicator keeps the footer's 4 dp inset inside it. */
    barHeight: Dp = 64.dp,
    /** Where the indicator's centre is, in px from the bar's left edge, every frame it moves. */
    onIndicatorMoved: ((centrePx: Float) -> Unit)? = null,
    /** False: the bar draws no glass of its own (its labels and indicator still do), for a
     *  bar that sits on glass the app draws itself. */
    barGlass: Boolean = true,
    /** Tabs top to bottom (a side rail): [barHeight] is then the bar's width. */
    vertical: Boolean = false,
    /** False: holding the indicator grows only the indicator — the bar and its tabs stay put. */
    holdGrow: Boolean = true,
    content: @Composable RowScope.(iconScale: () -> Float, interactive: Boolean) -> Unit,
) = TabBar(count, selected, onSelect, backdrop, modifier, accent, style, false, GlassTabBarDefaults.CONTAINER_ALPHA, containerColor, barHeight, onIndicatorMoved, barGlass, vertical, holdGrow) { color, iconScale, _, rowModifier, tappable ->
    // on the bar the tabs colour themselves; the pill sees them all in the accent
    TabsLayout(rowModifier.then(if (!tappable && color != null) Modifier.tinted(color) else Modifier)) {
        content(iconScale, tappable)
    }
}

@Composable
private fun TabBar(
    tabCount: Int,
    selected: Int,
    onSelect: (Int) -> Unit,
    backdrop: GlassBackdrop,
    modifier: Modifier,
    accent: Color,
    style: GlassStyle,
    minimized: Boolean,
    containerAlpha: Float,
    containerColor: Color?,
    fullHeight: Dp,
    onIndicatorMoved: ((Float) -> Unit)?,
    barGlass: Boolean,
    vertical: Boolean,
    holdGrow: Boolean,
    // the tabs: in [color] (null: as they are), on the bar or (not tappable) seen by the pill
    row: @Composable (color: Color?, iconScale: () -> Float, mini: Float, modifier: Modifier, tappable: Boolean) -> Unit,
) {
    val density = LocalDensity.current
    val reduce = LocalGlassAccessibility.current.reduceMotion
    val scope = rememberCoroutineScope()
    val count = tabCount.coerceAtLeast(1)
    val mini by animateFloatAsState(if (minimized) 1f else 0f, GlassMotion.reduced(GlassMotion.morph, reduce), label = "mini")
    var dragging by remember { mutableStateOf(false) }
    val onSelected by rememberUpdatedState(onSelect)
    val current by rememberUpdatedState(selected)

    val dark = glassDark()
    val ink = if (dark) Color.White else GlassInk.Dark
    // the dark bar keeps a little more of its colour, or it washes out over bright pages; a
    // lifted grey, as iOS 27's, not black
    val container = containerColor ?: if (dark) {
        Color(0xFF2C2C2E).copy(alpha = (containerAlpha * 1.1f).coerceIn(0f, 1f))
    } else {
        Color(0xFFFAFAFA).copy(alpha = containerAlpha.coerceIn(0f, 1f))
    }
    val barStyle = remember(style, container) {
        style.copy(lightTint = container, darkTint = container, adaptive = false)
    }
    val rowRest = remember(barStyle) { barStyle.copy(refraction = 0.dp, highlight = 0f, shadowAlpha = 0f) }
    val rowHeld = remember(barStyle) { barStyle.copy(shadowAlpha = 0f) }
    // the indicator at rest: a pill a little darker than the bar, as iOS 27's (never quite
    // clear, or its body, the accent icons, would be skipped as if it showed only the page)
    val pillRest = remember(dark) {
        val shade = Color.Black.copy(alpha = if (dark) 0.2f else 0.07f)
        GlassStyle(
            blur = 0.dp, bevel = 10.dp, refraction = 0.dp, saturation = 1f, lift = 0f, highlight = 0f,
            shadowAlpha = 0f, adaptive = false, lightTint = shade, darkTint = shade,
        )
    }

    val bar = remember { GlassState() }
    val row = remember { GlassState() }
    val lens = remember { GlassState() }
    val motion = remember(scope) { TabBarMotion(scope, bar, row, lens) }
    motion.spans.changed = { motion.place() }
    val underPill = rememberGlassBackdrop()
    val indicatorMoved by rememberUpdatedState(onIndicatorMoved)
    val wobble = rememberGlassWobble(selected.toFloat(), 0f..(count - 1).toFloat(), pressedScale = 78f / 56f) {
        motion.place()
        val w = motion.wobble
        val report = indicatorMoved
        if (w != null && report != null) report(motion.spans.centreAt(w.value) + motion.pad)
    }
    motion.wobble = wobble
    LaunchedEffect(selected) {
        if (!dragging && abs(wobble.targetValue - selected) > 0.01f) wobble.hopTo(selected.toFloat())
    }

    // 64 dp for the footer; shorter bars keep the same 4 dp around the indicator,
    // so it never spills over the bar's edge.
    val barHeight = (fullHeight.value - 12f * mini).dp
    val pillHeight = barHeight - 8.dp

    BoxWithConstraints(
        if (vertical) modifier.fillMaxHeight().width(barHeight) else modifier.fillMaxWidth().height(barHeight),
        contentAlignment = if (vertical) Alignment.TopCenter else Alignment.CenterStart,
    ) {
        val pad = with(density) { 4.dp.toPx() }
        val width = (if (vertical) constraints.maxHeight else constraints.maxWidth).toFloat().coerceAtLeast(1f)
        motion.vertical = vertical
        motion.width = width
        motion.pad = pad
        motion.reduceMotion = reduce
        motion.barH = with(density) { barHeight.toPx() }
        motion.rowH = with(density) { pillHeight.toPx() }
        motion.grow = if (holdGrow) with(density) { 16.dp.toPx() } else 0f
        motion.leanMost = with(density) { 4.dp.toPx() }
        SideEffect { motion.place() }
        val iconScale = if (holdGrow) { { 1f + 0.2f * wobble.press } } else { { 1f } }

        // The bar.
        Box(
            Modifier
                .fillMaxSize()
                .then(if (barGlass) Modifier.glass(backdrop, bar, GlassShape.Capsule, barStyle) else Modifier)
                .pointerInput(count) {
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        val spans = motion.spans
                        val centre = motion.indicatorCentre() + motion.leaning
                        val along = { o: Offset -> if (vertical) o.y else o.x }
                        // the indicator is dragged; the tabs are tapped
                        val onIndicator = abs(along(down.position) - centre) < motion.indicatorHalf()
                        if (onIndicator) {
                            dragging = true
                            wobble.press()
                            motion.hold(true)
                        }
                        var last = down.position
                        var moved = 0f
                        var lifted: Offset? = null
                        while (true) {
                            val change = awaitPointerEvent(PointerEventPass.Main).changes.firstOrNull { it.id == down.id } ?: break
                            val dx = along(change.position) - along(last)
                            last = change.position
                            moved += abs(change.positionChange().x) + abs(change.positionChange().y)
                            if (onIndicator) {
                                // across tabs of other widths it moves as far as the finger
                                wobble.moveTo(spans.positionAt(spans.centreAt(wobble.targetValue) + dx))
                                motion.drag(dx)
                                change.consume()
                            }
                            if (!change.pressed) {
                                lifted = change.position
                                break
                            }
                        }
                        if (onIndicator) {
                            val target = wobble.targetValue.roundToInt().coerceIn(0, count - 1)
                            wobble.hopTo(target.toFloat())
                            motion.hold(false)
                            dragging = false
                            if (target != current) onSelected(target)
                        } else if (lifted != null && moved < viewConfiguration.touchSlop &&
                            (if (vertical) lifted.x in 0f..size.width.toFloat() else lifted.y in 0f..size.height.toFloat())
                        ) {
                            val tab = spans.tabAt(along(lifted) - pad).coerceIn(0, count - 1)
                            if (tab != current) onSelected(tab)
                        }
                    }
                },
        ) {
            // the bar's own tabs say where each lies, for the indicator, taps and drags
            CompositionLocalProvider(LocalGlassContentColor provides ink, LocalTabSpans provides motion.spans, LocalTabsVertical provides vertical) {
                row(
                    ink, iconScale, mini,
                    Modifier
                        .fillMaxSize()
                        .onGlass(bar)
                        .padding(4.dp),
                    true,
                )
            }
        }
        // The hidden accent copy: never shown itself, it is what the indicator sees.
        Box(
            (if (vertical) Modifier.fillMaxHeight().width(pillHeight) else Modifier.fillMaxWidth().height(pillHeight))
                .clearAndSetSemantics { }
                .alpha(0f)
                .glassSource(underPill, behind = backdrop)
                .glass(backdrop, row, GlassShape.Capsule, rowRest, morphTo = rowHeld)
        ) {
            CompositionLocalProvider(LocalTabsVertical provides vertical) {
                row(
                    accent, iconScale, mini,
                    Modifier
                        .fillMaxSize()
                        .onGlass(row)
                        .then(if (vertical) Modifier.padding(vertical = 4.dp) else Modifier.padding(horizontal = 4.dp)),
                    false,
                )
            }
        }
        // The indicator, laid out across the bar; its glass state cuts it down to the tabs
        // under it and moves it there.
        Box(
            (if (vertical) Modifier.fillMaxHeight().width(pillHeight) else Modifier.fillMaxWidth().height(pillHeight))
                .glass(underPill, lens, GlassShape.Capsule, pillRest, morphTo = GlassStyles.Lens)
        )
    }
}

/** Everything drawn here in [color] alone, keeping its alpha. */
private fun Modifier.tinted(color: Color): Modifier = drawWithContent {
    val paint = Paint().apply { colorFilter = ColorFilter.tint(color) }
    drawIntoCanvas { canvas ->
        canvas.saveLayer(Rect(Offset.Zero, size), paint)
        this@drawWithContent.drawContent()
        canvas.restore()
    }
}

/** The tabs, in one colour; the bar draws them in ink, the pill sees them in the accent. */
@Composable
private fun TabRow(
    tabs: List<GlassTab>,
    selectedIndex: Int,
    color: Color,
    mini: Float,
    iconScale: () -> Float,
    modifier: Modifier,
    onSelect: ((Int) -> Unit)?,
) {
    TabsLayout(modifier) {
        tabs.forEachIndexed { i, tab ->
            Column(
                Modifier
                    .fillMaxHeight()
                    .then(
                        if (onSelect == null) Modifier else Modifier.semantics {
                            role = Role.Tab
                            selected = i == selectedIndex
                            onClick(tab.label) {
                                onSelect(i)
                                true
                            }
                        }
                    )
                    .graphicsLayer {
                        val k = iconScale()
                        scaleX = k
                        scaleY = k
                    },
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                GlassIcon(tab.icon, tab.label, size = 24.dp, tint = color)
                if (mini < 0.99f) {
                    GlassLabel(
                        tab.label,
                        Modifier
                            .padding(top = 2.dp)
                            .graphicsLayer { alpha = 1f - mini },
                        size = 10.sp,
                        weight = FontWeight.SemiBold,
                        color = color,
                    )
                }
            }
        }
    }
}

/** Where [TabsLayout] reports its tabs; only the bar's own copy of them does. */
private val LocalTabSpans = staticCompositionLocalOf<TabSpans?> { null }

/** The tabs run top to bottom (a vertical bar). */
private val LocalTabsVertical = staticCompositionLocalOf { false }

/** A tab's weight means nothing in [TabsLayout]: it sizes tabs by what's on them. */
private object TabsScope : RowScope {
    override fun Modifier.weight(weight: Float, fill: Boolean): Modifier = this
    override fun Modifier.align(alignment: Alignment.Vertical): Modifier = this
    override fun Modifier.alignBy(alignmentLine: HorizontalAlignmentLine): Modifier = this
    override fun Modifier.alignByBaseline(): Modifier = this
    override fun Modifier.alignBy(alignmentLineBlock: (Measured) -> Int): Modifier = this
}

/**
 * The tabs side by side, each as wide as what's on it (its widest line, label or icon)
 * plus an even share of the room left: even gaps, as iOS lays its tab bars out. If they
 * don't fit, each gets the row in proportion to what's on it.
 */
@Composable
private fun TabsLayout(modifier: Modifier, content: @Composable RowScope.() -> Unit) {
    val spans = LocalTabSpans.current
    val vertical = LocalTabsVertical.current
    val reported = remember { intArrayOf(-1) }
    if (vertical) {
        // The same sizing turned on its side: each tab as tall as what's on it plus an
        // even share of the room left.
        Layout(
            content = { TabsScope.content() },
            modifier = if (spans == null) modifier else modifier.onPlaced {
                if (reported[0] != spans.version) {
                    reported[0] = spans.version
                    spans.changed()
                }
            },
        ) { measurables, constraints ->
            val n = measurables.size
            val total = constraints.maxHeight.toFloat()
            val boundedW = constraints.hasBoundedWidth
            val natural = FloatArray(n) {
                measurables[it].maxIntrinsicHeight(if (boundedW) constraints.maxWidth else Constraints.Infinity).toFloat()
            }
            val sum = natural.sum()
            val heights = if (sum <= total) {
                val extra = (total - sum) / n.coerceAtLeast(1)
                FloatArray(n) { natural[it] + extra }
            } else {
                FloatArray(n) { if (sum > 0f) total * natural[it] / sum else total / n }
            }
            val tops = FloatArray(n)
            var y = 0f
            val placeables = measurables.mapIndexed { i, m ->
                tops[i] = y
                val t = y.roundToInt()
                y += heights[i]
                val h = (y.roundToInt() - t).coerceAtLeast(0)
                m.measure(Constraints(if (boundedW) constraints.maxWidth else 0, constraints.maxWidth, h, h))
            }
            spans?.set(tops, heights)
            val width = if (boundedW) constraints.maxWidth else (placeables.maxOfOrNull { it.width } ?: 0)
            layout(width, constraints.maxHeight) {
                placeables.forEachIndexed { i, p ->
                    p.place((width - p.width) / 2, tops[i].roundToInt())
                }
            }
        }
        return
    }
    Layout(
        content = { TabsScope.content() },
        modifier = if (spans == null) modifier else modifier.onPlaced {
            if (reported[0] != spans.version) {
                reported[0] = spans.version
                spans.changed()
            }
        },
    ) { measurables, constraints ->
        val n = measurables.size
        val total = constraints.maxWidth.toFloat()
        val bounded = constraints.hasBoundedHeight
        val natural = FloatArray(n) {
            measurables[it].maxIntrinsicWidth(if (bounded) constraints.maxHeight else Constraints.Infinity).toFloat()
        }
        val sum = natural.sum()
        val widths = if (sum <= total) {
            val extra = (total - sum) / n.coerceAtLeast(1)
            FloatArray(n) { natural[it] + extra }
        } else {
            FloatArray(n) { if (sum > 0f) total * natural[it] / sum else total / n }
        }
        val lefts = FloatArray(n)
        var x = 0f
        val placeables = measurables.mapIndexed { i, m ->
            lefts[i] = x
            val l = x.roundToInt()
            x += widths[i]
            val w = (x.roundToInt() - l).coerceAtLeast(0)
            m.measure(Constraints(w, w, if (bounded) constraints.maxHeight else 0, constraints.maxHeight))
        }
        spans?.set(lefts, widths)
        val height = if (bounded) constraints.maxHeight else (placeables.maxOfOrNull { it.height } ?: 0)
        layout(constraints.maxWidth, height) {
            placeables.forEachIndexed { i, p ->
                p.place(lefts[i].roundToInt(), (height - p.height) / 2)
            }
        }
    }
}
