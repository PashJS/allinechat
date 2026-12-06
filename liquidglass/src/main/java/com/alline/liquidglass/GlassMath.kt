package com.alline.liquidglass

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh

/**
 * The shader's geometry on the CPU: the same distance field, for the outlines drawn on
 * older Android, for hit tests, and for unit tests that pin the shader's maths down.
 */
object GlassMath {
    /** Apple's continuous corner runs this much further along each side than a circular one. */
    const val CONTINUOUS_EXTENT = 1.528f

    /** Superellipse exponent of a continuous corner (2 would be a circle). */
    const val CONTINUOUS_EXPONENT = 3.26f

    /** Corner length and exponent for a box of half size (hx, hy), as in the shader's sdBox. */
    fun corner(hx: Float, hy: Float, radius: Float, smoothing: Float): Pair<Float, Float> {
        val m = min(hx, hy)
        val r = min(radius, m)
        val big = r * (1f + (CONTINUOUS_EXTENT - 1f) * smoothing)
        val extent = min(big, m)
        val t = ((m - r) / max(big - r, 0.001f)).coerceIn(0f, 1f)
        val exponent = 2f + (CONTINUOUS_EXPONENT - 2f) * smoothing * t
        return extent to exponent
    }

    /** Signed distance from (px, py) to a box centred on the origin; negative inside. */
    fun box(px: Float, py: Float, hx: Float, hy: Float, radius: Float, smoothing: Float): Float {
        val (extent, e) = corner(hx, hy, radius, smoothing)
        val qx = abs(px) - hx + extent
        val qy = abs(py) - hy + extent
        val ox = max(qx, 0f)
        val oy = max(qy, 0f)
        val outside = if (e < 2.001f) sqrt(ox * ox + oy * oy) else ((ox + 0.00001f).pow(e) + (oy + 0.00001f).pow(e)).pow(1f / e)
        return outside + min(max(qx, qy), 0f) - extent
    }

    /**
     * Smooth minimum of two distances, and how much of [b] the result is made of.
     * Shapes melt together once they are closer than [k] / 2.
     */
    fun smoothUnion(a: Float, b: Float, k: Float): Pair<Float, Float> {
        val kk = max(k, 0.0001f)
        val h = (0.5f + 0.5f * (a - b) / kk).coerceIn(0f, 1f)
        return (a + (b - a) * h - kk * h * (1f - h)) to h
    }

    /**
     * Whether the box (cx, cy, hx, hy, radius, smoothing) `inner` lies wholly inside `outer`,
     * to within [slop] px: then it adds nothing to the glass and only creases the lens.
     */
    fun contains(outer: FloatArray, inner: FloatArray, slop: Float = 0.75f): Boolean {
        val pts = outline(
            inner[0] - inner[2], inner[1] - inner[3], inner[0] + inner[2], inner[1] + inner[3],
            inner[4], inner[5], 3,
        )
        var i = 0
        while (i < pts.size) {
            if (box(pts[i] - outer[0], pts[i + 1] - outer[1], outer[2], outer[3], outer[4], outer[5]) > slop) return false
            i += 2
        }
        return true
    }

    /** How far the edge pulls the background in at depth [depth] into a bevel [bevel] wide. */
    fun bend(depth: Float, bevel: Float): Float {
        val x = (1f - depth / max(bevel, 0.001f)).coerceIn(0f, 1f)
        return 1f - sqrt(1f - x * x)
    }

    /**
     * Outline of a rounded box from (left, top) to (right, bottom), clockwise from the top
     * edge, matching [box]'s zero contour: [segments] points per corner.
     */
    fun outline(
        left: Float, top: Float, right: Float, bottom: Float,
        radius: Float, smoothing: Float, segments: Int = 12,
    ): FloatArray {
        val hx = (right - left) / 2f
        val hy = (bottom - top) / 2f
        val cx = left + hx
        val cy = top + hy
        val (extent, e) = corner(hx, hy, radius, smoothing)
        val out = FloatArray(4 * (segments + 1) * 2)
        var i = 0
        // corner centres, clockwise from top right; each sweeps a quarter turn
        val signs = arrayOf(1f to -1f, 1f to 1f, -1f to 1f, -1f to -1f)
        for ((c, s) in signs.withIndex()) {
            val ccx = cx + s.first * (hx - extent)
            val ccy = cy + s.second * (hy - extent)
            for (k in 0..segments) {
                // angle from the vertical side-start to the horizontal side-end, per corner
                val a = (c - 1) * (Math.PI / 2) + k * (Math.PI / 2) / segments
                val ca = cos(a).toFloat()
                val sa = sin(a).toFloat()
                // superellipse: |x|^e + |y|^e = extent^e
                val x = extent * abs(ca).pow(2f / e) * sign(ca)
                val y = extent * abs(sa).pow(2f / e) * sign(sa)
                out[i++] = ccx + x
                out[i++] = ccy + y
            }
        }
        return out
    }

