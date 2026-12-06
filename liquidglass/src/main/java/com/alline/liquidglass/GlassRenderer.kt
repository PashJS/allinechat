package com.alline.liquidglass

import android.graphics.BlurMaskFilter
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import android.util.Log
import androidx.annotation.RequiresApi
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.GraphicsContext
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.isSpecified
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * One shape of glass, in the drawing node's pixels: a rounded box [left]..[bottom] of corner
 * [radius], drawn scaled about its middle by [scaleX], [scaleY] as a whole (rim and lens
 * included), as Kyant's layerBlock scales his glass.
 */
internal class GlassPiece {
    var left = 0f
    var top = 0f
    var right = 0f
    var bottom = 0f
    var radius = 0f
    var smoothing = 1f
    var press = 0f
    var zoom = 1f
    var scaleX = 1f
    var scaleY = 1f
    var tint: Color = Color.Unspecified

    /** The fill of the glass this piece is ([GlassStyle.fill]), or NaN for the drawing style's. */
    var fill = Float.NaN

    val width get() = right - left
    val height get() = bottom - top

    fun copyFrom(o: GlassPiece) {
        left = o.left; top = o.top; right = o.right; bottom = o.bottom
        radius = o.radius; smoothing = o.smoothing; press = o.press; zoom = o.zoom
        scaleX = o.scaleX; scaleY = o.scaleY; tint = o.tint; fill = o.fill
    }
    val centerX get() = (left + right) / 2f
    val centerY get() = (top + bottom) / 2f

    /**
     * Where a finger at [finger] lights this glass: kept inside its middle (the box less 0.3 of
     * its thickness all round, so near the spine of a capsule), however far the finger goes.
     * With [layerScaled] the point is in the glass's own unscaled frame, for drawing under its
     * layer scale; otherwise in the scaled shape's.
     */
    fun glowPoint(finger: Offset, layerScaled: Boolean): Offset {
        val sx = max(scaleX, 0.05f)
        val sy = max(scaleY, 0.05f)
        val inset = min(width, height) * GLOW_INSET
        return if (layerScaled) {
            Offset(
                (centerX + (finger.x - centerX) / sx).coerceIn(left + inset, right - inset),
                (centerY + (finger.y - centerY) / sy).coerceIn(top + inset, bottom - inset),
            )
        } else {
            val hx = (width / 2f - inset) * sx
            val hy = (height / 2f - inset) * sy
            Offset(finger.x.coerceIn(centerX - hx, centerX + hx), finger.y.coerceIn(centerY - hy, centerY + hy))
        }
    }

    private companion object {
        const val GLOW_INSET = 0.3f
    }
}

/**
 * Light spreading from a finger, in the drawing node's pixels, on the glass [owner] (whose
 * middle it never leaves; see [GlassPiece.glowPoint]).
 */
internal class GlassGlow(
    var center: Offset = Offset.Zero,
    var radius: Float = 0f,
    var strength: Float = 0f,
    var owner: GlassPiece? = null,
) {
    companion object {
        /** White added all over the glass while it is touched: the whole of it lights up. */
        const val ALL = 0.12f

        /** White added round the finger on top, fading out at [radiusFor]. */
        const val SPOT = 0.15f

        /**
         * How far the light round the finger reaches on glass of [size]: 1.5 times its length
         * (Kyant's 1.5 times its size, on round glass), so a long bar or pill lights up nearly
         * evenly to its far end, brightest round the finger.
         */
        fun radiusFor(size: Size): Float = size.maxDimension * 1.5f
    }
}

/**
 * Draws glass for one node.
 *
 *  - Android 13+, one shape: Kyant's pipeline, so the two can be compared pixel by pixel. The
 *    glass is drawn unscaled and scaled about its middle as a whole: a soft shadow (a blurred
 *    outline, cut out of the glass), the body (the backdrop bent, blurred and tinted, see
 *    GlassShader.kt, in a layer recorded again only when its shape, style, tint, scale or place
 *    changes, with iOS 27's thin dark outline), his interactive highlight under a finger, and
 *    his highlight: a thin blurred stroke round the edge, lit in two opposite lobes over
 *    iOS 27's light all round, inside the outline, added on top.
 *  - Android 13+, shapes melting together (GlassContainer): the same, from distance fields.
 *  - Android 12: blur and vibrancy on the layer, clipped to the shape; rim and shadow drawn.
 *  - Older: a frosted-looking fill with the same rim and shadow.
 */
internal class GlassRenderer {
    private var layer: GraphicsLayer? = null

    // What the body layer holds now; it is recorded again only when this changes.
    private val key = FloatArray(KEY_SIZE)
    private val drawnKey = FloatArray(KEY_SIZE)
    private var drawnValid = false
    private var drawnBackdrop: GlassBackdrop? = null
    private var bodyStamp = 0
    private var bodyShown = false

    // where the body layer is drawn (node px) and at what resolution it was recorded
    private var bodyLeft = 0
    private var bodyTop = 0
    private var bodyScale = 1f

    // the single piece's scale about its middle the body was recorded through (1 for none)
    private var bodySx = 1f
    private var bodySy = 1f
    private var bodyCx = 0f
    private var bodyCy = 0f

    // the last draw took the path [follow] can keep up with (the lens, Android 13+)
    private var followable = false

    /** The app is in its dark theme: glass over a plain page is smoked, not white. */
    var dark = false

    private fun falloff() = if (dark) DARK_FALLOFF else LIGHT_FALLOFF
    private fun glint() = if (dark) DARK_GLINT else 1f

    // What the exported backdrop holds now.
    private var exportStamp = -1
    private var exportOrigin = Offset.Unspecified
    private var exportTarget: GlassBackdrop? = null
    private var exportBodyShown = false

