package com.alline.liquidglass.components

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.RenderEffect
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.toSize
import com.alline.liquidglass.glassDark
import com.alline.liquidglass.GlassBackdrop
import com.alline.liquidglass.GlassFrameLoop
import com.alline.liquidglass.GlassHaptics
import com.alline.liquidglass.GlassInk
import com.alline.liquidglass.GlassMath
import com.alline.liquidglass.GlassShape
import com.alline.liquidglass.GlassSpring
import com.alline.liquidglass.GlassState
import com.alline.liquidglass.GlassStyle
import com.alline.liquidglass.GlassStyles
import com.alline.liquidglass.GlassSurface
import com.alline.liquidglass.LocalGlassAccessibility
import com.alline.liquidglass.LocalGlassContentColor
import com.alline.liquidglass.contentColor
import com.alline.liquidglass.glass
import com.alline.liquidglass.rememberGlassBackdrop
import com.alline.liquidglass.rememberGlassState
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
/**
 * One command in a [GlassMenu]: its symbol leads the row and its label follows, as on
 * iOS 26. [subtitle] is a second, smaller line; [checked] puts a checkmark in the symbol's
 * place; [destructive] draws it red. With [submenu] the row opens a nested menu instead
 * (it shows a chevron) and [onClick] is not called.
 */
@Immutable
data class GlassMenuItem(
    val label: String,
    val icon: ImageVector? = null,
    val destructive: Boolean = false,
    val subtitle: String? = null,
    val checked: Boolean = false,
    val enabled: Boolean = true,
    val submenu: List<GlassMenuSection>? = null,
    val onClick: () -> Unit = {},
    /** The symbol's own colour (a status's dot, a custom icon colour); null = the menu's ink. */
    val iconColor: Color? = null,
    /** The label's own colour; null = the menu's ink. */
    val labelColor: Color? = null,
)

/**
 * A group of menu items, set apart from the next by a thin line. [title] is a small heading
 * above it. With [compact], its items sit side by side as symbols over short labels, as the
 * row of quick actions at the top of iOS menus.
 */
@Immutable
data class GlassMenuSection(
    val items: List<GlassMenuItem>,
    val title: String? = null,
    val compact: Boolean = false,
)

/** Sizes of iOS 26 menus, in dp (points). */
internal object MenuMetrics {
    val Width = 250.dp
    /** Corner radius of the menu's glass. */
    val Radius = 30.dp
    /** Space above the first row and below the last. */
    val PadV = 8.dp
    /** Space between the glass's edge and a row's highlight. */
    val PadH = 8.dp
    val Row = 44.dp
    val RowWithSubtitle = 58.dp
    val Cell = 64.dp
    val Title = 30.dp
    val Separator = 13.dp
    /** From a highlight's edge to the symbol, and the symbol's column. */
    val Leading = 12.dp
    val IconBox = 24.dp
    val Gap = 10.dp
    /** Nearest a menu comes to the screen's edges. */
    val Margin = 8.dp
}

internal enum class SlotKind { Row, Cell, Title, Separator, Header }

/** A place in a laid-out menu, in px from its top left; rows span the highlight's width. */
internal class MenuSlot(val kind: SlotKind, val item: GlassMenuItem?, val rect: Rect) {
    val selectable: Boolean
        get() = kind == SlotKind.Header || ((kind == SlotKind.Row || kind == SlotKind.Cell) && item?.enabled == true)
}

/** A menu laid out: its size and every row, cell, heading and line in it, in px. */
internal class MenuLayout(val size: Size, val slots: List<MenuSlot>) {
    /** The selectable slot under [p] (menu px), or -1. Rows reach a px past their edges. */
    fun hit(p: Offset): Int {
        if (p.x < 0f || p.x > size.width) return -1
        for (i in slots.indices) {
            val s = slots[i]
            if (!s.selectable) continue
            val r = s.rect
            val inX = s.kind != SlotKind.Cell || p.x in r.left..r.right
            if (inX && p.y >= r.top - 1f && p.y < r.bottom + 1f) return i
        }
        return -1
    }
}

/**
 * Lays [sections] out as an iOS 26 menu [width] px wide: rows of symbol and label, compact
 * sections as cells side by side, titles above their sections and a thin line between
 * sections. [header] (a submenu's own row) leads, in bold. [reversed] puts the first item
 * last, nearest the button, for a menu opening upwards.
 */
internal fun layoutMenu(
    sections: List<GlassMenuSection>,
    width: Float,
    density: Density,
    header: GlassMenuItem? = null,
    reversed: Boolean = false,
): MenuLayout = with(density) {
    val padH = MenuMetrics.PadH.toPx()
    val slots = ArrayList<MenuSlot>()
    var y = MenuMetrics.PadV.toPx()
    val shown = sections.filter { it.items.isNotEmpty() }
        .let { list -> if (reversed) list.reversed().map { if (it.compact) it else it.copy(items = it.items.reversed()) } else list }
    if (header != null) {
        val h = MenuMetrics.Row.toPx()
        slots += MenuSlot(SlotKind.Header, header, Rect(padH, y, width - padH, y + h))
        y += h
    }
    shown.forEachIndexed { i, section ->
        if (i > 0 || header != null) {
            val h = MenuMetrics.Separator.toPx()
            slots += MenuSlot(SlotKind.Separator, null, Rect(padH, y, width - padH, y + h))
            y += h
        }
        if (section.title != null) {
            val h = MenuMetrics.Title.toPx()
            slots += MenuSlot(SlotKind.Title, GlassMenuItem(section.title), Rect(padH, y, width - padH, y + h))
            y += h
        }
        if (section.compact) {
            val h = MenuMetrics.Cell.toPx()
            val cellW = (width - 2f * padH) / section.items.size
            section.items.forEachIndexed { j, item ->
                val l = padH + j * cellW
                slots += MenuSlot(SlotKind.Cell, item, Rect(l, y, l + cellW, y + h))
            }
            y += h
        } else {
            for (item in section.items) {
                val h = (if (item.subtitle != null) MenuMetrics.RowWithSubtitle else MenuMetrics.Row).toPx()
                slots += MenuSlot(SlotKind.Row, item, Rect(padH, y, width - padH, y + h))
                y += h
            }
        }
    }
    y += MenuMetrics.PadV.toPx()
    MenuLayout(Size(width, y), slots)
}

/**
 * Where a menu of [size] goes for a button at [anchor] on a screen of [screen] (all px):
 * it grows out of the button, covering it, so its corner nearest the button sits on the
 * button's (right edges together for a button on the right half, left edges otherwise; top
 * edges together when it fits below, bottom edges otherwise), kept [margin] inside
 * [top] .. [bottom]. Returns the menu's rect and whether it opens upwards.
 */
internal fun placeMenu(anchor: Rect, size: Size, screen: Size, margin: Float, top: Float, bottom: Float): Pair<Rect, Boolean> {
    val onRight = anchor.center.x > screen.width / 2f
    val left = (if (onRight) anchor.right - size.width else anchor.left)
        .coerceIn(margin, max(margin, screen.width - margin - size.width))
    val lowest = screen.height - bottom - margin
    val highest = top + margin
    val downward = anchor.top + size.height <= lowest || anchor.center.y < screen.height / 2f
    val y = if (downward) {
        anchor.top.coerceAtMost(lowest - size.height).coerceAtLeast(highest)
    } else {
        (anchor.bottom - size.height).coerceAtLeast(highest)
    }
    return Rect(left, y, left + size.width, y + size.height) to !downward
}

