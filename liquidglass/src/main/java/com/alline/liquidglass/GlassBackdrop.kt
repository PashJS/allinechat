package com.alline.liquidglass

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.view.PixelCopy
import android.view.View
import android.view.Window
import androidx.annotation.RequiresApi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.neverEqualPolicy
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.DrawTransform
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.GlobalPositionAwareModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.requireDensity
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.node.requireGraphicsContext
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.LocalView
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import androidx.compose.ui.unit.LayoutDirection
import kotlin.math.roundToInt

/**
 * Everything glass can see through: content marked with [Modifier.glassSource] is recorded
 * into [layer] each frame, and every piece of glass draws the part of it that lies behind.
 * Glass must sit outside the source, never inside it.
 */
@Stable
class GlassBackdrop internal constructor(internal val layer: GraphicsLayer) {
    internal var coordinates: LayoutCoordinates? by mutableStateOf(null, neverEqualPolicy())

    /** The size of what exported this backdrop, when it is an export. */
    internal var exportSize = androidx.compose.ui.unit.IntSize.Zero

    /** Exported by well blurred glass (a sheet): glass on it sees nothing sharp. */
    internal var soft = false

    // What sees this backdrop (glass over it, sources that draw it under their content)
    private val watchers = ArrayList<GlassWatcher>()

    /** Glass over this backdrop that melts into glass close to it. */
    internal val mergers = ArrayList<GlassNode>()

    internal fun watch(watcher: GlassWatcher) {
        if (watcher !in watchers) watchers += watcher
    }

    internal fun unwatch(watcher: GlassWatcher) {
        watchers -= watcher
    }

    /**
     * It moved on the screen, the same node as before: what sees it checks whether that moved
     * it over the backdrop. Glass that moved along with it (controls on a sheet) sees the same
     * and doesn't redraw; only glass it moved under does.
     */
    internal fun moved() {
        var i = 0
        while (i < watchers.size) watchers[i++].backdropMoved()
    }

    // Brightness of the backdrop on a coarse grid, refreshed while adaptive glass is shown.
    private var luma: FloatArray? = null
    private var lumaWidth = 0
    private var lumaHeight = 0
    private var cellWidth = 1f
    private var cellHeight = 1f

    /** Bumped when the backdrop's brightness changes noticeably. */
    var lumaVersion by mutableIntStateOf(0)
        private set

    internal var adaptiveUsers by mutableIntStateOf(0)

    /** Where [child] sits relative to the backdrop, or null before both are laid out. */
    fun offsetOf(child: LayoutCoordinates): Offset? {
        val source = coordinates ?: return null
        if (!source.isAttached || !child.isAttached) return null
        return try {
            source.localPositionOf(child, Offset.Zero)
        } catch (_: Exception) {
            child.localToWindow(Offset.Zero) - source.localToWindow(Offset.Zero)
        }
    }

    /**
     * Average brightness (0 black, 1 white, perceptual) of the backdrop inside [rect],
     * in backdrop pixels. Null until the first sample. Reading it observes [lumaVersion].
     */
    fun luminanceIn(rect: Rect): Float? {
        lumaVersion
        val l = luma ?: return null
        val x0 = (rect.left / cellWidth).toInt().coerceIn(0, lumaWidth - 1)
        val y0 = (rect.top / cellHeight).toInt().coerceIn(0, lumaHeight - 1)
        val x1 = ceil(rect.right / cellWidth).toInt().coerceIn(x0 + 1, lumaWidth)
        val y1 = ceil(rect.bottom / cellHeight).toInt().coerceIn(y0 + 1, lumaHeight)
        var sum = 0f
        for (y in y0 until y1) for (x in x0 until x1) sum += l[y * lumaWidth + x]
        return sum / ((x1 - x0) * (y1 - y0))
    }

    /** A new brightness grid of [w] x [h] cells, each [cellW] x [cellH] backdrop px. */
    internal fun publish(values: FloatArray, w: Int, h: Int, cellW: Float, cellH: Float) {
        val old = luma
        val changed = old == null || old.size != values.size || lumaWidth != w ||
            values.indices.any { abs(values[it] - old[it]) > 0.03f }
        if (changed) {
            luma = values
            lumaWidth = w
            lumaHeight = h
            cellWidth = cellW
            cellHeight = cellH
            lumaVersion++
        }
    }
}

/**
 * The backdrop for glass on this screen. While any adaptive glass is shown, what's on screen
 * over the backdrop is copied at 1/16 scale [samplesPerSecond] times a second with PixelCopy,
 * which runs off the main thread, but not while glass is moving; brightness is worked out on
 * a background thread too.
 * Android 8+ only; older phones keep each style's default tone.
 */
