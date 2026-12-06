package com.alline.liquidglass

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.neverEqualPolicy
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.graphicsLayer
import kotlin.math.sqrt
import kotlin.math.min
import kotlin.math.max
import kotlin.math.abs
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.isSpecified
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.drawscope.inset
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.node.CompositionLocalConsumerModifierNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.GlobalPositionAwareModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.currentValueOf
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.node.requireDensity
import androidx.compose.ui.node.requireGraphicsContext
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.toSize

/**
 * Draws this element as a piece of glass over [backdrop], shaped by [shape], styled by
 * [style] and moved by [state] (press, scale, glow...). The element's own content draws on
 * top of the glass.
 *
 * With [morphTo], the glass is [style] blended towards [morphTo] by `state.morph`, worked out
 * while drawing, so animating the morph doesn't recompose anything.
 */
fun Modifier.glass(
    backdrop: GlassBackdrop,
    state: GlassState,
    shape: GlassShape = GlassShape.Capsule,
    style: GlassStyle = GlassStyles.Regular,
    export: GlassBackdrop? = null,
    morphTo: GlassStyle? = null,
    merge: Boolean = false,
): Modifier = this
    // its own layer: a list scrolling, or a sheet moving, past glass that hasn't changed
    // just moves the layer, without drawing the glass again
    .graphicsLayer()
    .then(GlassElement(backdrop, state, shape, style, export, morphTo, merge))
    // and what's on it has its own: glass seeing something new (a sheet sliding in) doesn't
    // draw its content again
    .graphicsLayer()

/**
 * A box of glass that sets [LocalGlassContentColor] for what's on it. Give it [export] to
 * let glass controls placed on it refract it (pass [export] to them as their backdrop).
 */
@Composable
fun GlassSurface(
    backdrop: GlassBackdrop,
    modifier: Modifier = Modifier,
    shape: GlassShape = GlassShape.Capsule,
    style: GlassStyle = GlassStyles.Regular,
    state: GlassState = rememberGlassState(backdrop, style),
    contentAlignment: Alignment = Alignment.Center,
    export: GlassBackdrop? = null,
    morphTo: GlassStyle? = null,
    merge: Boolean = false,
    content: @Composable BoxScope.() -> Unit = {},
) {
    Box(modifier.glass(backdrop, state, shape, style, export, morphTo, merge), contentAlignment = contentAlignment) {
        CompositionLocalProvider(LocalGlassContentColor provides style.contentColor(state)) {
            content()
        }
    }
}

private data class GlassElement(
    val backdrop: GlassBackdrop,
    val state: GlassState,
    val shape: GlassShape,
    val style: GlassStyle,
    val export: GlassBackdrop?,
    val morphTo: GlassStyle?,
    val merge: Boolean,
) : ModifierNodeElement<GlassNode>() {
    override fun create() = GlassNode(backdrop, state, shape, style, export, morphTo, merge)

    override fun update(node: GlassNode) {
        node.merge = merge
        node.backdrop = backdrop
        node.state = state
        node.shape = shape
        node.style = style
        node.export = export
        node.morphTo = morphTo
        node.invalidateDraw()
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "glass"
        properties["shape"] = shape
        properties["style"] = style
    }
}