    private fun sign(v: Float) = if (v < 0f) -1f else 1f

    /** iOS rubber band: past an edge by [over], with [dimension] the travel, moves this far. */
    fun rubberBand(over: Float, dimension: Float, c: Float = 0.55f): Float {
        if (dimension <= 0f) return 0f
        val a = abs(over)
        val moved = (1f - 1f / (a * c / dimension + 1f)) * dimension
        return if (over < 0f) -moved else moved
    }

    /** Spring stiffness for an iOS-style response (seconds), unit mass. */
    fun stiffness(response: Float): Float {
        val w = (2.0 * Math.PI / response).toFloat()
        return w * w
    }

    /**
     * Width of jelly glass of width [scale] moving at [wobble] (ranges per second, positive
     * along the way it is going): wider while it rushes on, narrower while it overshoots and
     * swings back. By default a little gentler than Kyant's squash, and never more than 0.12
     * either way, so a fast slide doesn't blow the glass up; Kyant's is [gain] 0.075, [clamp] 0.2.
     */
    fun squashX(scale: Float, wobble: Float, gain: Float = 0.06f, clamp: Float = 0.12f): Float =
        scale / (1f - (wobble * gain).coerceIn(-clamp, clamp))

    /** Height to go with [squashX]: a little flatter while it rushes, taller swinging back. */
    fun squashY(scale: Float, wobble: Float, gain: Float = 0.02f, clamp: Float = 0.08f): Float =
        scale * (1f - (wobble * gain).coerceIn(-clamp, clamp))

    /**
     * How far glass [w] x [h] px leans after a finger dragged [drag] px, as Kyant's: a
     * twentieth of the drag at first, easing off so it never quite reaches its own thickness.
     */
    fun dragLean(drag: Float, w: Float, h: Float): Float {
        val most = max(min(w, h), 1f)
        return most * tanh(0.05f * drag / most)
    }

    /**
     * Width scale of glass [w] x [h] px at [scale], dragged [dx], [dy] px: it stretches along
     * the drag as a layer scale (an oval), [grow] px for a drag as long as the glass is that
     * way, then ever less for each length more (logarithmically): there is no point where it
     * stops, but every bit takes more pull. Nothing gets thinner. [grow] is 4 dp in px.
     *
     * Every side gains the same few px for a drag of its own length, so all glass keeps its
     * shape as a round button does: a circle turns oval as Kyant's, a pill dragged across
     * turns oval as a circle of its thickness, and a long pill or bar dragged along its length
     * hardly gets any wider.
     */
    fun draggedScaleX(scale: Float, dx: Float, dy: Float, w: Float, h: Float, grow: Float): Float =
        draggedScale(scale, dx, dx, dy, w, grow)

    /** Height scale to go with [draggedScaleX]. */
    fun draggedScaleY(scale: Float, dx: Float, dy: Float, w: Float, h: Float, grow: Float): Float =
        draggedScale(scale, dy, dx, dy, h, grow)

    private fun draggedScale(scale: Float, d: Float, dx: Float, dy: Float, side: Float, grow: Float): Float {
        val r = sqrt(dx * dx + dy * dy)
        if (r < 1e-3f) return scale
        val length = max(side, 1f)
        return scale + grow / length * resist(abs(d / r * d) / length)
    }

    /**
     * Where glass [w] x [h] px at press scale [k] goes while a finger has dragged it [dx],
     * [dy] px: written to [out] as layer scale x, y and offset x, y. It leans after the finger
     * ([dragLean]) and stretches along the drag about its middle, keeping its shape
     * ([draggedScaleX]).
     */
    fun dragPose(k: Float, dx: Float, dy: Float, w: Float, h: Float, grow: Float, out: FloatArray) {
        out[0] = draggedScaleX(k, dx, dy, w, h, grow)
        out[1] = draggedScaleY(k, dx, dy, w, h, grow)
        out[2] = dragLean(dx, w, h)
        out[3] = dragLean(dy, w, h)
    }

    /** 1 at one length, then ever slower: log2(1 + lengths). */
    private fun resist(lengths: Float): Float = (ln(1f + lengths) / ln(2f))

    /** True when moving from [from] to [to] passes over [mark] (a switch's middle). */
    fun crossed(from: Float, to: Float, mark: Float = 0.5f): Boolean = (from < mark) != (to < mark)
}