/** A highlight moving between rows on springs: it glides from one to the next. */
internal class MenuHighlight {
    val left = GlassSpring(K, D)
    val top = GlassSpring(K, D)
    val right = GlassSpring(K, D)
    val bottom = GlassSpring(K, D)
    val alpha = GlassSpring(FADE, 1f)
    private val all = arrayOf(left, top, right, bottom, alpha)

    fun show(r: Rect) {
        // appearing from nothing it starts where it is going
        if (alpha.value < 0.05f) {
            left.snapTo(r.left); top.snapTo(r.top); right.snapTo(r.right); bottom.snapTo(r.bottom)
        }
        left.target = r.left; top.target = r.top; right.target = r.right; bottom.target = r.bottom
        alpha.target = 1f
    }

    fun hide() {
        alpha.target = 0f
    }

    fun clear() {
        alpha.snapTo(0f)
    }

    fun step(dt: Float, snap: Boolean): Boolean {
        var done = true
        for (s in all) {
            if (snap) s.snapTo(s.target) else s.step(dt)
            if (!s.settled(if (s === alpha) 0.002f else 0.25f)) done = false
        }
        return done
    }

    val rect: Rect get() = Rect(left.value, top.value, right.value, bottom.value)

    private companion object {
        // glides over in about a tenth of a second and never past: it keeps up with a finger
        // sweeping down the menu, and comes and goes as quickly
        val K = GlassMath.stiffness(0.13f)
        const val D = 1f
        val FADE = GlassMath.stiffness(0.12f)
    }
}

/** A nested menu open over its parent row. */
internal class MenuLevel(val item: GlassMenuItem, val source: Rect)

/**
 * An iOS 26 menu (`UIMenu` from a bar button, the ⋯ menu): a [GlassMenuButton] opens it and
 * a [GlassMenuHost] above the screen draws it; this holds where it is and how far it has
 * opened. Everything it moves is stepped once per display frame; nothing recomposes while
 * it opens, follows a finger or closes.
 */
@Stable
class GlassMenuState internal constructor(private val scope: CoroutineScope, private val reduceMotion: Boolean) {
    /** True from opening until the menu has shrunk back into its button. */
    var showing by mutableStateOf(false)
        private set

    /** True while the menu is open (not while it closes). */
    var isOpen by mutableStateOf(false)
        private set

    // what the button holds and how it looks; its place in root px
    internal var sections by mutableStateOf<List<GlassMenuSection>>(emptyList())
        private set
    internal var anchor by mutableStateOf(Rect.Zero)
        private set
    internal var icon by mutableStateOf<ImageVector?>(null)
        private set
    internal var iconSize by mutableStateOf(22.dp)
        private set
    internal var buttonStyle by mutableStateOf(GlassStyles.Regular)
        private set

    /** The button's glass: hidden while the menu is out, the menu's glass being the button's. */
    internal var button: GlassState? = null
        private set

    // what a command picked as the menu closes changed: shown once the menu has closed
    private var waiting: List<GlassMenuSection>? = null
    private var pending = false

    /** The open submenu, if any. */
    internal var level by mutableStateOf<MenuLevel?>(null)
        private set

    // geometry, kept by the host, in host px
    internal var hostOrigin = Offset.Zero
    internal var panelRect = Rect.Zero
    internal var panelLayout: MenuLayout? = null
    internal var cardRect = Rect.Zero
    internal var cardLayout: MenuLayout? = null
    internal var touchSlop = 18f
    internal var stretchLimit = 84f
    internal var haptic: (() -> Unit)? = null

    /**
     * Touches the open menu leaves alone (host px): what is under the menu's host
     * keeps them, e.g. a reaction bar shown beside a menu opened over a message.
     * Everywhere else a touch outside the menu closes it, as usual.
     */
    var passThrough: ((Offset) -> Boolean)? = null
    internal var onFrame: (() -> Unit)? = null

    /** Off for screenshots and tests, which step the motion themselves ([advance]). */
    internal var animate = true

    // motion, fitted to Apple's own footage of the menu (README): the glass's width, height
    // and place each on their own spring; the rows' lens; the button taking the glass back
    private val growW = GlassSpring(OPEN_W.k, OPEN_W.d)
    private val growH = GlassSpring(OPEN_H.k, OPEN_H.d)
    private val travel = GlassSpring(OPEN_C.k, OPEN_C.d)
    private val reveal = GlassSpring(REVEAL_OPEN.k, REVEAL_OPEN.d)
    // the button taking the drop back: its size and place relative to the button, settling
    private val landX = GlassSpring(LANDING.k, LANDING.d)
    private val landY = GlassSpring(LANDING.k, LANDING.d)
    private val landDx = GlassSpring(LANDING.k, LANDING.d)
    private val landDy = GlassSpring(LANDING.k, LANDING.d)
    private val sub = GlassSpring(SUB_OPEN_K, SUB_OPEN_D)
    internal val panelLight = MenuHighlight()
    internal val cardLight = MenuHighlight()
    private val stretchX = GlassSpring(FOLLOW, 1f)
    private val stretchY = GlassSpring(FOLLOW, 1f)
    private val glow = GlassSpring(GLOW_K, 1f)
    private val springs = arrayOf(growW, growH, travel, reveal, landX, landY, landDx, landDy, sub, stretchX, stretchY, glow)
    private val lands = arrayOf(landX, landY, landDx, landDy)
    internal var glowAt = Offset.Zero
        private set
    private var frames by mutableIntStateOf(0)
    private val loop = GlassFrameLoop(scope) { dt -> step(dt) }

    /** How far the menu has grown out of its button: 0 the button, 1 the menu (its height). */
    val progress: Float get() = frames.let { growH.value }

    /** How far the glass has widened (overshoots, as Apple's), 0..1. */
    internal val widthProgress: Float get() = frames.let { growW.value }

    /** How far the glass has travelled from the button to its place (overshoots, then bobs back). */
    internal val travelProgress: Float get() = frames.let { travel.value }

    /** How far the rows have come into focus through the glass's lens, 0..1. */
    internal val revealProgress: Float get() = frames.let { reveal.value.coerceIn(0f, 1f) }

    /**
     * How much of the button's symbol shows on the glass: Apple's is gone within a frame or
     * two of the touch, before the drop even leaves; it comes back as the drop lands.
     */
    internal val symbolAlpha: Float
        get() = frames.let {
            if (!showing) 0f
            else if (isOpen) 1f - (openAge / SYMBOL_GONE).coerceIn(0f, 1f)
            else 1f - (growH.value / 0.15f).coerceIn(0f, 1f)
        }
    private var openAge = 0f

    /** How far the glass has widened, never back (the flare fades with it, opening). */
    internal val flareProgress: Float get() = frames.let { if (isOpen) peakW else growW.value }
    private var peakW = 0f

    // the button stays lit a moment after the drop lands back in it
    private var landWhite = 0f

    /** How far the submenu has opened over its parent row, 0..1. */
    internal val subProgress: Float get() = frames.let { sub.value }
    internal val stretch: Offset get() = frames.let { Offset(stretchX.value, stretchY.value) }
    internal val glowStrength: Float get() = frames.let { glow.value.coerceAtLeast(0f) }
    internal val frame: Int get() = frames