    // The single piece's outline, built again only when its geometry changes.
    private val outline = Path()
    private val outlineKey = FloatArray(6) { Float.NaN }
    private val roundOutline = android.graphics.Path()
    private val roundKey = FloatArray(5) { Float.NaN }
    private val shadowPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
    private val highlightPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        style = android.graphics.Paint.Style.STROKE
    }
    private var shadowBlur = -1f
    private var highlightBlur = -1f
    private val inside = GlassGlow()

    /** [g] with its centre brought inside its glass. */
    private fun keptInside(g: GlassGlow, layerScaled: Boolean): GlassGlow {
        inside.radius = g.radius
        inside.strength = g.strength
        inside.center = g.owner?.glowPoint(g.center, layerScaled) ?: g.center
        return inside
    }

    fun attach(context: GraphicsContext) {
        layer = context.createGraphicsLayer()
        drawnValid = false
    }

    fun detach(context: GraphicsContext) {
        layer?.let { context.releaseGraphicsLayer(it) }
        layer = null
        drawnValid = false
        exportTarget = null
    }

    /**
     * Draws the glass. [origin] is this node's top-left in [backdrop]'s coordinates. With
     * [export], also records the backdrop with this glass's body on it (no light) for
     * controls placed on the glass.
     */
    fun DrawScope.drawGlass(
        backdrop: GlassBackdrop,
        origin: Offset,
        pieces: List<GlassPiece>,
        style: GlassStyle,
        tint: Color,
        light: LightDirection,
        glow: GlassGlow,
        materialize: Float,
        export: GlassBackdrop? = null,
    ) {
        GlassStats.draws++
        followable = false
        val shown = withoutHidden(pieces)
        val count = min(shown.size, MAX_SHAPES)
        if (count == 0 || materialize <= 0f) return
        val m = materialize.coerceIn(0f, 1f)

        val programs = if (Build.VERSION.SDK_INT >= 33 && GlassDebug.path == GlassPath.Auto) GlassPrograms.get() else null
        when {
            Build.VERSION.SDK_INT >= 33 && programs != null && count == 1 -> {
                val piece = shown[0]
                val c = Offset(piece.centerX, piece.centerY)
                scale(piece.scaleX, piece.scaleY, c) {
                    drawShadow(piece, style, m)
                    bodyShown = drawBody(programs, backdrop, origin, shown, 1, style, tint, m, piece.left, piece.top, piece.right, piece.bottom)
                    // the outline as it is this frame (the shadow no longer builds it first)
                    programs.drawGlow(this, outlineOf(piece), piece, keptInside(glow, layerScaled = true), m)
                    drawHighlight(programs, piece, style, light, m)
                }
                if (export != null) exportTo(export, backdrop, origin, piece)
                followable = true
            }
            Build.VERSION.SDK_INT >= 33 && programs != null -> {
                val (l, t, r, b) = drawnBounds(shown, count)
                programs.drawShadowField(this, shown, count, style, m, l, t, r, b)
                bodyShown = drawBody(programs, backdrop, origin, shown, count, style, tint, m, l, t, r, b)
                programs.drawSurfaceField(this, shown, count, style, light, keptInside(glow, layerScaled = false), m, l, t, r, b, falloff(), glint())
                if (export != null) exportTo(export, backdrop, origin, null)
                followable = true
            }
            Build.VERSION.SDK_INT >= 31 && GlassDebug.path != GlassPath.Plain -> {
                val layer = layer ?: return
                val (l, t, r, b) = drawnBounds(shown, count)
                val blur = style.blur.toPx() * m
                val margin = ceil(blur * 2f) + 2f
                val left = floor(l - margin).toInt()
                val top = floor(t - margin).toInt()
                val w = ceil(r + margin).toInt() - left
                val h = ceil(b + margin).toInt() - top
                if (w <= 0 || h <= 0) return
                fillKey(origin, shown, count, style, Color.Transparent, m, blur, left, top, w, h, path = 1f)
                if (!sameAsDrawn(backdrop)) {
                    recordBackdrop(layer, backdrop, origin, left, top, w, h, null)
                    layer.renderEffect = blurEffect(blur, style.saturation * m + (1 - m)).asComposeRenderEffect()
                    layer.topLeft = IntOffset(left, top)
                    markDrawn(backdrop)
                }
                drawFallback(shown, count, style, tint, light, keptInside(glow, layerScaled = false), m) { drawLayer(layer) }
                if (export != null) exportBackdropOnly(export, backdrop, origin)
            }
            else -> {
                drawFallback(shown, count, style, tint, light, keptInside(glow, layerScaled = false), m, null)
                if (export != null) exportBackdropOnly(export, backdrop, origin)
            }
        }
    }

    private val bounds = FloatArray(4)

    /** Where the pieces are drawn, scale included: left, top, right, bottom. */
    private fun drawnBounds(shown: List<GlassPiece>, count: Int): FloatArray {
        var l = Float.MAX_VALUE
        var t = Float.MAX_VALUE
        var r = -Float.MAX_VALUE
        var b = -Float.MAX_VALUE
        for (i in 0 until count) {
            val p = shown[i]
            val hw = p.width / 2f * p.scaleX
            val hh = p.height / 2f * p.scaleY
            l = min(l, p.centerX - hw); t = min(t, p.centerY - hh)
            r = max(r, p.centerX + hw); b = max(b, p.centerY + hh)
        }
        bounds[0] = l; bounds[1] = t; bounds[2] = r; bounds[3] = b
        return bounds
    }

    private operator fun FloatArray.component1() = this[0]
    private operator fun FloatArray.component2() = this[1]
    private operator fun FloatArray.component3() = this[2]
    private operator fun FloatArray.component4() = this[3]

    /** The single piece's outline as a path (unscaled), rebuilt only when it changed. */
    private fun outlineOf(p: GlassPiece): Path {
        if (outlineKey[0] != p.left || outlineKey[1] != p.top || outlineKey[2] != p.right ||
            outlineKey[3] != p.bottom || outlineKey[4] != p.radius || outlineKey[5] != p.smoothing
        ) {
            outline.reset()
            val r = min(p.radius, min(p.width, p.height) / 2f)
            if (p.smoothing <= 0f || r >= min(p.width, p.height) / 2f - 0.01f) {
                // circular corners and capsules, exactly
                outline.addRoundRect(
                    androidx.compose.ui.geometry.RoundRect(p.left, p.top, p.right, p.bottom, r, r)
                )
            } else {
                outline.addPath(outlinePath(p, r))
            }
            outlineKey[0] = p.left; outlineKey[1] = p.top; outlineKey[2] = p.right
            outlineKey[3] = p.bottom; outlineKey[4] = p.radius; outlineKey[5] = p.smoothing
        }
        return outline
    }

    /** The single piece's outline with plain circular corners, for its shadow. */
    private fun roundOutlineOf(p: GlassPiece): android.graphics.Path {
        val r = min(p.radius, min(p.width, p.height) / 2f)
        if (roundKey[0] != p.left || roundKey[1] != p.top || roundKey[2] != p.right ||
            roundKey[3] != p.bottom || roundKey[4] != r
        ) {
            roundOutline.reset()
            roundOutline.addRoundRect(p.left, p.top, p.right, p.bottom, r, r, android.graphics.Path.Direction.CW)
            roundKey[0] = p.left; roundKey[1] = p.top; roundKey[2] = p.right
            roundKey[3] = p.bottom; roundKey[4] = r
        }
        return roundOutline
    }

    /**
     * Kyant's shadow: the outline filled black, blurred by [GlassStyle.shadowSoftness] (his
     * radius), moved down by [GlassStyle.shadowOffset], and cut out of the glass itself.
     *
     * It is cast from the outline with circular corners even for continuous ones: blurred by
     * 24 dp or more nobody can tell, and Skia blurs a rounded rectangle on the GPU in one
     * cheap step, where any other path is drawn into a mask and blurred all over again
     * whenever it changes, every frame of a menu or sheet growing or moving.
     */
    private fun DrawScope.drawShadow(p: GlassPiece, style: GlassStyle, m: Float) {
        val alpha = style.shadowAlpha * m
        if (alpha <= 0f) return
        val radius = style.shadowSoftness.toPx()
        if (radius != shadowBlur) {
            shadowPaint.maskFilter = if (radius > 0f) BlurMaskFilter(radius, BlurMaskFilter.Blur.NORMAL) else null
            shadowBlur = radius
        }
        shadowPaint.color = Color.Black.copy(alpha = alpha.coerceAtMost(1f)).toArgb()
        val r = min(p.radius, min(p.width, p.height) / 2f)
        val canvas = drawContext.canvas.nativeCanvas
        canvas.save()
        canvas.clipOutPath(roundOutlineOf(p))
        canvas.translate(0f, style.shadowOffset.toPx())
        canvas.drawRoundRect(p.left, p.top, p.right, p.bottom, r, r, shadowPaint)
        canvas.restore()
    }

    /**
     * Kyant's highlight (Apple's specular rim): a stroke round the outline, as wide as his
     * (twice the highlight width rounded up, half of it inside), blurred by half the width,
     * clipped to the glass. Its shader lights it where the edge faces the light, in two
     * opposite lobes, over [GlassStyle.around] of it all round, and leaves the outline
     * ([GlassStyle.edge]) outside it dark; it is added on top (or, ambient, laid over: white
     * facing the light, shade facing away).
     */
    @RequiresApi(33)
    private fun DrawScope.drawHighlight(p: GlassPrograms, piece: GlassPiece, style: GlassStyle, light: LightDirection, m: Float) {
        val alpha = style.highlight * m * glint()
        if (alpha <= 0f) return
        val width = style.rim.toPx()
        val minHalf = min(piece.width, piece.height) / 2f
        highlightPaint.strokeWidth = ceil(min(width, minHalf)) * 2f
        val blur = width / 2f
        if (blur != highlightBlur) {
            highlightPaint.maskFilter = if (blur > 0f) BlurMaskFilter(blur, BlurMaskFilter.Blur.NORMAL) else null
            highlightBlur = blur
        }
        highlightPaint.shader = p.highlightShader(piece, light, style.ambientLight, falloff(), style.around, if (style.edge > 0f) style.edgeWidth.toPx() else 0f)
        highlightPaint.color = Color.White.copy(alpha = ((if (style.ambientLight) AMBIENT else 0.5f) * alpha).coerceAtMost(1f)).toArgb()
        highlightPaint.blendMode = if (style.ambientLight) android.graphics.BlendMode.SRC_OVER else android.graphics.BlendMode.PLUS
        val path = outlineOf(piece).asAndroidPath()
        val canvas = drawContext.canvas.nativeCanvas
        canvas.save()
        canvas.clipPath(path)
        canvas.drawPath(path, highlightPaint)
        canvas.restore()
    }

    /** The bent, blurred backdrop; recorded only when something it depends on changed. */
    @RequiresApi(33)
    private fun DrawScope.drawBody(
        p: GlassPrograms, backdrop: GlassBackdrop, origin: Offset, shown: List<GlassPiece>, count: Int,
        style: GlassStyle, tint: Color, m: Float, l: Float, t: Float, r: Float, b: Float,
    ): Boolean {
        val layer = layer ?: return false
        val blur = style.blur.toPx() * m
        var plain = true
        for (i in 0 until count) {
            if (shown[i].zoom != 1f || shown[i].tintOr(tint).alpha * m > 0f) plain = false
        }
        val invisible = plain && blur <= 0.5f && style.refraction.value * m == 0f && style.dispersion * m <= 0f &&
            1f + (style.saturation - 1f) * m == 1f && style.lift * m == 0f && style.innerShadowAlpha * m <= 0f &&
            style.fill * m <= 0f && style.edge * m <= 0f
        if (invisible) return false

        // glass that shrinks what's behind it (zoom < 1) looks past its own edge
        var reach = 0f
        for (i in 0 until count) {
            val q = shown[i]
            val z = 1f + (q.zoom - 1f) * m
            if (z < 1f) reach = max(reach, max(q.width, q.height) / 2f * (1f / max(z, 0.2f) - 1f))
        }
        val margin = ceil(blur * 2f + reach) + 2f + (if (count > 1) style.spacing.toPx() / 2f else 0f)
        val left = floor(l - margin).toInt()
        val top = floor(t - margin).toInt()
        val w = ceil(r + margin).toInt() - left
        val h = ceil(b + margin).toInt() - top
        if (w <= 0 || h <= 0) return false
        // big, well blurred glass (a sheet, a menu) shows no fine detail: its lens is worked out
        // at half the resolution, a quarter of the work, and drawn back at full size under its
        // rim (a card of regular glass, sharper, keeps full resolution)
        // glass on such glass (a control on a sheet) sees nothing sharp either: half resolution,
        // and no blur of its own over what is blurred already
        val onSoft = GlassTuning.softGlass && backdrop.soft
        val s = if (onSoft || w.toLong() * h >= GlassTuning.largeBodyPx && blur >= GlassTuning.halfResBlur.toPx()) 0.5f else 1f
        fillKey(origin, shown, count, style, tint, m, blur, left, top, w, h, path = 0f)
        key[HEADER - 1] = s
        if (!sameAsDrawn(backdrop)) {
            GlassActivity.moved()
            recordBackdrop(layer, backdrop, origin, left, top, w, h, if (count == 1) shown[0] else null, s)
            // moved over its backdrop and nothing else (scrolling, a sheet sliding in): its lens
            // is the same, only what it sees is new
            if (!movedOnly(backdrop)) {
                layer.renderEffect = p.bodyEffect(this, shown, count, style, tint, m, if (onSoft) 0f else blur, left.toFloat(), top.toFloat(), dark, s)
                    .asComposeRenderEffect()
            }
            layer.topLeft = IntOffset.Zero
            bodyLeft = left
            bodyTop = top
            bodyScale = s
            markDrawn(backdrop)
        }
        drawBodyLayer(layer)
        return true
    }

    /** The body layer where it belongs, at full size. */
    private fun DrawScope.drawBodyLayer(layer: GraphicsLayer) {
        translate(bodyLeft.toFloat(), bodyTop.toFloat()) {
            if (bodyScale == 1f) drawLayer(layer) else scale(1f / bodyScale, 1f / bodyScale, Offset.Zero) { drawLayer(layer) }
        }
    }

    private fun DrawScope.exportTo(export: GlassBackdrop, backdrop: GlassBackdrop, origin: Offset, single: GlassPiece?) {
        if (exportTarget === export && exportStamp == bodyStamp && exportOrigin == origin &&
            exportBodyShown == bodyShown
        ) return
        val glassLayer = layer
        val withBody = bodyShown
        GlassStats.exports++
        GlassActivity.moved()
        recordInto(export.layer) {
            exportContent(backdrop, origin, if (withBody) glassLayer else null, single?.scaleX ?: 1f, single?.scaleY ?: 1f,
                single?.centerX ?: 0f, single?.centerY ?: 0f)
        }
        exportTarget = export
        exportStamp = bodyStamp
        exportOrigin = origin
        exportBodyShown = withBody
    }

    /** What glass on this glass sees: the backdrop, and this glass's body (scaled as the piece is) on it. */
    private fun DrawScope.exportContent(backdrop: GlassBackdrop, origin: Offset, body: GraphicsLayer?, sx: Float, sy: Float, cx: Float, cy: Float) {
        translate(-origin.x, -origin.y) { drawLayer(backdrop.layer) }
        if (body != null) {
            if (sx != 1f || sy != 1f) scale(sx, sy, Offset(cx, cy)) { drawBodyLayer(body) } else drawBodyLayer(body)
        }
    }

    /** Draws [block] over [pieces] melted together (on Android 13+; otherwise not at all). */
    fun DrawScope.drawOnMelted(pieces: List<GlassPiece>, style: GlassStyle, block: DrawScope.() -> Unit): Boolean {
        val programs = if (Build.VERSION.SDK_INT >= 33 && GlassDebug.path == GlassPath.Auto) GlassPrograms.get() else null
        programs ?: return false
        programs.drawOnMelted(this, pieces, min(pieces.size, MAX_SHAPES), style, block)
        return true
    }

    /**
     * Glass that moved over its backdrop and changed in nothing else (a list or sheet
     * scrolling, a sheet sliding in): records again only what it sees, and what glass on it
     * sees, from outside the draw. The glass itself (shadow, rim, light) isn't drawn again,
     * and its lens stays. False when anything else changed since it was drawn: draw it then.
     */
    fun follow(density: Density, backdrop: GlassBackdrop, origin: Offset, export: GlassBackdrop?): Boolean {
        val layer = layer ?: return false
        if (!followable) return false
        if (bodyShown) {
            if (!drawnValid || drawnBackdrop !== backdrop || drawnKey[0] != 0f) return false
            val res = drawnKey[HEADER - 1]
            val size = IntSize(ceil(drawnKey[6] * res).toInt(), ceil(drawnKey[7] * res).toInt())
            GlassStats.follows++
            GlassActivity.moved()
            layer.record(density, LayoutDirection.Ltr, size) {
                backdropContent(backdrop, origin, bodyLeft, bodyTop, res)
            }
            drawnKey[2] = origin.x
            drawnKey[3] = origin.y
            bodyStamp++
        }
        if (export != null) {
            if (exportTarget !== export) return false
            val body = if (bodyShown) layer else null
            GlassStats.exports++
            export.layer.record(density, LayoutDirection.Ltr, export.exportSize) {
                exportContent(backdrop, origin, body, bodySx, bodySy, bodyCx, bodyCy)
            }
            exportStamp = if (exportStamp == -2) -2 else bodyStamp
            exportOrigin = origin
            exportBodyShown = bodyShown
        }
        return true
    }

    private fun DrawScope.exportBackdropOnly(export: GlassBackdrop, backdrop: GlassBackdrop, origin: Offset) {
        if (exportTarget === export && exportOrigin == origin && exportStamp == -2) return
        GlassStats.exports++
        recordInto(export.layer) { translate(-origin.x, -origin.y) { drawLayer(backdrop.layer) } }
        exportTarget = export
        exportOrigin = origin
        exportStamp = -2
    }

    private fun fillKey(
        origin: Offset, shown: List<GlassPiece>, count: Int, style: GlassStyle, tint: Color, m: Float, blur: Float,
        left: Int, top: Int, w: Int, h: Int, path: Float,
    ) {
        key.fill(0f)
        key[0] = path
        key[1] = count.toFloat()
        key[2] = origin.x
        key[3] = origin.y
        key[4] = left.toFloat()
        key[5] = top.toFloat()
        key[6] = w.toFloat()
        key[7] = h.toFloat()
        key[8] = blur
        key[9] = style.bevel.value
        key[10] = style.refraction.value * m
        key[11] = style.dispersion * m
        key[12] = style.saturation * m + (1 - m)
        key[13] = style.lift * m
        key[14] = style.spacing.value
        key[15] = style.innerShadow.value
        key[16] = style.innerShadowAlpha * m
        key[17] = style.fill * m
        key[18] = if (dark) 1f else 0f
        key[19] = style.edge * m
        key[20] = style.edgeWidth.value
        var k = HEADER
        for (i in 0 until count) {
            val p = shown[i]
            key[k] = p.left; key[k + 1] = p.top; key[k + 2] = p.right; key[k + 3] = p.bottom
            key[k + 4] = p.radius; key[k + 5] = p.smoothing; key[k + 6] = p.press; key[k + 7] = 1f + (p.zoom - 1f) * m
            key[k + 12] = p.scaleX; key[k + 13] = p.scaleY
            key[k + 14] = p.fillOr(style.fill) * m
            // an invisible tint easing its colour (with the backdrop's tone) changes nothing
            val c = p.tintOr(tint)
            val a = c.alpha * m
            if (a > 0f) {
                key[k + 8] = c.red; key[k + 9] = c.green; key[k + 10] = c.blue; key[k + 11] = a
            }
            k += PER_PIECE
        }
    }

    private fun sameAsDrawn(backdrop: GlassBackdrop) =
        drawnValid && drawnBackdrop === backdrop && key.contentEquals(drawnKey)

    /** Whether all that changed since the body was drawn is where it is over [backdrop]. */
    private fun movedOnly(backdrop: GlassBackdrop): Boolean {
        if (!drawnValid || drawnBackdrop !== backdrop) return false
        for (i in key.indices) if (i != 2 && i != 3 && key[i] != drawnKey[i]) return false
        return true
    }

    private fun markDrawn(backdrop: GlassBackdrop) {
        key.copyInto(drawnKey)
        drawnValid = true
        drawnBackdrop = backdrop
        bodyStamp++
    }

    private val kept = ArrayList<GlassPiece>(MAX_SHAPES)
    private val outerBox = FloatArray(6)
    private val innerBox = FloatArray(6)

    /**
     * The pieces minus any lying wholly inside another (a toolbar button at rest inside its
     * bar): they add nothing to the outline, and their edges would crease the lens.
     */
    private fun withoutHidden(pieces: List<GlassPiece>): List<GlassPiece> {
        if (pieces.size < 2) return pieces
        kept.clear()
        for (i in pieces.indices) {
            val p = pieces[i]
            p.into(innerBox)
            var hidden = false
            for (j in pieces.indices) {
                if (j == i) continue
                pieces[j].into(outerBox)
                // of two identical pieces, keep the first
                if (GlassMath.contains(outerBox, innerBox) && (j < i || !GlassMath.contains(innerBox, outerBox))) {
                    hidden = true
                    break
                }
            }
            if (!hidden) kept += p
        }
        return kept
    }

    private fun GlassPiece.into(out: FloatArray) {
        out[0] = centerX
        out[1] = centerY
        out[2] = width / 2f * scaleX
        out[3] = height / 2f * scaleY
        out[4] = radius * min(scaleX, scaleY)
        out[5] = smoothing
    }

    /**
     * Records the backdrop behind the glass into [layer]. For a [single] piece drawn scaled
     * about its middle, the backdrop is recorded through the inverse scale, so once scaled it
     * lines up with the page again (Kyant does the same with his inverse layer transform).
     */
    private fun DrawScope.recordBackdrop(
        layer: GraphicsLayer, backdrop: GlassBackdrop, origin: Offset, left: Int, top: Int, w: Int, h: Int,
        single: GlassPiece?, resolution: Float = 1f,
    ) {
        GlassStats.bodies++
        bodySx = single?.scaleX ?: 1f
        bodySy = single?.scaleY ?: 1f
        bodyCx = single?.centerX ?: 0f
        bodyCy = single?.centerY ?: 0f
        recordInto(layer, IntSize(ceil(w * resolution).toInt(), ceil(h * resolution).toInt())) {
            backdropContent(backdrop, origin, left, top, resolution)
        }
    }

    /** The backdrop as the body sees it (through the piece's inverse scale), at [resolution]. */
    private fun DrawScope.backdropContent(backdrop: GlassBackdrop, origin: Offset, left: Int, top: Int, resolution: Float) {
        scale(resolution, resolution, Offset.Zero) {
            translate(-left.toFloat(), -top.toFloat()) {
                if (bodySx != 1f || bodySy != 1f) {
                    scale(1f / max(bodySx, 0.05f), 1f / max(bodySy, 0.05f), Offset(bodyCx, bodyCy)) {
                        translate(-origin.x, -origin.y) { drawLayer(backdrop.layer) }
                    }
                } else {
                    translate(-origin.x, -origin.y) { drawLayer(backdrop.layer) }
                }
            }
        }
    }

    @RequiresApi(31)
    private fun blurEffect(blur: Float, saturation: Float): RenderEffect {
        val vibrant = RenderEffect.createColorFilterEffect(
            ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(saturation) })
        )
        return if (blur > 0.5f) {
            RenderEffect.createChainEffect(vibrant, RenderEffect.createBlurEffect(blur, blur, Shader.TileMode.CLAMP))
        } else {
            vibrant
        }
    }

    /** Shape, shadow and rim drawn with ordinary paths, for phones without AGSL. */
    private fun DrawScope.drawFallback(
        pieces: List<GlassPiece>,
        count: Int,
        style: GlassStyle,
        tint: Color,
        light: LightDirection,
        glow: GlassGlow,
        m: Float,
        backdrop: (DrawScope.() -> Unit)?,
    ) {
        val path = Path()
        for (i in 0 until count) {
            val p = pieces[i]
            val piece = outlinePath(p, p.radius, p.scaleX, p.scaleY)
            if (i == 0) path.addPath(piece) else path.op(path, piece, PathOperation.Union)
        }

        // Soft shadow: the shape below itself, a few widening translucent strokes.
        val sa = style.shadowAlpha * m
        if (sa > 0f) {
            val soft = style.shadowSoftness.toPx() / 2f
            translate(0f, style.shadowOffset.toPx()) {
                for (k in 1..4) {
                    drawPath(path, Color.Black.copy(alpha = sa * 0.22f), style = Stroke(width = soft * k / 2.5f))
                }
                drawPath(path, Color.Black.copy(alpha = sa * 0.5f))
            }
        }

        clipPath(path) {
            if (backdrop != null) {
                // the page under what was recorded, as the lens path lays it
                drawRect(if (dark) PAGE_DARK else PAGE_LIGHT)
                backdrop()
                if (tint.alpha > 0f) drawRect(tint.copy(alpha = tint.alpha * m))
            } else {
                val dark = tint.luminanceish() < 0.5f
                val fill = if (dark) style.fallbackDark.deepened() else style.fallbackLight
                val ownTint = if (tint.alpha > 0.5f) tint else fill
                drawRect(ownTint.copy(alpha = ownTint.alpha * m))
            }
            if (glow.strength > 0f) {
                // Kyant's interactive highlight, without a shader
                drawRect(Color.White.copy(alpha = GlassGlow.ALL * glow.strength * m))
                drawCircle(
                    Brush.radialGradient(
                        listOf(Color.White.copy(alpha = GlassGlow.SPOT * glow.strength * m), Color.Transparent),
                        center = glow.center, radius = max(glow.radius, 1f),
                    ),
                    radius = max(glow.radius, 1f), center = glow.center,
                )
            }
        }

        // Rim: two opposite lobes along the light, as the shader's.
        val aim = sqrt(light.x * light.x + light.y * light.y)
        val dir = if (aim > 0.001f) Offset(light.x / aim, light.y / aim) else Offset(-0.7071f, -0.7071f)
        val c = Offset(pieces[0].centerX, pieces[0].centerY)
        val reach = max(size.width, size.height) / 2f
        val hi = 0.5f * style.highlight * m
        drawPath(
            path,
            Brush.linearGradient(
                0f to Color.White.copy(alpha = hi),
                0.5f to Color.White.copy(alpha = hi * style.around),
                1f to Color.White.copy(alpha = hi),
                start = c + dir * reach, end = c - dir * reach,
            ),
            style = Stroke(width = style.rim.toPx() * 2f),
            blendMode = if (Build.VERSION.SDK_INT >= 29) BlendMode.Plus else BlendMode.SrcOver,
        )
        // iOS 27's outline, over the rim's outer edge
        if (style.edge > 0f) {
            clipPath(path) {
                drawPath(path, Color.Black.copy(alpha = style.edge * m), style = Stroke(width = style.edgeWidth.toPx() * 2f))
            }
        }
    }

    private fun outlinePath(p: GlassPiece, radius: Float, sx: Float = 1f, sy: Float = 1f): Path {
        val cx = p.centerX
        val cy = p.centerY
        val pts = GlassMath.outline(
            cx - p.width / 2f * sx, cy - p.height / 2f * sy, cx + p.width / 2f * sx, cy + p.height / 2f * sy,
            radius * min(sx, sy), p.smoothing, 10,
        )
        val path = Path()
        path.moveTo(pts[0], pts[1])
        var i = 2
        while (i < pts.size) {
            path.lineTo(pts[i], pts[i + 1])
            i += 2
        }
        path.close()
        return path
    }

    private companion object {
        /** Kyant's ambient highlight strength. */
        const val AMBIENT = 0.38f
        const val HEADER = 22
        const val PER_PIECE = 15
        const val KEY_SIZE = HEADER + PER_PIECE * MAX_SHAPES
    }
}