@Composable
fun rememberGlassBackdrop(samplesPerSecond: Int = 4): GlassBackdrop {
    val layer = rememberGraphicsLayer()
    val backdrop = remember(layer) { GlassBackdrop(layer) }
    val view = LocalView.current
    val users = backdrop.adaptiveUsers
    // Previews and screenshot tests have no window to copy from.
    val inspecting = LocalInspectionMode.current
    DisposableEffect(backdrop, users > 0, inspecting, view) {
        val window = view.context.findWindow()
        if (users == 0 || inspecting || Build.VERSION.SDK_INT < 26 || window == null) {
            return@DisposableEffect onDispose { }
        }
        val sampler = LumaSampler(view, window, backdrop, 1000L / max(samplesPerSecond, 1))
        sampler.start()
        onDispose { sampler.stop() }
    }
    return backdrop
}

private fun Context.findWindow(): Window? {
    var c: Context? = this
    while (c is ContextWrapper) {
        if (c is Activity) return c.window
        c = c.baseContext
    }
    return null
}

/** One background thread for all brightness sampling. */
private val sampling: Handler by lazy {
    Handler(HandlerThread("glass-luma").apply { start() }.looper)
}

@RequiresApi(26)
private class LumaSampler(
    private val view: View,
    private val window: Window,
    private val backdrop: GlassBackdrop,
    private val period: Long,
) : Runnable {
    private var running = false
    private var busy = false
    private var bitmap: Bitmap? = null

    fun start() {
        running = true
        // first look on the next frame, so symbols don't start in the wrong ink
        view.postDelayed(this, 16)
    }

    fun stop() {
        running = false
        view.removeCallbacks(this)
    }

    override fun run() {
        if (!running) return
        view.postDelayed(this, period)
        // a window copy runs on the render thread: never while glass is moving
        if (busy || !GlassActivity.quietFor(QUIET_MS)) return
        val source = backdrop.coordinates ?: return
        if (!source.isAttached) return
        val bounds = source.boundsInWindow()
        val src = android.graphics.Rect(
            bounds.left.roundToInt(), bounds.top.roundToInt(), bounds.right.roundToInt(), bounds.bottom.roundToInt(),
        )
        if (src.width() < SCALE || src.height() < SCALE) return
        val w = src.width() / SCALE
        val h = src.height() / SCALE
        val target = bitmap?.takeIf { it.width == w && it.height == h }
            ?: Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { bitmap = it }
        busy = true
        try {
            PixelCopy.request(window, src, target, { result ->
                // on the sampling thread
                if (result == PixelCopy.SUCCESS) {
                    val pixels = IntArray(w * h)
                    target.getPixels(pixels, 0, w, 0, 0, w, h)
                    val values = FloatArray(pixels.size) { perceivedLuminance(pixels[it]) }
                    val cw = src.width() / w.toFloat()
                    val ch = src.height() / h.toFloat()
                    view.post {
                        busy = false
                        if (running) backdrop.publish(values, w, h, cw, ch)
                    }
                } else {
                    view.post { busy = false }
                }
            }, sampling)
        } catch (_: IllegalArgumentException) {
            busy = false // window not ready yet
        }
    }

    private companion object {
        const val SCALE = 16
        const val QUIET_MS = 400L
    }
}

/** sRGB pixel -> lightness 0..1 (CIE L* / 100), what "looks bright" means for contrast. */
internal fun perceivedLuminance(argb: Int): Float {
    fun lin(c: Int): Float {
        val v = c / 255f
        return if (v <= 0.04045f) v / 12.92f else Math.pow(((v + 0.055f) / 1.055f).toDouble(), 2.4).toFloat()
    }
    val a = (argb ushr 24 and 0xFF) / 255f
    val y = 0.2126f * lin(argb shr 16 and 0xFF) + 0.7152f * lin(argb shr 8 and 0xFF) + 0.0722f * lin(argb and 0xFF)
    val l = if (y <= 216f / 24389f) y * 24389f / 27f / 100f else (Math.cbrt(y.toDouble()).toFloat() * 116f - 16f) / 100f
    return l * a
}

/**
 * Marks what glass on this screen refracts. Draws the content once, through the layer.
 *
 * With [behind], the recorded backdrop is that backdrop with this content on top: how a
 * switch's thumb sees both the page and its own track, or the tab bar's lens sees the
 * bar's icons over the page.
 *
 * With [transform], glass sees this content moved as it says, while the screen shows it as
 * it is: how Kyant's switch and slider knobs see their track shrunk round themselves. It is
 * read while drawing, so the state it reads redraws the backdrop when it changes.
 */