    /** What a [GlassMenuButton] holds and how it looks; it calls this each time it composes. */
    internal fun update(sections: List<GlassMenuSection>, icon: ImageVector?, iconSize: Dp, glass: GlassState, style: GlassStyle) {
        if (showing && !isOpen) {
            // a command picked as the menu closes changed what it holds: keep what's on
            // screen until it has closed
            if (sections != this.sections) waiting = sections
        } else {
            this.sections = sections
            waiting = null
        }
        this.icon = icon
        this.iconSize = iconSize
        buttonStyle = style
        if (button !== glass) {
            button = glass
            glass.materialize = if (showing) 0f else 1f
        }
    }

    /** Where the button is, in root px; it calls this as it is placed. */
    internal fun place(anchor: Rect) {
        if (!showing) this.anchor = anchor
        if (pending && anchor != Rect.Zero) {
            pending = false
            open()
        }
    }

    /** The button [glass] left the screen. */
    internal fun forget(glass: GlassState) {
        if (button !== glass) return
        button = null
        dismiss()
    }

    /** Opens the menu out of its button. */
    fun open() {
        if (anchor == Rect.Zero) {
            pending = true
            return
        }
        if (isOpen) return
        waiting?.let {
            sections = it
            waiting = null
        }
        isOpen = true
        showing = true
        // from the next frame the button's glass is the menu's
        button?.let {
            it.materialize = 0f
            it.setScale(1f)
            it.offset = Offset.Zero
            it.setContent(1f, Offset.Zero)
            it.whiten = 0f
            it.glow = 0f
            it.glowRadius = Float.NaN
        }
        for (l in lands) l.snapTo(0f)
        landWhite = 0f
        openAge = 0f
        peakW = 0f
        growW.set(OPEN_W.k, OPEN_W.d); growW.target = 1f
        growH.set(OPEN_H.k, OPEN_H.d); growH.target = 1f
        travel.set(OPEN_C.k, OPEN_C.d); travel.target = 1f
        // the rows come into focus once the glass is most of the way out (step)
        reveal.set(REVEAL_OPEN.k, REVEAL_OPEN.d)
        run()
    }

    /**
     * Opens [sections] out of [anchor] (root px) with no button of its own: a menu held
     * by something on screen — a message, a card — rather than a ⋯ button. It grows out
     * of the anchor and closes back into it.
     */
    fun openAt(anchor: Rect, sections: List<GlassMenuSection>, style: GlassStyle = GlassStyles.Regular) {
        if (isOpen) return
        button = null
        this.sections = sections
        waiting = null
        this.anchor = anchor
        icon = null
        buttonStyle = style
        open()
    }

    /** Closes the menu back into its button. */
    fun dismiss() {
        if (!isOpen) return
        isOpen = false
        gesture = Gesture.None
        hoverJob?.cancel()
        // the rows go first, the glass falls back into the button, which takes it as it arrives
        growW.set(CLOSE_W.k, CLOSE_W.d); growW.target = 0f
        growH.set(CLOSE_H.k, CLOSE_H.d); growH.target = 0f
        travel.set(CLOSE_C.k, CLOSE_C.d); travel.target = 0f
        reveal.set(REVEAL_CLOSE.k, REVEAL_CLOSE.d); reveal.target = 0f
        if (level != null) {
            sub.set(SUB_CLOSE_K, SUB_CLOSE_D)
            sub.target = 0f
        }
        relax()
        run()
    }

    /** Opens [item]'s submenu over the panel row [source] (panel px). */
    internal fun openLevel(item: GlassMenuItem, source: Rect) {
        level = MenuLevel(item, source)
        panelLight.hide()
        cardLight.clear()
        sub.set(SUB_OPEN_K, SUB_OPEN_D)
        sub.target = 1f
        run()
    }

    /** Closes the submenu back into its row. */
    internal fun closeLevel() {
        if (level == null) return
        cardLight.hide()
        sub.set(SUB_CLOSE_K, SUB_CLOSE_D)
        sub.target = 0f
        run()
    }

    private fun run() {
        if (animate) loop.start()
    }

    /** Steps the motion [seconds] on at once, a frame at a time (for screenshots and tests). */
    internal fun advance(seconds: Float, frame: Float = 1f / 60f) {
        var left = seconds
        while (left > 1e-5f) {
            val dt = min(frame, left)
            step(dt)
            left -= dt
        }
    }

    /**
     * Poses the menu at once (for screenshots and tests): open out of [anchor] (root px) to
     * [progress] of its morph, with the submenu named [submenu] open and the row named
     * [light] lit, as laid out [width] wide at [density].
     */
    internal fun pose(
        anchor: Rect,
        sections: List<GlassMenuSection>,
        icon: ImageVector?,
        density: Density,
        progress: Float = 1f,
        submenu: String? = null,
        light: String? = null,
        width: Dp = MenuMetrics.Width,
    ) {
        animate = false
        this.anchor = anchor
        this.sections = sections
        this.icon = icon
        isOpen = true
        showing = true
        button?.materialize = 0f
        growW.snapTo(progress)
        growH.snapTo(progress)
        travel.snapTo(progress)
        reveal.snapTo(if (progress >= 1f) 1f else 0f)
        val w = with(density) { width.toPx() }
        val panel = layoutMenu(sections, w, density)
        var lit = panel
        var light2 = panelLight
        if (submenu != null) {
            val slot = panel.slots.first { it.item?.label == submenu && it.item.submenu != null }
            level = MenuLevel(slot.item!!, slot.rect)
            sub.snapTo(1f)
            lit = layoutMenu(slot.item.submenu!!, w, density, header = slot.item)
            light2 = cardLight
        }
        if (light != null) {
            val slot = lit.slots.first { it.item?.label == light && it.kind != SlotKind.Title }
            light2.show(slot.rect)
            light2.step(0f, snap = true)
        }
        frames++
    }

    // --- fingers ---------------------------------------------------------------------------

    private enum class Gesture { None, Trigger, Inside, Dismissed }

    private sealed interface Target {
        data object Outside : Target
        data object Parent : Target
        data class Slot(val inCard: Boolean, val index: Int) : Target
    }

    private var gesture = Gesture.None
    private var downAt = Offset.Zero
    private var dragged = false
    private var hovered: Target = Target.Outside
    private var hoverJob: Job? = null

    private fun target(p: Offset): Target {
        val lv = level
        if (lv != null && sub.target > 0.5f) {
            val card = cardLayout
            if (card != null && cardRect.contains(p)) {
                val i = card.hit(p - cardRect.topLeft)
                return if (i >= 0) Target.Slot(true, i) else Target.Outside
            }
            return if (panelRect.contains(p)) Target.Parent else Target.Outside
        }
        val panel = panelLayout ?: return Target.Outside
        if (!panelRect.contains(p)) return Target.Outside
        val i = panel.hit(p - panelRect.topLeft)
        return if (i >= 0) Target.Slot(false, i) else Target.Outside
    }

    /** A finger came down at [p] (host px): on the menu's button, or anywhere while it is open. */
    internal fun down(p: Offset, fromTrigger: Boolean) {
        downAt = p
        dragged = false
        if (fromTrigger) {
            gesture = Gesture.Trigger
            if (!isOpen) open()
            // the glass lights up from under the finger as it grows
            glowTo(p, 1f)
            return
        }
        if (!isOpen) return
        val t = target(p)
        if (t == Target.Outside && !panelRect.contains(p) && !(level != null && cardRect.contains(p))) {
            // a touch anywhere else closes it, and does nothing else
            gesture = Gesture.Dismissed
            dismiss()
            return
        }
        gesture = Gesture.Inside
        hover(t, tick = false)
        glowTo(p, 1f)
    }