/** Which drawing path glass takes; the preview app forces the older ones to compare. */
enum class GlassPath { Auto, BlurOnly, Plain }

/** Thresholds the renderer works with, adjustable for tests. */
internal object GlassTuning {
    /**
     * A body this big (px) is worked out at half resolution: a sheet, a menu, a card — and a
     * bar (a header, a tab bar, a composer), not a button. Bars are the glass that is on
     * screen the whole time and the widest, so their lens is most of the glass work of a
     * frame; at half resolution their 2–5 dp blur hides the difference on any phone screen.
     */
    var largeBodyPx = 400_000L

    /** ... and blurred at least this much, so a sharp lens (a card's 2.5 dp) keeps its detail. */
    val halfResBlur = 3.dp

    /** Glass on glass blurred that much works its lens out at half resolution, unblurred. */
    var softGlass = true
}

object GlassDebug {
    var path by mutableStateOf(GlassPath.Auto)

    /** Bars (a header, a tab bar) work their lens out at half resolution too, not only sheets. */
    var halfResBars: Boolean
        get() = GlassTuning.largeBodyPx < 400_000L
        set(v) { GlassTuning.largeBodyPx = if (v) 120_000L else 400_000L }
}

private fun Color.luminanceish() = 0.2126f * red + 0.7152f * green + 0.0722f * blue