internal open class GlassNode(
    backdrop: GlassBackdrop,
    var state: GlassState,
    var shape: GlassShape,
    var style: GlassStyle,
    var export: GlassBackdrop?,
    var morphTo: GlassStyle?,
    merge: Boolean = false,
) : Modifier.Node(), DrawModifierNode, GlobalPositionAwareModifierNode, CompositionLocalConsumerModifierNode,
    GlassWatcher {

    var backdrop = backdrop
        set(value) {
            if (value === field) return
            if (isAttached) {
                field.unwatch(this)
                value.watch(this)
                if (merge) {
                    leaveMergers(field)
                    joinMergers(value)
                }
            }
            field = value
            lastOrigin = Offset.Unspecified
        }

    /**
     * Melts into the merging glass beside it (in the same row, column or box, over the same
     * backdrop) as the glass of a [GlassContainer] does: the first of a group draws all of it
     * as one glass, in one style, and the rest draw only what is on them.
     */
    var merge = merge
        set(value) {
            if (value == field) return
            field = value
            if (isAttached) {
                if (value) joinMergers(backdrop) else leaveMergers(backdrop)
                invalidateDraw()
            }
        }

    // when this joined its backdrop's merging glass: the first of a group (in layout order) draws it
    private var seq = 0L

    // the layout this glass sits in; glass melts only with glass beside it in the same one
    internal var parent: LayoutCoordinates? = null

    // the group it was last drawn in (its first draws it) and the group's pieces, in this px
    private val group = ArrayList<GlassNode>(MAX_SHAPES)
    private val groupPieces = ArrayList<GlassPiece>(MAX_SHAPES)
    private val groupPool = Array(MAX_SHAPES) { GlassPiece() }
    private val candidates = ArrayList<GlassNode>()
    private val candidatePieces = ArrayList<GlassPiece>()
    private val cell = androidx.compose.ui.graphics.Path()
    private var inGroup = false
    private var leads = false

    private val renderer = GlassRenderer()
    private val piece = GlassPiece()
    private val pieces = listOf(piece)
    private val glow = GlassGlow()
    private var coordinates: LayoutCoordinates? by mutableStateOf(null, neverEqualPolicy())
    private var lastOrigin = Offset.Unspecified
    private var lastSize = IntSize.Zero

    // where an exported backdrop last was on the screen
    private var exportAt = Offset.Unspecified

    override fun onAttach() {
        renderer.attach(requireGraphicsContext())
        backdrop.watch(this)
        if (merge) joinMergers(backdrop)
    }

    override fun onDetach() {
        renderer.detach(requireGraphicsContext())
        backdrop.unwatch(this)
        leaveMergers(backdrop)
        coordinates = null
        lastOrigin = Offset.Unspecified
    }

    /** Whether other merging glass sits beside this, in the same layout over the same backdrop. */
    private fun hasSiblings(): Boolean {
        val p = parent ?: return false
        for (n in backdrop.mergers) if (n !== this && n.merge && n.parent === p) return true
        return false
    }

    private fun joinMergers(b: GlassBackdrop) {
        seq = ++mergeOrder
        b.mergers += this
    }

    private fun leaveMergers(b: GlassBackdrop) {
        b.mergers -= this
        // the glass it was drawn with draws its own again
        for (n in group) if (n !== this && n.isAttached) n.invalidateDraw()
        group.clear()
        inGroup = false
    }

    override fun backdropMoved() {
        val c = coordinates ?: return
        if (!c.isAttached) return
        val origin = backdrop.offsetOf(c)
        // the backdrop moved without this: it sees another part of it
        if (origin != lastOrigin) {
            moveTo(origin, c)
            origin?.let { state.bounds = Rect(it, c.size.toSize()) }
        }
    }

    /**
     * Moved over the backdrop, nothing else: glass out of view waits until it is back, and the
     * rest records again only what it sees (not drawn again), or is drawn again if it can't.
     */
    private fun moveTo(origin: Offset?, c: LayoutCoordinates) {
        lastOrigin = origin ?: Offset.Unspecified
        if (culled) return
        // glass that may melt with the glass beside it is drawn again: the group is worked out
        // where everything is now
        if (inGroup || merge && hasSiblings()) {
            coordinates = c
            return
        }
        if (origin == null || !renderer.follow(requireDensity(), backdrop, origin, export)) coordinates = c
    }

    override fun onGloballyPositioned(coordinates: LayoutCoordinates) {
        if (!coordinates.isAttached) return
        parent = coordinates.parentLayoutCoordinates
        val origin = backdrop.offsetOf(coordinates)
        val size = coordinates.size
        // redraw only when this glass really moved over its backdrop, resized or came back into
        // view: glass on a sheet moving with it, or on a screen whose other parts move, stays
        // as it is
        if (this.coordinates !== coordinates || size != lastSize || (culled && !coordinates.boundsInWindow().isEmpty)) {
            lastOrigin = origin ?: Offset.Unspecified
            lastSize = size
            this.coordinates = coordinates
        } else if (origin != lastOrigin) {
            moveTo(origin, coordinates)
        }
        // glass on this glass sees it relative to it: glass on it (its content) moving along
        // with it sees the same, and only glass it moves under looks again
        export?.let { e ->
            e.soft = style.blur >= GlassTuning.halfResBlur
            val at = coordinates.positionInWindow()
            if (e.coordinates !== coordinates || e.exportSize != size) {
                e.exportSize = size
                exportAt = at
                e.coordinates = coordinates
            } else if (at != exportAt) {
                exportAt = at
                e.moved()
            }
        }
        origin?.let { state.bounds = Rect(it, size.toSize()) }
    }

    // scrolled out of view when last drawn
    private var culled = false

    override fun ContentDrawScope.draw() {
        drawGlassOnly()
        drawContent()
    }

    /** The glass alone, without what's on it; false when it is out of view. */
    protected fun ContentDrawScope.drawGlassOnly(): Boolean {
        val c = coordinates
        // scrolled out of view (clipped away by a scrolling list or sheet): nothing to draw
        culled = c != null && c.isAttached && c.boundsInWindow().let { it.width <= 0f || it.height <= 0f }
        inGroup = false
        leads = false
        if (culled) return false
        val origin = c?.let { backdrop.offsetOf(it) }
        if (origin != null) {
            val s = state
            val access = currentValueOf(LocalGlassAccessibility)
            val resolved = style.morphed(morphTo, s.morph).resolve(access)
            val light = currentValueOf(LocalGlassLight).value
            renderer.dark = glassDarkNow()
            placePiece(piece, Offset.Zero, size, s, shape, this)
            transformPiece(piece)
            glow.center = s.glowCenter
            glow.radius = if (s.glowRadius.isNaN()) GlassGlow.radiusFor(size) else s.glowRadius
            glow.strength = s.glow
            glow.owner = piece
            val tint = resolved.tintFor(s.tone, renderer.dark).whitened(s.whiten)
            if (GlassMaterial.floating) {
                drawFloating(origin, tint, s.materialize)
                return true
            }
            if (merge && export == null && s.materialize > 0.001f && findGroup(c, resolved.spacing.toPx() * 2f, access)) {
                inGroup = true
                leads = group[0] === this@GlassNode
                // the first of the group draws it all, as a GlassContainer does; the rest only
                // what is on them
                if (leads) {
                    with(renderer) { drawGlass(backdrop, origin, groupPieces, resolved, tint, light, glow, s.materialize, null) }
                }
            } else {
                with(renderer) { drawGlass(backdrop, origin, pieces, resolved, tint, light, glow, s.materialize, export) }
            }
        }
        return true
    }

    /**
     * The Floating material: a solid raised surface in the glass's shape, or, for glass meant
     * to be nearly clear, what is under it shown as it is with a soft highlight. Never blurs,
     * refracts or stretches anything.
     */
    private fun ContentDrawScope.drawFloating(origin: Offset, tint: Color, materialize: Float) {
        val a = materialize.coerceIn(0f, 1f)
        if (a <= 0.001f) return
        val p = piece
        val r = p.radius
        val rect = androidx.compose.ui.geometry.Rect(p.left, p.top, p.right, p.bottom)
        val path = androidx.compose.ui.graphics.Path().apply {
            addRoundRect(androidx.compose.ui.geometry.RoundRect(rect, androidx.compose.ui.geometry.CornerRadius(r, r)))
        }
        val dark = renderer.dark
        val clearish = !tint.isSpecified || tint.alpha < 0.3f
        if (GlassMaterial.flat) {
            // Flat: coloured buttons stay filled; fields, sheets and menus get a flat
            // surface; everything else (icon buttons, bars, header pills, a tab bar's
            // indicator, whose tab says it's selected by its colour) draws nothing.
            when {
                tint.isSpecified && tint.alpha >= 0.55f -> drawPath(path, tint.copy(alpha = a))
                clearish -> {}
                style == GlassStyles.Thick || style == GlassStyles.Menu ->
                    drawPath(path, (if (dark) Color(0xFF1E1E21) else Color.White).copy(alpha = a))
                state.flatSurface ->
                    drawPath(path, (if (dark) Color(0xFF26262A) else Color(0xFFF0F0F3)).copy(alpha = a))
            }
            return
        }
        if (clearish) {
            // Nearly clear glass: what's under it, as it is, and a gentle highlight.
            clipPath(path) {
                translate(-origin.x, -origin.y) { drawLayer(backdrop.layer) }
                drawRect(if (dark) Color.White.copy(alpha = 0.10f * a) else Color.Black.copy(alpha = 0.06f * a))
            }
            return
        }
        // Solid, raised: one fill with a soft shadow under it, then a hairline.
        val fill = if (tint.alpha >= 0.55f) tint.copy(alpha = 1f)
            else if (dark) Color(0xFF2C2C30) else Color.White
        drawIntoCanvas { canvas ->
            val paint = android.graphics.Paint().apply {
                isAntiAlias = true
                color = fill.copy(alpha = 0.97f * a).toArgb()
                setShadowLayer(
                    14.dp.toPx(), 0f, 4.dp.toPx(),
                    Color.Black.copy(alpha = (if (dark) 0.45f else 0.14f) * a).toArgb()
                )
            }
            canvas.nativeCanvas.drawRoundRect(rect.left, rect.top, rect.right, rect.bottom, r, r, paint)
        }
        drawPath(
            path,
            color = if (dark) Color.White.copy(alpha = 0.09f * a) else Color.Black.copy(alpha = 0.07f * a),
            style = androidx.compose.ui.graphics.drawscope.Stroke(width = 1.dp.toPx())
        )
    }

    /** Moves [p], placed as laid out, as this glass is moved while drawn (a layer's scale, say). */
    internal open fun transformPiece(p: GlassPiece) {}

    /** Works its shape out again for [size], when it depends on more than [shape] says. */
    internal open fun refreshShape(size: Size, density: androidx.compose.ui.unit.Density) {}

    /** This glass's own piece as last drawn (moved and scaled as it is drawn). */
    internal val movedPiece: GlassPiece get() = piece

    /** What is painted on this glass, if anything (glass drawn the Kyant way). */
    internal open val surface: (androidx.compose.ui.graphics.drawscope.DrawScope.() -> Unit)? get() = null

    /** This glass placed at [topLeft] of another node, as it would draw itself there. */
    private fun placeAt(q: GlassPiece, topLeft: Offset, density: androidx.compose.ui.unit.Density, access: GlassAccessibility) {
        val size = (coordinates?.size ?: lastSize).toSize()
        refreshShape(size, density)
        placePiece(q, topLeft, size, state, shape, density)
        transformPiece(q)
        val resolved = style.morphed(morphTo, state.morph).resolve(access)
        q.tint = resolved.tintFor(state.tone, glassDarkNow()).whitened(state.whiten)
        q.fill = resolved.fill
    }

    /**
     * The merging glass beside this (same layout, same backdrop) that melts with it: grown from
     * this through every piece within [reach] of one already in it, in the order they joined.
     * Reads their state, so this is drawn again when any of them moves or changes.
     */
    private fun androidx.compose.ui.unit.Density.findGroup(c: LayoutCoordinates, reach: Float, access: GlassAccessibility): Boolean {
        group.clear()
        groupPieces.clear()
        val parentNow = parent ?: return false
        candidates.clear()
        candidatePieces.clear()
        for (n in backdrop.mergers) {
            if (candidates.size == MAX_SHAPES) break
            if (!n.merge || !n.isAttached || n.parent !== parentNow || n.export != null || n.culled) continue
            val nc = (if (n === this@GlassNode) c else n.coordinates) ?: continue
            if (!nc.isAttached || n.state.materialize <= 0.001f) continue
            val q = groupPool[candidates.size]
            if (n === this@GlassNode) {
                q.copyFrom(piece)
                val resolved = style.morphed(morphTo, state.morph).resolve(access)
                q.tint = resolved.tintFor(state.tone, glassDarkNow()).whitened(state.whiten)
                q.fill = resolved.fill
            } else {
                val at = try { c.localPositionOf(nc, Offset.Zero) } catch (_: Exception) { continue }
                n.placeAt(q, at, this, access)
            }
            candidates += n
            candidatePieces += q
        }
        if (candidates.size < 2) return false
        val me = candidates.indexOf(this@GlassNode)
        if (me < 0) return false
        // grow the group from this
        val inIt = BooleanArray(candidates.size)
        inIt[me] = true
        var grew = true
        while (grew) {
            grew = false
            for (i in candidates.indices) {
                if (inIt[i]) continue
                for (k in candidates.indices) {
                    if (!inIt[k]) continue
                    val a = candidatePieces[k]
                    val b = candidatePieces[i]
                    if (gapTo(a, b, 0f, 0f) < reach && !overlapsMostly(a, b, 0f, 0f)) {
                        inIt[i] = true
                        grew = true
                        break
                    }
                }
            }
        }
        val order = candidates.indices.filter { inIt[it] }.sortedBy { candidates[it].seq }
        if (order.size < 2) return false
        for (i in order) {
            group += candidates[i]
            groupPieces += candidatePieces[i]
        }
        return true
    }

    /**
     * Paints what lies on the glass of this group across the whole melted shape: each glass's
     * surface over its share of it. True when this glass is in a group (the first of it paints
     * it all); false when alone, leaving it to the caller.
     */
    protected fun ContentDrawScope.drawGroupSurfaces(): Boolean {
        if (!inGroup) return false
        if (!leads) return true
        var l = Float.MAX_VALUE
        var t = Float.MAX_VALUE
        var r = -Float.MAX_VALUE
        var b = -Float.MAX_VALUE
        for (q in groupPieces) {
            val (ql, qt, qr, qb) = scaledBox(q)
            l = min(l, ql); t = min(t, qt); r = max(r, qr); b = max(b, qb)
        }
        for ((i, n) in group.withIndex()) {
            val block = n.surface ?: continue
            cellOf(groupPieces, i)
            clipPath(cell) {
                with(renderer) {
                    drawOnMelted(groupPieces, style) {
                        // the surface laid over the whole shape (its share of it is kept)
                        inset(l, t, size.width - r, size.height - b) { block() }
                    }
                }
            }
        }
        return true
    }

    /**
     * The share of the melted shape belonging to piece [index] of [shown]: everything on its
     * side of the line half way across the gap to each other piece.
     */
    private fun cellOf(shown: List<GlassPiece>, index: Int) {
        val p = shown[index]
        val big = 100_000f
        var poly = mutableListOf(Offset(-big, -big), Offset(big, -big), Offset(big, big), Offset(-big, big))
        for (i in shown.indices) {
            if (i == index) continue
            val q = shown[i]
            val (pl, pt, pr, pb) = scaledBox(p)
            val (ql, qt, qr, qb) = scaledBox(q)
            val sx = when { ql > pr -> ql - pr; qr < pl -> qr - pl; else -> 0f }
            val sy = when { qt > pb -> qt - pb; qb < pt -> qb - pt; else -> 0f }
            val mid: Offset
            var nx: Float
            var ny: Float
            if (sx == 0f && sy == 0f) {
                nx = q.centerX - p.centerX
                ny = q.centerY - p.centerY
                mid = Offset((p.centerX + q.centerX) / 2f, (p.centerY + q.centerY) / 2f)
            } else {
                nx = sx
                ny = sy
                val ex = if (sx > 0f) pr else if (sx < 0f) pl else q.centerX.coerceIn(pl, pr)
                val ey = if (sy > 0f) pb else if (sy < 0f) pt else q.centerY.coerceIn(pt, pb)
                mid = Offset(ex + sx / 2f, ey + sy / 2f)
            }
            val len = sqrt(nx * nx + ny * ny)
            if (len < 1e-3f) continue
            nx /= len
            ny /= len
            // side by side or one above the other, the cut is snapped to a whole pixel, so the
            // shares meet without a seam; at a slant each reaches half a pixel past it
            val cut = when {
                abs(ny) < 1e-3f -> Offset(kotlin.math.round(mid.x), mid.y)
                abs(nx) < 1e-3f -> Offset(mid.x, kotlin.math.round(mid.y))
                else -> Offset(mid.x + nx * 0.5f, mid.y + ny * 0.5f)
            }
            poly = clipHalfPlane(poly, cut, nx, ny)
            if (poly.size < 3) break
        }
        cell.reset()
        if (poly.size < 3) return
        cell.moveTo(poly[0].x, poly[0].y)
        for (i in 1 until poly.size) cell.lineTo(poly[i].x, poly[i].y)
        cell.close()
    }
}