    internal fun move(p: Offset) {
        if (gesture == Gesture.None || gesture == Gesture.Dismissed || !isOpen) return
        if (!dragged && (p - downAt).getDistance() > touchSlop) dragged = true
        // from the button, the menu answers once the finger sets off into it
        if (gesture == Gesture.Trigger && !dragged) return
        hover(target(p), tick = true)
        stretchTowards(p)
        glowTo(p, if (activeRect().contains(p)) 1f else 0.5f)
    }

    internal fun up(p: Offset) {
        val g = gesture
        gesture = Gesture.None
        hoverJob?.cancel()
        relax()
        if (g == Gesture.Dismissed || g == Gesture.None || !isOpen) return
        // a tap on the button leaves the menu open
        if (g == Gesture.Trigger && !dragged) return
        when (val t = target(p)) {
            Target.Parent -> closeLevel()
            is Target.Slot -> activate(t)
            Target.Outside -> clearHover()
        }
    }

    internal fun cancel() {
        gesture = Gesture.None
        hoverJob?.cancel()
        relax()
        clearHover()
    }

    private fun activate(t: Target.Slot) {
        val layout = (if (t.inCard) cardLayout else panelLayout) ?: return
        activate(layout.slots.getOrNull(t.index) ?: return)
    }

    /** Picks [slot]: a header closes its submenu, a submenu row opens it, a command runs. */
    internal fun activate(slot: MenuSlot) {
        val item = slot.item ?: return
        if (!slot.selectable) return
        when {
            slot.kind == SlotKind.Header -> closeLevel()
            item.submenu != null -> openLevel(item, slot.rect)
            else -> {
                // the row stays lit as the menu closes, and its action runs at once
                dismiss()
                item.onClick()
            }
        }
    }

    private fun hover(t: Target, tick: Boolean) {
        if (t == hovered) return
        hovered = t
        hoverJob?.cancel()
        when (t) {
            is Target.Slot -> {
                val layout = (if (t.inCard) cardLayout else panelLayout) ?: return
                val slot = layout.slots[t.index]
                (if (t.inCard) cardLight else panelLight).show(slot.rect)
                (if (t.inCard) panelLight else cardLight).hide()
                if (tick) haptic?.invoke()
                // resting on a submenu's row while dragging opens it
                val item = slot.item
                if (!t.inCard && item?.submenu != null && gesture != Gesture.None) {
                    hoverJob = scope.launch {
                        delay(SPRING_LOAD_MS)
                        if (hovered == t && isOpen) openLevel(item, slot.rect)
                    }
                }
            }
            else -> {
                panelLight.hide()
                cardLight.hide()
            }
        }
        run()
    }

    private fun clearHover() {
        hovered = Target.Outside
        panelLight.hide()
        cardLight.hide()
        run()
    }

    private fun activeRect(): Rect = if (level != null && sub.target > 0.5f) cardRect else panelRect

    /** Past the menu's edge, the glass stretches after the finger, ever more reluctantly. */
    private fun stretchTowards(p: Offset) {
        val r = activeRect()
        val ox = when {
            p.x < r.left -> p.x - r.left
            p.x > r.right -> p.x - r.right
            else -> 0f
        }
        val oy = when {
            p.y < r.top -> p.y - r.top
            p.y > r.bottom -> p.y - r.bottom
            else -> 0f
        }
        stretchX.set(FOLLOW, 1f)
        stretchY.set(FOLLOW, 1f)
        stretchX.target = GlassMath.rubberBand(ox, stretchLimit)
        stretchY.target = GlassMath.rubberBand(oy, stretchLimit)
        run()
    }

    /** Let go, the glass springs back like jelly and its light fades. */
    private fun relax() {
        stretchX.set(RELAX_K, RELAX_D); stretchX.target = 0f
        stretchY.set(RELAX_K, RELAX_D); stretchY.target = 0f
        glow.target = 0f
        run()
    }

    private fun glowTo(p: Offset, strength: Float) {
        glowAt = p
        glow.target = strength
        run()
    }

    private fun step(dt: Float): Boolean {
        val snap = reduceMotion
        var done = true
        for (s in springs) {
            if (snap) s.snapTo(s.target) else s.step(dt)
            // the stretch is in px, the rest in fractions
            if (!s.settled(if (s === stretchX || s === stretchY) 0.05f else 0.001f)) done = false
        }
        if (!panelLight.step(dt, snap)) done = false
        if (!cardLight.step(dt, snap)) done = false
        if (isOpen) {
            openAge += dt
            peakW = max(peakW, growW.value)
        }
        // the rows come into focus once the glass is most of the way out
        if (isOpen && reveal.target == 0f && growW.value >= REVEAL_AT) reveal.target = 1f
        // the submenu, closed, is gone
        if (level != null && sub.target == 0f && sub.value < SUB_GONE) {
            sub.snapTo(0f)
            level = null
            cardLight.clear()
        }
        // fallen back onto the button: it takes the drop over as it is (its size, place and
        // light, so nothing jumps) and settles into itself with a little splash, as Apple's
        // toolbar does when the drop lands in it
        if (!isOpen && showing && growW.value < HANDOVER && growH.value < HANDOVER && travel.value < HANDOVER) {
            val a = anchor
            val p = panelRect.translate(hostOrigin)
            if (!snap && a.width > 0f && a.height > 0f && p.width > 0f) {
                landX.snapTo(lerp(a.width, p.width, growW.value) / a.width - 1f)
                landX.velocity = growW.velocity * (p.width - a.width) / a.width
                landY.snapTo(lerp(a.height, p.height, growH.value) / a.height - 1f)
                landY.velocity = growH.velocity * (p.height - a.height) / a.height
                landDx.snapTo(travel.value * (p.center.x - a.center.x))
                landDx.velocity = travel.velocity * (p.center.x - a.center.x)
                landDy.snapTo(travel.value * (p.center.y - a.center.y))
                landDy.velocity = travel.velocity * (p.center.y - a.center.y)
                for (l in lands) l.target = 0f
                landWhite = whiteGlow(growW.value, opening = false)
                done = false
            }
            for (s in springs) if (s !in lands) s.snapTo(0f)
            level = null
            panelLight.clear()
            cardLight.clear()
            hovered = Target.Outside
            showing = false
            button?.materialize = 1f
            waiting?.let {
                sections = it
                waiting = null
            }
        }
        if (!showing && landWhite > 0f) {
            landWhite = if (snap) 0f else landWhite * exp(-dt / LANDING_LIGHT)
            if (landWhite < 0.01f) landWhite = 0f else done = false
        }
        // the button's splash
        button?.let { b ->
            if (!showing) {
                b.scaleX = 1f + landX.value
                b.scaleY = 1f + landY.value
                b.offset = Offset(landDx.value, landDy.value)
                b.setContent(1f + min(landX.value, landY.value).coerceAtLeast(-0.5f), Offset(landDx.value, landDy.value))
                b.whiten = landWhite * WHITEN
                b.glow = landWhite
                b.glowCenter = Offset(anchor.width / 2f, anchor.height / 2f)
                b.glowRadius = if (landWhite > 0f) max(anchor.width, anchor.height) * 0.9f * landWhite else Float.NaN
            }
        }
        if (done) for (s in springs) s.snapTo(s.target)
        frames++
        onFrame?.invoke()
        return done
    }

    /** A spring as Apple's are given: [response] in seconds, [damping] ratio. */
    internal class Motion(val response: Float, val d: Float) {
        val k = GlassMath.stiffness(response)
    }