/** Glass over a plain dark page leans towards this (iOS's dark grey 4); over a light one, white. */
internal val GRAPHITE = Color(0xFF3A3A3C)

/**
 * How much of its fill glass takes over a dark page: Apple's glass over black is smoked
 * glass, lifted only just off the page, and shows itself by the light on its edge.
 */
private const val DARK_SHARE = 0.6f

/**
 * In the dark the light on the edge gathers more where the edge faces it, as in Apple's
 * renders: |n·l| to this power over the light all round. 1 in the light, Kyant's.
 */
private const val DARK_FALLOFF = 5f

/**
 * In the light, iOS 27's light from above gathers along the top and bottom edges and leaves
 * the curved ends dark: |n·l| to the fourth. (Kyant's is 1, which reaches round the ends.)
 */
private const val LIGHT_FALLOFF = 4f

/** ...and is quieter: a bright edge reads as harsh against dark glass. */
private const val DARK_GLINT = 0.85f

/** What a page looks like where nothing behind the glass was recorded, light and dark. */
private val PAGE_LIGHT = Color.White
private val PAGE_DARK = Color.Black

/** The piece's own tint, or the glass's. */
internal fun GlassPiece.tintOr(tint: Color): Color = if (this.tint.isSpecified) this.tint else tint

internal fun GlassPiece.fillOr(fill: Float): Float = if (this.fill.isNaN()) fill else this.fill