// the order merging glass joins its backdrop's groups in
private var mergeOrder = 0L

/** The piece's box as drawn (scaled about its middle): left, top, right, bottom. */
private fun scaledBox(p: GlassPiece): FloatArray {
    val hw = p.width / 2f * p.scaleX
    val hh = p.height / 2f * p.scaleY
    return floatArrayOf(p.centerX - hw, p.centerY - hh, p.centerX + hw, p.centerY + hh)
}

private operator fun FloatArray.component1() = this[0]
private operator fun FloatArray.component2() = this[1]
private operator fun FloatArray.component3() = this[2]
private operator fun FloatArray.component4() = this[3]

/** The gap between [a] and [b] moved by (dx, dy), as drawn; 0 when they touch or overlap. */
internal fun gapTo(a: GlassPiece, b: GlassPiece, dx: Float, dy: Float): Float {
    val gx = abs(a.centerX - (b.centerX + dx)) - (a.width * a.scaleX + b.width * b.scaleX) / 2f
    val gy = abs(a.centerY - (b.centerY + dy)) - (a.height * a.scaleY + b.height * b.scaleY) / 2f
    return sqrt(max(gx, 0f).let { it * it } + max(gy, 0f).let { it * it })
}

/** Whether [b] (moved by dx, dy) lies almost wholly on [a] or the other way round: glass on glass, not side by side. */
private fun overlapsMostly(a: GlassPiece, b: GlassPiece, dx: Float, dy: Float): Boolean {
    val (al, at, ar, ab) = scaledBox(a)
    val (bl0, bt0, br0, bb0) = scaledBox(b)
    val bl = bl0 + dx; val br = br0 + dx; val bt = bt0 + dy; val bb = bb0 + dy
    val w = min(ar, br) - max(al, bl)
    val h = min(ab, bb) - max(at, bt)
    if (w <= 0f || h <= 0f) return false
    val smaller = min((ar - al) * (ab - at), (br - bl) * (bb - bt))
    // one lying almost wholly on the other is glass on glass; partly over each other they melt
    return w * h > smaller * 0.8f
}