    internal companion object {
        // Measured frame by frame from Apple's footage of the iOS 26 menu (WWDC25 "Meet
        // Liquid Glass", the toolbar demo, both cycles) and fitted: design/liquidglass/
        // menu_reference.py. Opening, the glass widens past its width and back (+6 %), grows
        // in height without overshoot, and its place flies a quarter past and bobs back.
        val OPEN_W = Motion(0.515f, 0.66f)
        val OPEN_H = Motion(0.445f, 1.06f)
        val OPEN_C = Motion(0.437f, 0.40f)

        /** Closing, it all falls back into the button in about a third of a second. */
        val CLOSE_W = Motion(0.77f, 0.75f)
        val CLOSE_H = Motion(0.635f, 0.75f)
        val CLOSE_C = Motion(0.635f, 0.75f)

        /** The rows come into focus once the glass is this far out (Apple's: 3/4 of its width). */
        const val REVEAL_AT = 0.65f
        val REVEAL_OPEN = Motion(0.42f, 1f)
        val REVEAL_CLOSE = Motion(0.2f, 1f)

        /** The rows seen through the thick glass as it forms: this much larger, settling to 1. */
        const val LENS = 0.32f

        /** The button settles into itself from the drop it took back, with a bounce. */
        val LANDING = Motion(0.3f, 0.5f)

        /** How quickly the button's light fades once the drop has landed (s): about 3 frames of Apple's. */
        const val LANDING_LIGHT = 0.06f

        /**
         * Within this much of closed on every axis, the button takes the drop back (Apple's
         * merges as the drop reaches its source, a few frames before it would settle).
         */
        const val HANDOVER = 0.1f

        /** The button's symbol is gone this long after the touch. */
        const val SYMBOL_GONE = 0.05f

        // a submenu card over its row
        val SUB_OPEN_K = GlassMath.stiffness(0.34f)
        const val SUB_OPEN_D = 0.76f
        val SUB_CLOSE_K = GlassMath.stiffness(0.28f)
        const val SUB_CLOSE_D = 0.92f
        const val SUB_GONE = 0.006f

        /** Following a finger past the edge: snappy. Let go: back with one soft wobble. */
        val FOLLOW = GlassMath.stiffness(0.16f)
        val RELAX_K = GlassMath.stiffness(0.34f)
        const val RELAX_D = 0.62f
        val GLOW_K = GlassMath.stiffness(0.3f)

        /** Resting on a submenu's row this long while dragging opens it. */
        const val SPRING_LOAD_MS = 450L
    }
}

@Composable
fun rememberGlassMenuState(): GlassMenuState {
    val scope = rememberCoroutineScope()
    val reduce = LocalGlassAccessibility.current.reduceMotion
    return remember(scope, reduce) { GlassMenuState(scope, reduce) }
}

/**
 * The ⋯ button of an iOS 26 menu: a circle of glass that opens [menu] the moment it is
 * touched, its glass growing into the menu. Keep the finger down and slide onto a row to
 * light it, let go to pick it; or let go at once and the menu stays open to be tapped.
 * [sections] are what the menu holds. While the menu is out, the button is hidden: its
 * glass is the menu.
 */
@Composable
fun GlassMenuButton(
    menu: GlassMenuState,
    sections: List<GlassMenuSection>,
    backdrop: GlassBackdrop,
    modifier: Modifier = Modifier,
    icon: ImageVector = GlassSymbols.More,
    contentDescription: String = "More",
    style: GlassStyle = GlassStyles.Regular,
    size: Dp = 48.dp,
    iconSize: Dp = 22.dp,
) {
    val state = rememberGlassState(backdrop, style)
    val origin = remember { floatArrayOf(0f, 0f) }
    // after every composition, so a changed sort or a picked option shows in the menu
    SideEffect { menu.update(sections, icon, iconSize, state, style) }
    DisposableEffect(menu, state) { onDispose { menu.forget(state) } }
    GlassSurface(
        backdrop,
        modifier
            .size(size)
            .onGloballyPositioned {
                val p = it.positionInRoot()
                origin[0] = p.x
                origin[1] = p.y
                menu.place(Rect(p, it.size.toSize()))
            }
            .semantics {
                role = Role.Button
                this.contentDescription = contentDescription
                onClick {
                    menu.open()
                    true
                }
            }
            .pointerInput(menu) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    down.consume()
                    menu.touchSlop = viewConfiguration.touchSlop
                    fun host(local: Offset) = Offset(origin[0], origin[1]) + local - menu.hostOrigin
                    // the menu opens as the finger lands, as UIKit's: no press of its own,
                    // the button's glass is already growing into the menu
                    menu.down(host(down.position), fromTrigger = true)
                    var lifted = false
                    while (!lifted) {
                        val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                        change.consume()
                        if (!change.pressed) {
                            lifted = true
                            menu.up(host(change.position))
                        } else {
                            menu.move(host(change.position))
                        }
                    }
                    if (!lifted) menu.cancel()
                }
            },
        GlassShape.Capsule, style, state, merge = true,
    ) {
        GlassIcon(icon, null, Modifier.onGlass(state), iconSize)
    }
}

/**
 * Colours of a menu, light or dark with the system (big glass doesn't flip with what's behind).
 * Its tint is light, as iOS 27's: the menu is glass taking the colour of what lies under it,
 * not iOS 26's near-solid sheet.
 */
private class MenuInk(dark: Boolean) {
    val label = if (dark) Color.White else GlassInk.Dark
    val secondary = label.copy(alpha = if (dark) 0.55f else 0.5f)
    val destructive = if (dark) Color(0xFFFF453A) else Color(0xFFFF3B30)
    val highlight = if (dark) Color.White.copy(alpha = 0.13f) else Color.Black.copy(alpha = 0.075f)
    val separator = if (dark) Color.White.copy(alpha = 0.16f) else Color.Black.copy(alpha = 0.12f)
    val tint = if (dark) Color(0xFF1C1C1E).copy(alpha = 0.26f) else Color.White.copy(alpha = 0.32f)
}

/** A submenu as laid out: the row it opens from (panel px) and its card. */
private class CardPlan(val item: GlassMenuItem, val source: Rect, val layout: MenuLayout)

/**
 * Draws [state]'s menu, as iOS 26 does: place it over the whole screen, above everything the
 * menu may cover. Its [GlassMenuButton]'s glass lights up white and pops out of the button
 * as a drop that flies to its place, inflating into the menu, overshooting and bobbing back
 * as Apple's does (measured from Apple's footage), thickening as it grows ([style]: deeper
 * shadow, stronger lens, more frost); its rows show through it once it is most of the way
 * out, magnified by the thick glass and blurred, settling into focus. A finger lights rows with a
 * highlight that glides from row to row (with a light tick each time); dragged past the
 * edge, the glass stretches after it. A submenu opens as a card over its row while the menu
 * recedes and dims behind it; its header, or the menu around it, closes it again. A touch
 * anywhere else, or Back, closes the menu back into its button.
 *
 * Everything is composed and laid out once the button is placed, and hidden: opening only
 * draws. [buttonStyle] is the button's own (it is taken from the button if not given).
 */