/**
 * The glass shaders, compiled once for the whole app and shared by every piece of glass:
 * a draw takes a snapshot of the uniforms when it is recorded, so one instance of each is
 * enough. Null if this phone's AGSL compiler rejects them (glass then uses the blur path).
 */
@RequiresApi(33)
internal class GlassPrograms private constructor() {
    private val bodySingle = RuntimeShader(BODY_SINGLE)
    private val bodyMulti = RuntimeShader(BODY_MULTI)
    private val shadow = RuntimeShader(SHADOW)
    private val surfaceMulti = RuntimeShader(SURFACE_MULTI)
    private val highlight = RuntimeShader(HIGHLIGHT)
    private val glow = RuntimeShader(GLOW)
    private val cover = RuntimeShader(COVER)
    private val coverBrush = ShaderBrush(cover)
    private val shadowBrush = ShaderBrush(shadow)
    private val surfaceMultiBrush = ShaderBrush(surfaceMulti)
    private val glowBrush = ShaderBrush(glow)

    private val box = FloatArray(MAX_SHAPES * 4)
    private val shape = FloatArray(MAX_SHAPES * 4)
    private val tints = FloatArray(MAX_SHAPES * 4)
    private val fills = FloatArray(MAX_SHAPES)
    private val stretch = FloatArray(MAX_SHAPES * 2)