fun Modifier.glassSource(
    backdrop: GlassBackdrop,
    behind: GlassBackdrop? = null,
    transform: (DrawTransform.() -> Unit)? = null,
): Modifier = this then GlassSourceElement(backdrop, behind, transform)

private data class GlassSourceElement(
    val backdrop: GlassBackdrop,
    val behind: GlassBackdrop?,
    val transform: (DrawTransform.() -> Unit)?,
) : ModifierNodeElement<GlassSourceNode>() {
    override fun create() = GlassSourceNode(backdrop, behind, transform)

    override fun update(node: GlassSourceNode) {
        node.backdrop = backdrop
        node.see(behind)
        if (node.transform !== transform) {
            node.transform = transform
            node.invalidateDraw()
        }
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "glassSource"
    }
}

private class GlassSourceNode(
    var backdrop: GlassBackdrop,
    behind: GlassBackdrop?,
    var transform: (DrawTransform.() -> Unit)?,
) : Modifier.Node(), DrawModifierNode, GlobalPositionAwareModifierNode, GlassWatcher {

    var behind = behind
        private set

    fun see(under: GlassBackdrop?) {
        if (under === behind) return
        if (isAttached) {
            behind?.unwatch(this)
            under?.watch(this)
        }
        behind = under
    }

    override fun onAttach() {
        behind?.watch(this)
    }

    private var coordinates: LayoutCoordinates? by mutableStateOf(null, neverEqualPolicy())

    /** The content alone, for drawing it moved into the backdrop (with a transform only). */
    private var content: GraphicsLayer? = null

    override fun ContentDrawScope.draw() {
        // the page changed (scrolled, animated): no brightness sampling until it is still
        GlassActivity.moved()
        val layer = backdrop.layer
        val under = behind
        val moved = transform
        if (under == null && moved == null) {
            recordInto(layer) { this@draw.drawContent() }
            drawLayer(layer)
            return
        }
        val at = under?.let { u -> coordinates?.let { u.offsetOf(it) } }
        if (moved == null) {
            recordInto(layer) {
                if (under != null && at != null) translate(-at.x, -at.y) { drawLayer(under.layer) }
                this@draw.drawContent()
            }
            drawContent()
            return
        }
        val own = content ?: requireGraphicsContext().createGraphicsLayer().also { content = it }
        recordInto(own) { this@draw.drawContent() }
        recordInto(layer) {
            if (under != null && at != null) translate(-at.x, -at.y) { drawLayer(under.layer) }
            withTransform(moved) { drawLayer(own) }
        }
        drawLayer(own)
    }

    private var lastAt = Offset.Unspecified
    private var lastUnder = Offset.Unspecified

    override fun onGloballyPositioned(coordinates: LayoutCoordinates) {
        if (!coordinates.isAttached) return
        val at = coordinates.positionInWindow()
        if (backdrop.coordinates !== coordinates) {
            // a new node: every glass over it redraws
            lastAt = at
            backdrop.coordinates = coordinates
        } else if (at != lastAt) {
            lastAt = at
            backdrop.moved()
        }
        behind?.let { seeUnder(it, coordinates) }
    }

    // records [under] again only when this moved over it
    private fun seeUnder(under: GlassBackdrop, coordinates: LayoutCoordinates) {
        val rel = under.offsetOf(coordinates) ?: Offset.Unspecified
        if (this.coordinates !== coordinates || rel == Offset.Unspecified) {
            lastUnder = rel
            this.coordinates = coordinates
        } else if (rel != lastUnder) {
            lastUnder = rel
            // its own content is kept apart (with a transform): only the backdrop under it is
            // recorded again, from here, and the content isn't drawn again
            val own = content
            val moved = transform
            if (own != null && moved != null) {
                GlassActivity.moved()
                backdrop.layer.record(requireDensity(), LayoutDirection.Ltr, coordinates.size) {
                    translate(-rel.x, -rel.y) { drawLayer(under.layer) }
                    withTransform(moved) { drawLayer(own) }
                }
            } else {
                this.coordinates = coordinates
            }
        }
    }

    override fun backdropMoved() {
        val under = behind ?: return
        val c = coordinates ?: return
        if (c.isAttached) seeUnder(under, c)
    }

    override fun onDetach() {
        behind?.unwatch(this)
        backdrop.coordinates = null
        coordinates = null
        content?.let { requireGraphicsContext().releaseGraphicsLayer(it) }
        content = null
    }
}

/** Told when a backdrop it sees moves on the screen. */
internal fun interface GlassWatcher {
    fun backdropMoved()
}