@Composable
fun GlassMenuHost(
    state: GlassMenuState,
    backdrop: GlassBackdrop,
    modifier: Modifier = Modifier,
    style: GlassStyle = GlassStyles.Menu,
    buttonStyle: GlassStyle? = null,
    width: Dp = MenuMetrics.Width,
) {
    if (state.sections.isEmpty() || state.anchor == Rect.Zero) return
    val density = LocalDensity.current
    val view = LocalView.current
    val dark = glassDark()
    val ink = remember(dark) { MenuInk(dark) }
    val menuStyle = remember(style, ink) { style.copy(lightTint = ink.tint, darkTint = ink.tint, adaptive = false) }
    val fromStyle = buttonStyle ?: state.buttonStyle
    val panelGlass = remember { GlassState().apply { materialize = 0f } }
    val cardGlass = remember { GlassState().apply { materialize = 0f } }
    val panelExport = rememberGlassBackdrop()
    val insets = WindowInsets.safeDrawing
    val showing = state.showing
    BackHandler(state.isOpen) { if (state.level != null) state.closeLevel() else state.dismiss() }

    BoxWithConstraints(
        modifier
            .fillMaxSize()
            .onGloballyPositioned { state.hostOrigin = it.positionInRoot() },
    ) {
        val screen = Size(constraints.maxWidth.toFloat(), constraints.maxHeight.toFloat())
        val widthPx = with(density) { width.toPx() }
        val margin = with(density) { MenuMetrics.Margin.toPx() }
        val radius = with(density) { MenuMetrics.Radius.toPx() }
        val padV = with(density) { MenuMetrics.PadV.toPx() }
        val rowRadius = with(density) { (MenuMetrics.Radius - MenuMetrics.PadH).toPx() }
        val focusBlur = with(density) { 8.dp.toPx() }
        val stretchLimit = with(density) { 28.dp.toPx() }
        val anchor = state.anchor.translate(-state.hostOrigin)
        val topInset = insets.getTop(density).toFloat()
        val bottomInset = insets.getBottom(density).toFloat()
        // a menu opening upwards puts its first item nearest the button
        val natural = remember(state.sections, widthPx, density) { layoutMenu(state.sections, widthPx, density) }
        val (_, upward) = placeMenu(anchor, natural.size, screen, margin, topInset, bottomInset)
        val layout = remember(state.sections, widthPx, density, upward) {
            if (upward) layoutMenu(state.sections, widthPx, density, reversed = true) else natural
        }
        val panel = placeMenu(anchor, layout.size, screen, margin, topInset, bottomInset).first
        // every submenu's card, laid out ahead too
        val cards = remember(layout, widthPx, density) {
            layout.slots.mapNotNull { slot ->
                val item = slot.item
                if (slot.kind == SlotKind.Row && item?.submenu != null) {
                    CardPlan(item, slot.rect, layoutMenu(item.submenu, widthPx, density, header = item))
                } else {
                    null
                }
            }
        }
        // a card's header sits on the row it came from, kept on screen
        fun cardRect(plan: CardPlan): Rect {
            val top = (panel.top + plan.source.top - padV)
                .coerceAtMost(screen.height - bottomInset - margin - plan.layout.size.height)
                .coerceAtLeast(topInset + margin)
            return Rect(panel.left, top, panel.left + plan.layout.size.width, top + plan.layout.size.height)
        }
        val level = state.level
        val active = if (level == null) null else cards.firstOrNull { it.item.label == level.item.label }
        val card = active?.let { cardRect(it) } ?: Rect.Zero
        // the rows hang from the glass's edge nearest the button
        val origin = TransformOrigin(0.5f, if (upward) 1f else 0f)

        SideEffect {
            state.panelRect = panel
            state.panelLayout = layout
            state.cardRect = card
            state.cardLayout = active?.layout
            state.stretchLimit = stretchLimit
            state.haptic = { GlassHaptics.edge(view) }
            state.onFrame = { placeGlass(state, panelGlass, cardGlass, anchor, panel, card, radius, rowRadius, upward) }
            placeGlass(state, panelGlass, cardGlass, anchor, panel, card, radius, rowRadius, upward)
        }

        // a touch anywhere while open lands here (the button keeps a touch that opened it)
        if (state.isOpen) {
            Box(
                Modifier
                    .fillMaxSize()
                    .semantics { onClick("Close menu") { state.dismiss(); true } }
                    .pointerInput(state) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            // not the menu's: whatever is under the host takes it
                            if (state.passThrough?.invoke(down.position) == true) return@awaitEachGesture
                            state.touchSlop = viewConfiguration.touchSlop
                            state.down(down.position, fromTrigger = false)
                            down.consume()
                            var lifted = false
                            while (!lifted) {
                                val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                                change.consume()
                                if (!change.pressed) {
                                    lifted = true
                                    state.up(change.position)
                                } else {
                                    state.move(change.position)
                                }
                            }
                            if (!lifted) state.cancel()
                        }
                    }
            )
        }

        // the menu's glass, laid out at its full size and shaped by its state
        Box(
            Modifier
                .place(panel)
                .glass(backdrop, panelGlass, GlassShape.rounded(MenuMetrics.Radius), fromStyle, export = panelExport, morphTo = menuStyle)
        )
        // what's on it: clipped to the glass and riding with its edge nearest the button, seen
        // magnified and blurred through the thick glass as it forms; dimmed and receding
        // under a submenu
        Box(
            Modifier
                .place(panel)
                .then(if (showing) Modifier else Modifier.clearAndSetSemantics {})
                .graphicsLayer {
                    state.frame
                    shape = RoundRectClip(glassShape(panelGlass, size, radius))
                    clip = true
                }
                .graphicsLayer {
                    state.frame
                    val q = state.revealProgress
                    val s = state.subProgress
                    val a = if (state.showing) rowsAlpha(q, state.isOpen) else 0f
                    alpha = a * (1f - 0.5f * s)
                    val k = (1f + GlassMenuState.LENS * (1f - q)) * (1f - RECEDE * s)
                    scaleX = k
                    scaleY = k
                    transformOrigin = origin
                    // follow the glass: its middle across, its edge nearest the button
                    val g = panelGlass
                    val h = size.height * g.resizeY * g.scaleY
                    val cy = size.height / 2f + g.offset.y
                    translationX = g.offset.x
                    translationY = if (upward) cy + h / 2f - size.height else cy - h / 2f
                    renderEffect = focus(q, focusBlur)
                }
                .drawBehind { drawLight(state.panelLight, ink, rowRadius) },
        ) {
            CompositionLocalProvider(LocalGlassContentColor provides ink.label) {
                // the row a submenu opens from is the card's header while the card is up:
                // the same words in the same place, so they swap without a flicker
                val source = if (active == null) -1 else layout.slots.indexOfFirst { it.item?.label == active.item.label && it.kind == SlotKind.Row }
                MenuSlots(
                    layout, ink, density, activate = { state.activate(it) },
                    fade = if (source < 0) null else { i -> if (i == source) 0f else 1f },
                )
            }
        }
        // the button's symbol, in its own colour, fading into the glass as it grows
        val icon = state.icon
        if (icon != null) {
            val button = state.button
            val tint = if (button != null) fromStyle.contentColor(button) else ink.label
            Box(
                Modifier
                    .place(anchor)
                    .graphicsLayer {
                        // gone as the button lights up and pops; back as the drop lands
                        alpha = state.symbolAlpha
                        if (state.level == null) {
                            translationX = state.stretch.x * STRETCH_SHIFT
                            translationY = state.stretch.y * STRETCH_SHIFT
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                GlassIcon(icon, null, size = state.iconSize, tint = tint)
            }
        }
        // a submenu: a card over its row, refracting the menu below it
        Box(
            Modifier
                .place(if (active != null) card else panel)
                .glass(panelExport, cardGlass, GlassShape.rounded(MenuMetrics.Radius), menuStyle)
        )
        for (plan in cards) {
            key(plan.item.label) {
                val on = plan === active
                Box(
                    Modifier
                        .place(cardRect(plan))
                        .then(if (on && showing) Modifier else Modifier.clearAndSetSemantics {})
                        .graphicsLayer {
                            if (on) {
                                state.frame
                                shape = RoundRectClip(glassShape(cardGlass, size, radius))
                                clip = true
                            } else {
                                clip = false
                            }
                        }
                        .graphicsLayer {
                            // its header takes over from the row at once; the rest unrolls
                            // under the clip as the card grows; it goes with the menu
                            alpha = if (on && state.showing) closing(state) else 0f
                            if (on && state.subProgress > 0.5f) {
                                translationX = state.stretch.x * STRETCH_SHIFT
                                translationY = state.stretch.y * STRETCH_SHIFT
                            } else {
                                translationX = 0f
                                translationY = 0f
                            }
                        }
                        .drawBehind { if (on) drawLight(state.cardLight, ink, rowRadius) },
                ) {
                    CompositionLocalProvider(LocalGlassContentColor provides ink.label) {
                        // its header stays; the rest goes with the card's glass as it closes
                        MenuSlots(
                            plan.layout, ink, density, activate = { state.activate(it) },
                            headerTurn = { state.subProgress },
                            fade = { i -> if (i == 0) 1f else ((state.subProgress - 0.08f) / 0.25f).coerceIn(0f, 1f) },
                        )
                    }
                }
            }
        }
    }
}