    private fun fillShapes(pieces: List<GlassPiece>, count: Int, dx: Float, dy: Float, m: Float, res: Float = 1f) {
        box.fill(0f)
        shape.fill(0f)
        stretch.fill(1f)
        for (i in 0 until MAX_SHAPES) shape[i * 4 + 3] = 1f
        for (i in 0 until count) {
            val p = pieces[i]
            val j = i * 4
            box[j] = (p.centerX - dx) * res
            box[j + 1] = (p.centerY - dy) * res
            box[j + 2] = p.width / 2f * res
            box[j + 3] = p.height / 2f * res
            stretch[i * 2] = max(p.scaleX, 0.05f)
            stretch[i * 2 + 1] = max(p.scaleY, 0.05f)
            shape[j] = p.radius * res
            shape[j + 1] = p.smoothing
            shape[j + 2] = p.press
            shape[j + 3] = 1f + (p.zoom - 1f) * m
        }
    }

    private fun RuntimeShader.setShapes(count: Int, merge: Float) {
        setFloatUniform("shapeCount", count.toFloat())
        setFloatUniform("shapeBox", box)
        setFloatUniform("shapeStyle", shape)
        setFloatUniform("shapeStretch", stretch)
        setFloatUniform("merge", merge)
    }

    fun bodyEffect(
        scope: DrawScope, pieces: List<GlassPiece>, count: Int, style: GlassStyle, tint: Color, m: Float,
        blur: Float, left: Float, top: Float, dark: Boolean, res: Float = 1f,
    ): RenderEffect = with(scope) {
        // lengths in the layer's px: [res] of the screen's for a body worked out at lower resolution
        fillShapes(pieces, count, left, top, m, res)
        val s = if (count == 1) bodySingle else bodyMulti
        if (count == 1) {
            val c = pieces[0].tintOr(tint)
            s.setFloatUniform("box", box[0], box[1], box[2], box[3])
            s.setFloatUniform("shape", shape[0], shape[1], shape[2], shape[3])
            // a single piece is drawn unscaled and scaled as a whole
            s.setFloatUniform("stretch", 1f, 1f)
            s.setFloatUniform("tint", c.red, c.green, c.blue, c.alpha * m)
            s.setFloatUniform("fill", pieces[0].fillOr(style.fill) * m)
        } else {
            tints.fill(0f)
            for (i in 0 until count) {
                val c = pieces[i].tintOr(tint)
                tints[i * 4] = c.red
                tints[i * 4 + 1] = c.green
                tints[i * 4 + 2] = c.blue
                tints[i * 4 + 3] = c.alpha * m
            }
            fills.fill(0f)
            for (i in 0 until count) fills[i] = pieces[i].fillOr(style.fill) * m
            s.setShapes(count, style.spacing.toPx() * 2f * res)
            s.setFloatUniform("shapeTint", tints)
            s.setFloatUniform("shapeFill", fills)
        }
        s.setFloatUniform("bevel", style.bevel.toPx() * res)
        s.setFloatUniform("refraction", style.refraction.toPx() * m * res)
        s.setFloatUniform("dispersion", style.dispersion * m)
        s.setFloatUniform("saturation", 1f + (style.saturation - 1f) * m)
        s.setFloatUniform("lift", style.lift * m)
        s.setFloatUniform("inner", style.innerShadow.toPx() * res, style.innerShadowAlpha * m)
        s.setFloatUniform("edge", style.edge * m, style.edgeWidth.toPx() * res)
        s.setFloatUniform("material", GRAPHITE.red, GRAPHITE.green, GRAPHITE.blue, DARK_SHARE)
        val page = if (dark) PAGE_DARK else PAGE_LIGHT
        s.setFloatUniform("page", page.red, page.green, page.blue)
        val glass = RenderEffect.createRuntimeShaderEffect(s, "content")
        if (blur * res > 0.5f) {
            RenderEffect.createChainEffect(glass, RenderEffect.createBlurEffect(blur * res, blur * res, Shader.TileMode.CLAMP))
        } else {
            glass
        }
    }