/** [poly] cut to the side of the line through [mid] that its normal (nx, ny) points away from. */
private fun clipHalfPlane(poly: List<Offset>, mid: Offset, nx: Float, ny: Float): MutableList<Offset> {
    val out = ArrayList<Offset>(poly.size + 2)
    fun side(p: Offset) = (p.x - mid.x) * nx + (p.y - mid.y) * ny
    for (i in poly.indices) {
        val a = poly[i]
        val b = poly[(i + 1) % poly.size]
        val sa = side(a)
        val sb = side(b)
        if (sa <= 0f) out += a
        if ((sa <= 0f) != (sb <= 0f)) {
            val t = sa / (sa - sb)
            out += Offset(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t)
        }
    }
    return out
}

internal fun GlassStyle.morphed(to: GlassStyle?, t: Float): GlassStyle = if (to == null) this else lerp(to, t)

/** This tint taken [w] of the way to a near-opaque white (glass lit from within). */
internal fun Color.whitened(w: Float): Color {
    if (w <= 0f) return this
    val k = w.coerceAtMost(1f)
    return Color(
        red + (1f - red) * k,
        green + (1f - green) * k,
        blue + (1f - blue) * k,
        alpha + (0.95f - alpha) * k,
    )
}

/**
 * Fills [piece] with a glass rectangle at [topLeft] of [size], moved and resized by [state]
 * (the box, corners kept round), and scaled as a whole (the piece's layer scale).
 */
internal fun placePiece(
    piece: GlassPiece,
    topLeft: Offset,
    size: Size,
    state: GlassState,
    shape: GlassShape,
    density: androidx.compose.ui.unit.Density,
) {
    val w = size.width * state.resizeX
    val h = size.height * state.resizeY
    val cx = topLeft.x + size.width / 2f + state.offset.x
    val cy = topLeft.y + size.height / 2f + state.offset.y
    piece.left = cx - w / 2f
    piece.top = cy - h / 2f
    piece.right = cx + w / 2f
    piece.bottom = cy + h / 2f
    piece.scaleX = state.scaleX
    piece.scaleY = state.scaleY
    piece.radius = if (state.radius.isNaN()) shape.radiusPx(Size(w, h), density) else minOf(state.radius, minOf(w, h) / 2f)
    piece.smoothing = shape.smoothing
    piece.press = state.press
    piece.zoom = state.zoom
    piece.tint = state.tint
    piece.fill = Float.NaN
}