/** Places a box at [r] (px) in its parent. */
private fun Modifier.place(r: Rect): Modifier = this
    .offset { IntOffset(r.left.roundToInt(), r.top.roundToInt()) }
    .layout { measurable, _ ->
        val w = r.width.roundToInt().coerceAtLeast(0)
        val h = r.height.roundToInt().coerceAtLeast(0)
        val p = measurable.measure(Constraints.fixed(w, h))
        layout(w, h) { p.place(0, 0) }
    }

/** A row's highlight, where [light] has it now. */
private fun DrawScope.drawLight(light: MenuHighlight, ink: MenuInk, rowRadius: Float) {
    val a = light.alpha.value.coerceIn(0f, 1f)
    if (a <= 0.001f) return
    val r = light.rect
    drawRoundRect(ink.highlight.copy(alpha = ink.highlight.alpha * a), r.topLeft, r.size, CornerRadius(min(rowRadius, r.height / 2f)))
}

/** Clips a layer to [r], in its own px: an outline clip, done by the GPU with smooth edges. */
private class RoundRectClip(private val r: RoundRect) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline = Outline.Rounded(r)
}

/** How much the menu's rows show, [q] of the way into focus: quickly opening, fading out closing. */
private fun rowsAlpha(q: Float, opening: Boolean): Float = if (opening) (q * 3f).coerceIn(0f, 1f) else q

/**
 * How white the glass is lit, [p] of its width out: Liquid Glass "illuminates from within"
 * as it morphs. Opening, the button flares white at once, brightest while it is a small
 * drop, and clears as it reaches the menu's width; closing, it whitens as it shrinks and is
 * white all over by the time it is a drop falling back into the button (Apple's, measured).
 */
private fun whiteGlow(p: Float, opening: Boolean): Float = if (opening) {
    if (p < 0.3f) 0.45f + 0.55f * (p / 0.3f).coerceAtLeast(0f) else 1f - smooth((p - 0.3f) / 0.75f)
} else {
    1f - smooth((p - 0.3f) / 0.65f)
}

private fun smooth(x: Float): Float {
    val t = x.coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}

/** Content [a] of the way in is a little out of focus (on Android 12+; ignored before). */
private fun focus(a: Float, blur: Float): RenderEffect? {
    if (a <= 0.001f || a >= 0.999f) return null
    val r = blur * (1f - a)
    return BlurEffect(r, r, TileMode.Decal)
}

/** How much glass a submenu card has at [s] of its opening: it forms quickly over its row. */
private fun cardIn(s: Float): Float = (s / 0.3f).coerceIn(0f, 1f)

/** A submenu card goes as the menu closes, with the menu's rows. */
private fun closing(state: GlassMenuState): Float = if (state.isOpen) 1f else state.revealProgress

/** How white the glass is lit at its whitest: Apple's drop is white over half of it. */
private const val WHITEN = 0.8f

/** How much the menu recedes behind an open submenu (Apple's 416 to 404 px). */
private const val RECEDE = 0.029f

/** Dragged past its edge, glass stretches: its near edge follows, its far edge a quarter as far. */
private const val STRETCH_GROW = 0.75f
private const val STRETCH_SHIFT = 0.625f

/** The rounded rect a glass state currently draws, in its layout box of [size]. */
private fun glassShape(s: GlassState, size: Size, radius: Float): RoundRect {
    val w = size.width * s.resizeX * s.scaleX
    val h = size.height * s.resizeY * s.scaleY
    val cx = size.width / 2f + s.offset.x
    val cy = size.height / 2f + s.offset.y
    val r = (if (s.radius.isNaN()) radius else s.radius) * min(s.scaleX, s.scaleY)
    val rr = min(r, min(w, h) / 2f)
    return RoundRect(cx - w / 2f, cy - h / 2f, cx + w / 2f, cy + h / 2f, CornerRadius(rr))
}

/** Shapes the menu's glass (and a submenu's) for this frame of the morph. */
private fun placeGlass(
    state: GlassMenuState,
    panelGlass: GlassState,
    cardGlass: GlassState,
    anchor: Rect,
    panel: Rect,
    card: Rect,
    radius: Float,
    rowRadius: Float,
    upward: Boolean,
) {
    if (panel.width <= 0f || panel.height <= 0f) return
    val pw = state.widthProgress
    val ph = state.progress
    val pc = state.travelProgress
    val s = state.subProgress
    val st = state.stretch
    val level = state.level
    val stPanel = if (level == null) st else Offset.Zero
    // the button's glass flies to its place as a drop and inflates into the menu, width,
    // height and place each on their own spring (Apple's, measured); dragged past an edge
    // it stretches after the finger
    panelGlass.materialize = if (state.showing) 1f else 0f
    state.button?.let { panelGlass.tone = it.tone }
    val w = lerp(anchor.width, panel.width, pw).coerceAtLeast(anchor.width * 0.5f)
    val hh = lerp(anchor.height, panel.height, ph).coerceAtLeast(anchor.height * 0.5f)
    panelGlass.resizeX = w / panel.width + STRETCH_GROW * abs(stPanel.x) / panel.width
    panelGlass.resizeY = hh / panel.height + STRETCH_GROW * abs(stPanel.y) / panel.height
    // receding under a submenu about the edge nearest the button, as the rows do
    val recede = 1f - RECEDE * s
    panelGlass.setScale(recede)
    val h = panel.height * panelGlass.resizeY
    val towards = if (upward) 1f else -1f
    panelGlass.offset = Offset(
        lerp(anchor.center.x - panel.center.x, 0f, pc) + STRETCH_SHIFT * stPanel.x,
        lerp(anchor.center.y - panel.center.y, 0f, pc) + STRETCH_SHIFT * stPanel.y + towards * (1f - recede) * h / 2f,
    )
    // round as a drop while small; its corners settle to the menu's only as it fills out
    val round = min(w, hh) / 2f
    panelGlass.radius = lerp(round, radius, smooth((min(pw, ph) - 0.6f) / 0.4f))
    panelGlass.morph = ph.coerceIn(0f, 1f)
    panelGlass.press = ph.coerceIn(0f, 1f)
    // lit white from within as it morphs, brightest on the side it came from (a light round
    // the button, as big as the drop, shrinking away as the flare fades); then the finger's
    val white = if (state.showing) whiteGlow(state.flareProgress, state.isOpen) else 0f
    val touch = state.glowStrength * 0.6f
    panelGlass.whiten = white * WHITEN
    if (white > 0.01f && white >= touch) {
        panelGlass.glow = white
        panelGlass.glowCenter = anchor.center - panel.topLeft
        panelGlass.glowRadius = max(w, hh) * 0.9f * white
    } else {
        panelGlass.glow = if (level == null) touch else 0f
        panelGlass.glowCenter = state.glowAt - panel.topLeft
        panelGlass.glowRadius = Float.NaN
    }
    // a submenu grows out of its row
    if (level != null && card.width > 0f && state.showing) {
        val stCard = if (s > 0.5f) st else Offset.Zero
        val src = level.source.translate(panel.topLeft)
        cardGlass.resizeX = lerp(src.width / card.width, 1f, s).coerceAtLeast(0.05f) + STRETCH_GROW * abs(stCard.x) / card.width
        cardGlass.resizeY = lerp(src.height / card.height, 1f, s).coerceAtLeast(0.05f) + STRETCH_GROW * abs(stCard.y) / card.height
        cardGlass.offset = Offset(
            lerp(src.center.x - card.center.x, 0f, s) + STRETCH_SHIFT * stCard.x,
            lerp(src.center.y - card.center.y, 0f, s) + STRETCH_SHIFT * stCard.y,
        )
        cardGlass.radius = lerp(min(rowRadius, src.height / 2f), radius, s.coerceIn(0f, 1f))
        cardGlass.materialize = cardIn(s) * closing(state)
        cardGlass.press = 1f
        cardGlass.glow = touch
        cardGlass.glowCenter = state.glowAt - card.topLeft
    } else {
        cardGlass.materialize = 0f
    }
}