    /** Kyant's highlight shader set up for [piece], lit along [light]. */
    fun highlightShader(piece: GlassPiece, light: LightDirection, ambient: Boolean, falloff: Float, around: Float, inset: Float): RuntimeShader {
        val aim = sqrt(light.x * light.x + light.y * light.y)
        val dx = if (aim > 0.001f) light.x / aim else -0.7071f
        val dy = if (aim > 0.001f) light.y / aim else -0.7071f
        highlight.setFloatUniform("box", piece.centerX, piece.centerY, piece.width / 2f, piece.height / 2f)
        highlight.setFloatUniform("shape", piece.radius, piece.smoothing, 0f, 0f)
        highlight.setFloatUniform("lightDir", dx, dy)
        highlight.setFloatUniform("falloff", falloff)
        highlight.setFloatUniform("ambient", if (ambient) 1f else 0f)
        highlight.setFloatUniform("around", around)
        highlight.setFloatUniform("inset", inset)
        highlight.setColorUniform("color", android.graphics.Color.WHITE)
        return highlight
    }

    /**
     * Kyant's interactive highlight while a finger is on the glass, lighting all of it: 12 %
     * white added all over (his is 8 %), and 15 % more round the finger, fading out at
     * [GlassGlow.radiusFor]; clipped to the glass.
     */
    fun drawGlow(scope: DrawScope, outline: Path, piece: GlassPiece, g: GlassGlow, m: Float) = with(scope) {
        val strength = g.strength * m
        if (strength <= 0f) return@with
        clipPath(outline) {
            drawRect(
                Color.White.copy(alpha = (GlassGlow.ALL * strength).coerceAtMost(1f)),
                Offset(piece.left, piece.top), Size(piece.width, piece.height), blendMode = BlendMode.Plus,
            )
            glow.setFloatUniform("position", g.center.x, g.center.y)
            glow.setFloatUniform("radius", max(g.radius, 1f))
            glow.setColorUniform("color", Color.White.copy(alpha = (GlassGlow.SPOT * strength).coerceAtMost(1f)).toArgb())
            drawRect(glowBrush, Offset(piece.left, piece.top), Size(piece.width, piece.height), blendMode = BlendMode.Plus)
        }
    }