private fun lerp(a: Float, b: Float, t: Float) = a + (b - a) * t

/** The rows, cells, headings and lines of a laid-out menu, each at its place. */
@Composable
private fun MenuSlots(
    layout: MenuLayout,
    ink: MenuInk,
    density: Density,
    activate: (MenuSlot) -> Unit,
    headerTurn: (() -> Float)? = null,
    fade: ((index: Int) -> Float)? = null,
) {
    val leading = with(density) { MenuMetrics.Leading.toPx() }
    // checkmarks and symbols share the leading column; rows line up when any has one
    val anyLeading = layout.slots.any { it.kind == SlotKind.Row && (it.item?.icon != null || it.item?.checked == true) }
    layout.slots.forEachIndexed { index, slot ->
        val r = slot.rect
        val item = slot.item
        Box(
            Modifier
                .offset { IntOffset(r.left.roundToInt(), r.top.roundToInt()) }
                .size(with(density) { r.width.toDp() }, with(density) { r.height.toDp() })
                .then(if (fade != null) Modifier.graphicsLayer { alpha = fade(index) } else Modifier)
                .then(
                    if (slot.selectable && item != null) {
                        Modifier.semantics(mergeDescendants = true) {
                            role = Role.Button
                            onClick(item.label) { activate(slot); true }
                        }
                    } else {
                        Modifier
                    }
                ),
        ) {
            when (slot.kind) {
                SlotKind.Separator -> Box(
                    Modifier
                        .align(Alignment.Center)
                        .padding(horizontal = 10.dp)
                        .drawBehind {
                            drawLine(ink.separator, Offset(0f, 0f), Offset(size.width, 0f), strokeWidth = 0.5.dp.toPx())
                        }
                        .size(with(density) { (r.width - 20.dp.toPx()).toDp() }, 1.dp)
                )
                SlotKind.Title -> GlassLabel(
                    item!!.label,
                    Modifier
                        .align(Alignment.BottomStart)
                        .padding(start = with(density) { leading.toDp() } + 4.dp, bottom = 6.dp),
                    size = 13.sp, weight = FontWeight.Normal, color = ink.secondary,
                )
                SlotKind.Cell -> Column(
                    Modifier
                        .fillMaxSize()
                        .graphicsLayer { alpha = if (item!!.enabled) 1f else 0.35f },
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    val color = if (item!!.destructive) ink.destructive else ink.label
                    if (item.icon != null) GlassIcon(item.icon, null, size = 22.dp, tint = item.iconColor ?: color)
                    Spacer(Modifier.size(5.dp))
                    GlassLabel(item.label, size = 12.sp, weight = FontWeight.Normal, color = item.labelColor ?: color)
                }
                SlotKind.Row, SlotKind.Header -> MenuRow(
                    item!!, ink, leading, anyLeading || slot.kind == SlotKind.Header,
                    header = slot.kind == SlotKind.Header, headerTurn = headerTurn,
                )
            }
        }
    }
}

/** A row: symbol (or checkmark) leading, the label and its subtitle, a chevron for a submenu. */
@Composable
private fun MenuRow(
    item: GlassMenuItem,
    ink: MenuInk,
    leading: Float,
    leadingColumn: Boolean,
    header: Boolean,
    headerTurn: (() -> Float)?,
) {
    val density = LocalDensity.current
    val color = when {
        item.destructive -> ink.destructive
        else -> item.labelColor ?: ink.label
    }
    Row(
        Modifier
            .fillMaxSize()
            .graphicsLayer { alpha = if (item.enabled) 1f else 0.35f }
            .padding(start = with(density) { leading.toDp() }, end = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (leadingColumn) {
            Box(Modifier.size(MenuMetrics.IconBox), contentAlignment = Alignment.Center) {
                when {
                    item.checked -> GlassIcon(GlassSymbols.Check, null, size = 18.dp, tint = color)
                    item.icon != null -> GlassIcon(item.icon, null, size = 21.dp, tint = item.iconColor ?: color)
                }
            }
            Spacer(Modifier.width(MenuMetrics.Gap))
        }
        Column(Modifier.weight(1f)) {
            if (header && headerTurn != null) {
                // a card's header starts as the row it covers and turns bold as it opens
                Box {
                    GlassLabel(
                        item.label,
                        Modifier.graphicsLayer { alpha = 1f - bold(headerTurn()) },
                        size = 17.sp, weight = FontWeight.Normal, color = color,
                    )
                    GlassLabel(
                        item.label,
                        Modifier.graphicsLayer { alpha = bold(headerTurn()) },
                        size = 17.sp, weight = FontWeight.SemiBold, color = color,
                    )
                }
            } else {
                GlassLabel(
                    item.label,
                    size = 17.sp,
                    weight = if (header) FontWeight.SemiBold else FontWeight.Normal,
                    color = color,
                )
            }
            if (item.subtitle != null) {
                GlassLabel(item.subtitle, Modifier.padding(top = 1.dp), size = 13.sp, weight = FontWeight.Normal, color = ink.secondary)
            }
        }
        if (item.submenu != null || header) {
            // a submenu's chevron points on; on its open card's header it turns down
            GlassIcon(
                GlassSymbols.ChevronRight, null,
                Modifier.graphicsLayer { rotationZ = if (header) 90f * (headerTurn?.invoke() ?: 1f).coerceIn(0f, 1f) else 0f },
                size = 14.dp,
                tint = ink.secondary,
            )
        }
    }
}

private fun bold(s: Float) = (s / 0.5f).coerceIn(0f, 1f)