    fun drawShadowField(
        scope: DrawScope, pieces: List<GlassPiece>, count: Int, style: GlassStyle, m: Float,
        l: Float, t: Float, r: Float, b: Float,
    ) = with(scope) {
        val alpha = style.shadowAlpha * m
        if (alpha <= 0f) return@with
        val dy = style.shadowOffset.toPx()
        val soft = style.shadowSoftness.toPx() / 2f
        val reach = soft * 2f + abs(dy) + 2f + style.spacing.toPx() / 2f
        fillShapes(pieces, count, 0f, 0f, m)
        shadow.setShapes(count, style.spacing.toPx() * 2f)
        shadow.setFloatUniform("shadow", dy, soft, alpha, 0f)
        drawRect(shadowBrush, Offset(l - reach, t - reach), Size(r - l + 2 * reach, b - t + 2 * reach))
    }

    /**
     * Draws [block] (what lies on the glass: its surface colour) over the shapes melted together,
     * as one: across the bridges between them too, and nowhere twice.
     */
    fun drawOnMelted(scope: DrawScope, pieces: List<GlassPiece>, count: Int, style: GlassStyle, block: DrawScope.() -> Unit) = with(scope) {
        var l = Float.MAX_VALUE
        var t = Float.MAX_VALUE
        var r = -Float.MAX_VALUE
        var b = -Float.MAX_VALUE
        for (i in 0 until count) {
            val p = pieces[i]
            l = min(l, p.centerX - p.width / 2f * p.scaleX); t = min(t, p.centerY - p.height / 2f * p.scaleY)
            r = max(r, p.centerX + p.width / 2f * p.scaleX); b = max(b, p.centerY + p.height / 2f * p.scaleY)
        }
        val bounds = androidx.compose.ui.geometry.Rect(l - 2f, t - 2f, r + 2f, b + 2f)
        fillShapes(pieces, count, 0f, 0f, 1f)
        cover.setShapes(count, style.spacing.toPx() * 2f)
        val canvas = drawContext.canvas
        canvas.saveLayer(bounds, androidx.compose.ui.graphics.Paint())
        drawRect(coverBrush, bounds.topLeft, bounds.size)
        canvas.saveLayer(bounds, androidx.compose.ui.graphics.Paint().apply { blendMode = BlendMode.SrcIn })
        block()
        canvas.restore()
        canvas.restore()
    }

    /** Kyant's highlight and interactive highlight for shapes melting together, added on top. */
    fun drawSurfaceField(
        scope: DrawScope, pieces: List<GlassPiece>, count: Int, style: GlassStyle,
        light: LightDirection, g: GlassGlow, m: Float, l: Float, t: Float, r: Float, b: Float,
        falloff: Float, glint: Float,
    ) = with(scope) {
        val strength = style.highlight * m * glint
        val glowing = g.strength * m
        if (strength <= 0f && glowing <= 0f) return@with
        fillShapes(pieces, count, 0f, 0f, m)
        val aim = sqrt(light.x * light.x + light.y * light.y)
        surfaceMulti.setShapes(count, style.spacing.toPx() * 2f)
        surfaceMulti.setFloatUniform("bevel", style.bevel.toPx())
        surfaceMulti.setFloatUniform(
            "lightDir", if (aim > 0.001f) light.x / aim else -0.7071f, if (aim > 0.001f) light.y / aim else -0.7071f,
        )
        surfaceMulti.setFloatUniform("highlight", strength)
        surfaceMulti.setFloatUniform("rim", ceil(style.rim.toPx()))
        surfaceMulti.setFloatUniform("falloff", falloff)
        surfaceMulti.setFloatUniform("around", style.around)
        surfaceMulti.setFloatUniform("inset", if (style.edge > 0f) style.edgeWidth.toPx() else 0f)
        surfaceMulti.setFloatUniform("glow", g.center.x, g.center.y, g.radius, glowing)
        // merged shapes swell past their own bounds by up to merge / 4
        val pad = 2f + style.spacing.toPx() / 2f
        drawRect(
            surfaceMultiBrush, Offset(l - pad, t - pad), Size(r - l + 2 * pad, b - t + 2 * pad),
            blendMode = BlendMode.Plus,
        )
    }

    companion object {
        private var instance: GlassPrograms? = null
        private var failed = false

        fun get(): GlassPrograms? {
            if (instance == null && !failed) {
                instance = try {
                    GlassPrograms()
                } catch (e: RuntimeException) {
                    failed = true
                    Log.e("LiquidGlass", "glass shaders rejected, falling back to blur", e)
                    null
                }
            }
            return instance
        }
    }
}

/**
 * The style's tint: between its light and dark tints for a backdrop of brightness [tone], or
 * without [GlassStyle.adaptive] the [dark] theme's.
 */
internal fun GlassStyle.tintFor(tone: Float, dark: Boolean): Color = when {
    !adaptive -> if (dark) darkTint.deepened() else lightTint
    dark -> lerp(darkTint.deepened(), lightTint, tone.coerceIn(0f, 1f) * 0.8f)
    else -> lerp(darkTint, lightTint, tone.coerceIn(0f, 1f))
}

/**
 * Dark mode's glass sits a little deeper than its tokens. Done here, the one place every
 * surface takes its tint, so a button, a menu and the tab bar all move together, and on top
 * of the user's tuning rather than in place of it. A faint shade (a tab bar's indicator)
 * stays as it is.
 */
internal fun Color.deepened(): Color = if (alpha < MATERIAL) this else Color(
    red = red * 0.72f,
    green = green * 0.72f,
    blue = blue * 0.72f,
    alpha = (alpha + 0.1f).coerceAtMost(1f),
)
