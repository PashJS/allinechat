package com.alline.chat.sticker

import java.io.ByteArrayOutputStream
import java.util.zip.Inflater
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sin

/*
 * ACS, the Alline Chat Sticker format: decoding, evaluating and drawing compact vector animations.
 *
 * Plain Kotlin with no Android dependencies: a sticker draws itself through [AcsCanvas], which
 * AcsAndroid.kt implements with android.graphics (and which a test can implement with anything).
 * A sticker plays every frame once (the intro), then repeats frames loop..frames for as long as
 * it is shown, so it always rests on its expression. The format is specified in
 * design/stickers/FORMAT.md; the encoders are design/stickers/acs.py and acs-encoder.js.
 */

/** What a sticker draws on: paths in sticker coordinates, mapped through an affine matrix. */
interface AcsCanvas {
    /** The current matrix as [a, b, c, d, e, f]: x' = a*x + c*y + e, y' = b*x + d*y + f. */
    fun setMatrix(m: FloatArray)
    fun beginPath()
    fun moveTo(x: Float, y: Float)
    fun cubicTo(x1: Float, y1: Float, x2: Float, y2: Float, x: Float, y: Float)
    fun close()
    fun fill(paint: AcsPaint, alpha: Float, evenOdd: Boolean)

    /** Strokes the path. [dashes] are on and off lengths (null: a solid line), starting [dashOffset] into them. */
    fun stroke(
        paint: AcsPaint, alpha: Float, width: Float, cap: Int, join: Int, miter: Float,
        dashes: FloatArray?, dashOffset: Float,
    )

    /** Keeps everything drawn inside a rectangle (under the current matrix) until the matching [restoreClip]. */
    fun clipRect(x: Float, y: Float, w: Float, h: Float)
    fun restoreClip()
}

/** A solid colour or a gradient, in sticker coordinates. Colours are ARGB. */
class AcsPaint internal constructor(
    val type: Int,                                   // SOLID, LINEAR or RADIAL
    color: Int,
    val x0: Float, val y0: Float, val x1: Float, val y1: Float,
    val colors: IntArray, val positions: FloatArray,
) {
    /** The colour of a SOLID paint; an animated colour changes it from frame to frame. */
    var color: Int = color
        internal set

    /** Somewhere for a renderer to keep its own shader for this paint. */
    var cache: Any? = null
    val radius: Float get() = hypot(x1 - x0, y1 - y0)

    companion object {
        const val SOLID = 0
        const val LINEAR = 1
        const val RADIAL = 2
        const val CAP_BUTT = 0
        const val CAP_ROUND = 1
        const val CAP_SQUARE = 2
        const val JOIN_MITER = 0
        const val JOIN_ROUND = 1
        const val JOIN_BEVEL = 2
    }
}

class AcsFormatException(message: String) : Exception(message)

/** The shapes and paints a pack's stickers share (pack.acsl), loaded once per pack. */
class AcsLibrary internal constructor(
    internal val id: Int,
    internal val paints: List<AcsPaint>,
    internal val paths: List<AcsPathData>,
) {
    companion object {
        fun decode(bytes: ByteArray): AcsLibrary {
            if (bytes.size < 5 || bytes[0] != 'A'.code.toByte() || bytes[1] != 'C'.code.toByte() ||
                bytes[2] != 'L'.code.toByte() || bytes[3].toInt() != 1
            ) throw AcsFormatException("not an ACS library")
            val body = bytes.copyOfRange(5, bytes.size).let { if (bytes[4].toInt() and 1 != 0) inflate(it) else it }
            val r = Reader(body)
            val paints = readPaints(r)
            val paths = readPaths(r)
            return AcsLibrary(fnv1a(body), paints, paths)
        }
    }
}

/** One sticker: decode it once, then draw any frame. */
class AcsSticker private constructor(
    val fps: Int,
    val frames: Int,
    /** Frames before this play once; from here to [frames] they repeat. */
    val loop: Int,
    val width: Int,
    val height: Int,
    private val paints: List<AcsPaint>,
    private val paths: List<AcsPathData>,
    private val tracks: List<Track>,
    private val root: Node,
) {
    /** The frame to show [seconds] after the sticker started: the intro once, then the loop. */
    fun frameAt(seconds: Double): Float {
        val f = seconds * fps
        if (f < frames) return f.toFloat()
        if (loop >= frames) return (frames - 1).toFloat()
        return (loop + (f - loop) % (frames - loop)).toFloat()
    }

    /** The frame a still sticker shows: the last one, the sticker's expression. */
    val restingFrame: Float get() = (frames - 1).toFloat()

    /** Draws [frame] at [scale] (1 = [width] pixels wide) through [target]. */
    fun render(target: AcsCanvas, frame: Float, scale: Float) {
        val m = floatArrayOf(scale, 0f, 0f, scale, 0f, 0f)
        canvasSink.target = target
        draw(root, target, frame, m, 1f)
        canvasSink.target = null
    }

    private val tmp = FloatArray(3)
    private val local = FloatArray(6)
    private val canvasSink = CanvasSink()

    private fun draw(node: Node, target: AcsCanvas, f: Float, parent: FloatArray, alpha: Float) {
        when (node) {
            is Node.Group -> {
                val a2 = alpha * node.opacity.value(tracks, f)[0] / 100f
                if (a2 <= 0f) return
                localMatrix(node.anchor, node.position, node.scale, node.rotation, f, local)
                multiply(parent, local, node.world)
                val clip = node.clip
                if (clip != null) {
                    target.setMatrix(node.world)
                    target.clipRect(clip[0], clip[1], clip[2], clip[3])
                }
                for (child in node.children) draw(child, target, f, node.world, a2)
                if (clip != null) target.restoreClip()
            }
            is Node.Shape -> {
                target.setMatrix(parent)
                target.beginPath()
                for (g in node.geoms) trace(g, canvasSink, f)
                for (u in node.uses) {
                    val o = u.opacity.value(tracks, f)[0]
                    if (o <= 0f) continue
                    val al = min(1f, alpha * o / 100f)
                    val paint = when {
                        u.colorPaint != null -> u.colorPaint.also {
                            tracks[u.colorTrack].evaluate(f, tmp)
                            it.color = argb(1f, byte(tmp[0]), byte(tmp[1]), byte(tmp[2]))
                        }
                        u.gradient != null -> gradientPaint(u.gradient, f)
                        else -> paints[u.paint]
                    }
                    if (u.stroke) {
                        val w = u.width.value(tracks, f)[0]
                        if (w <= 0f) continue
                        target.stroke(paint, al, w, u.cap, u.join, u.miter, u.dashes, u.dashOffset)
                    } else {
                        target.fill(paint, al, u.evenOdd)
                    }
                }
            }
        }
    }

    /** local = T(position) * R(rotation) * S(scale) * T(-anchor), as [a, b, c, d, e, f]. */
    private fun localMatrix(anchor: Prop, position: Prop, scale: Prop, rotation: Prop, f: Float, out: FloatArray) {
        val p = position.value(tracks, f)
        val px = p[0]; val py = p[1]
        val a = anchor.value(tracks, f)
        val ax = a[0]; val ay = a[1]
        val s = scale.value(tracks, f)
        val sx = s[0] / 100f; val sy = s[1] / 100f
        val rad = Math.toRadians(rotation.value(tracks, f)[0].toDouble())
        val c = cos(rad).toFloat(); val sn = sin(rad).toFloat()
        out[0] = c * sx; out[1] = sn * sx; out[2] = -sn * sy; out[3] = c * sy
        out[4] = px - (out[0] * ax + out[2] * ay); out[5] = py - (out[1] * ax + out[3] * ay)
    }

    private fun gradientPaint(g: Gradient, f: Float): AcsPaint {
        val s = g.start.value(tracks, f)
        val x0 = s[0]; val y0 = s[1]
        val e = g.end.value(tracks, f)
        if (g.stopTrack < 0) return AcsPaint(g.type, 0, x0, y0, e[0], e[1], g.colors!!, g.positions!!)
        val trk = tracks[g.stopTrack]
        val v = FloatArray(trk.dims)
        trk.evaluate(f, v)
        val stops = List(g.n) { k -> floatArrayOf(v[4 * k], v[4 * k + 1] * 255f, v[4 * k + 2] * 255f, v[4 * k + 3] * 255f) }
        val alphas = List((trk.dims - 4 * g.n) / 2) { k -> floatArrayOf(v[4 * g.n + 2 * k], v[4 * g.n + 2 * k + 1]) }
        val (colors, positions) = mergeStops(stops, alphas)
        return AcsPaint(g.type, 0, x0, y0, e[0], e[1], colors, positions)
    }

    private fun trace(g: Geom, sink: PathSink, f: Float) {
        when (g) {
            is Geom.Ellipse -> ellipse(sink, g.cx, g.cy, g.w, g.h)
            is Geom.Path -> tracePath(sink, paths[g.path], null, 0f, g.dx, g.dy)
            is Geom.Blend -> {
                tracks[g.weight].evaluate(f, tmp)
                tracePath(sink, paths[g.a], paths[g.b], tmp[0], g.dx, g.dy)
            }
            is Geom.Keyed -> {
                val trk = tracks[g.track]
                val seg = trk.evaluate(f, tmp)
                val k = seg.toInt()
                val a = paths[trk.values[k].toInt()]
                val b = paths[trk.values[min(k + 1, trk.times.size - 1)].toInt()]
                tracePath(sink, a, if (b.v.size == a.v.size) b else null, seg - k, g.dx, g.dy)
            }
            is Geom.Transform -> {
                localMatrix(g.anchor, g.position, g.scale, g.rotation, f, g.sink.m)
                g.sink.next = sink
                for (c in g.geoms) trace(c, g.sink, f)
            }
            is Geom.Trim -> {
                val s = g.start.value(tracks, f)[0]
                val e = g.end.value(tracks, f)[0]
                val o = g.offset.value(tracks, f)[0]
                if (g.mode == 2) {
                    val c = Collector()
                    for (x in g.geoms) trace(x, c, f)
                    for (piece in trim(c.contours, s, e, o)) piece.emit(sink)
                } else {
                    for (x in g.geoms) {
                        val c = Collector()
                        trace(x, c, f)
                        for (piece in trim(c.contours, s, e, o)) piece.emit(sink)
                    }
                }
            }
        }
    }

    private fun tracePath(t: PathSink, p: AcsPathData, q: AcsPathData?, w: Float, dx: Float, dy: Float) {
        val n = p.v.size / 2
        if (n == 0) return
        fun at(a: FloatArray, b: FloatArray?, j: Int) = if (b == null) a[j] else a[j] + (b[j] - a[j]) * w
        fun vx(k: Int) = at(p.v, q?.v, 2 * k) + dx
        fun vy(k: Int) = at(p.v, q?.v, 2 * k + 1) + dy
        fun seg(a: Int, b: Int) = t.cubicTo(
            vx(a) + at(p.o, q?.o, 2 * a), vy(a) + at(p.o, q?.o, 2 * a + 1),
            vx(b) + at(p.i, q?.i, 2 * b), vy(b) + at(p.i, q?.i, 2 * b + 1), vx(b), vy(b),
        )
        t.moveTo(vx(0), vy(0))
        for (k in 1 until n) seg(k - 1, k)
        if (p.closed) {
            seg(n - 1, 0)
            t.close()
        }
    }

    companion object {
        /** Decodes a sticker; a sticker that is part of a pack needs that pack's [library]. */
        fun decode(bytes: ByteArray, library: AcsLibrary? = null): AcsSticker {
            if (bytes.size < 14 || bytes[0] != 'A'.code.toByte() || bytes[1] != 'C'.code.toByte() ||
                bytes[2] != 'S'.code.toByte() || bytes[3].toInt() != 1
            ) throw AcsFormatException("not an ACS sticker")
            val flags = bytes[4].toInt()
            val u16 = { i: Int -> (bytes[i].toInt() and 0xFF) or ((bytes[i + 1].toInt() and 0xFF) shl 8) }
            var pos = 14
            var lib: AcsLibrary? = null
            if (flags and 2 != 0) {
                val id = (0..3).fold(0) { acc, k -> acc or ((bytes[14 + k].toInt() and 0xFF) shl (8 * k)) }
                if (library == null || library.id != id) throw AcsFormatException("this sticker needs its pack library")
                lib = library
                pos = 18
            }
            val body = bytes.copyOfRange(pos, bytes.size).let { if (flags and 1 != 0) inflate(it) else it }
            val r = Reader(body)
            val paints = (lib?.paints ?: emptyList()) + readPaints(r)
            val paths = (lib?.paths ?: emptyList()) + readPaths(r)
            val tracks = List(r.uv()) { readTrack(r) }
            val root = readNode(r)
            if (r.i != body.size) throw AcsFormatException("trailing bytes")
            return AcsSticker(bytes[5].toInt() and 0xFF, u16(6), u16(8), u16(10), u16(12), paints, paths, tracks, root)
        }
    }
}

// --- the decoded structure ---------------------------------------------------------------
internal class AcsPathData(val closed: Boolean, val v: FloatArray, val i: FloatArray, val o: FloatArray)

internal class Prop(private val static: FloatArray?, private val track: Int, dims: Int) {
    private val out = FloatArray(dims)
    fun value(tracks: List<Track>, f: Float): FloatArray {
        if (static != null) return static
        tracks[track].evaluate(f, out)
        return out
    }
}

internal sealed class Node {
    class Group(
        val anchor: Prop, val position: Prop, val scale: Prop, val rotation: Prop, val opacity: Prop,
        /** x, y, width, height: the children show only inside this rectangle. */
        val clip: FloatArray?,
        val children: List<Node>,
    ) : Node() {
        val world = FloatArray(6)
    }

    class Shape(val geoms: List<Geom>, val uses: List<Use>) : Node()
}

internal sealed class Geom {
    class Path(val path: Int, val dx: Float, val dy: Float) : Geom()
    class Ellipse(val cx: Float, val cy: Float, val w: Float, val h: Float) : Geom()
    class Blend(val a: Int, val b: Int, val dx: Float, val dy: Float, val weight: Int) : Geom()
    class Keyed(val track: Int, val dx: Float, val dy: Float) : Geom()
    class Transform(val anchor: Prop, val position: Prop, val scale: Prop, val rotation: Prop, val geoms: List<Geom>) : Geom() {
        val sink = MatrixSink()
    }
    class Trim(val mode: Int, val start: Prop, val end: Prop, val offset: Prop, val geoms: List<Geom>) : Geom()
}

internal class Gradient(
    val type: Int, val start: Prop, val end: Prop,
    val n: Int, val stopTrack: Int,                   // animated stops: n colour stops in a kind-9 track
    val colors: IntArray?, val positions: FloatArray?, // or static stops, already merged
)

internal class Use(
    val stroke: Boolean, val evenOdd: Boolean, val paint: Int, val colorTrack: Int, val gradient: Gradient?,
    val opacity: Prop, val width: Prop, val cap: Int, val join: Int, val miter: Float,
    val dashes: FloatArray?, val dashOffset: Float,
) {
    /** For an animated colour: one paint whose colour changes from frame to frame. */
    val colorPaint = if (colorTrack >= 0) AcsPaint(AcsPaint.SOLID, 0, 0f, 0f, 0f, 0f, IntArray(0), FloatArray(0)) else null
}

internal class Track(
    val kind: Int, val dims: Int, val times: FloatArray, val values: FloatArray, val eases: Array<FloatArray?>,
    /** Kind 10: each stretch's handles (out x, out y, in x, in y), which the point moves along. */
    private val handles: FloatArray?,
) {
    private var last = 0
    private val curves = if (handles != null) arrayOfNulls<FloatArray>(times.size) else null

    /** Writes the value at frame [f] into [out]; returns the segment index plus its eased progress. */
    fun evaluate(f: Float, out: FloatArray): Float {
        val n = times.size
        var a: Int
        var p = 0f
        when {
            f <= times[0] -> a = 0
            f >= times[n - 1] -> a = n - 1
            else -> {
                a = if (last < n - 1 && times[last] <= f) last else 0
                while (times[a + 1] <= f) a++
                last = a
                val e = eases[a]
                p = if (e == null || times[a + 1] <= times[a]) 0f else progress(e, (f - times[a]) / (times[a + 1] - times[a]))
                val h = handles
                if (h != null && p != 0f && (h[4 * a] != 0f || h[4 * a + 1] != 0f || h[4 * a + 2] != 0f || h[4 * a + 3] != 0f)) {
                    along(a, p, out)
                    return a + p
                }
            }
        }
        for (j in 0 until dims) {
            val x = values[a * dims + j]
            out[j] = if (a < n - 1 && p != 0f) x + (values[(a + 1) * dims + j] - x) * p else x
        }
        return a + p
    }

    /** The point a fraction [p] of the way along curved stretch [a], by length. */
    private fun along(a: Int, p: Float, out: FloatArray) {
        val len = 2 * (CURVE_SAMPLES + 1)               // the table: the points, then their cumulative lengths
        val cache = curves!!
        val c = cache[a] ?: run {
            val h = handles!!
            val x0 = values[2 * a]; val y0 = values[2 * a + 1]; val x3 = values[2 * a + 2]; val y3 = values[2 * a + 3]
            val x1 = x0 + h[4 * a]; val y1 = y0 + h[4 * a + 1]; val x2 = x3 + h[4 * a + 2]; val y2 = y3 + h[4 * a + 3]
            val table = FloatArray(3 * (CURVE_SAMPLES + 1))
            for (k in 0..CURVE_SAMPLES) {
                val s = k.toFloat() / CURVE_SAMPLES; val u = 1 - s
                val b0 = u * u * u; val b1 = 3 * u * u * s; val b2 = 3 * u * s * s; val b3 = s * s * s
                table[2 * k] = b0 * x0 + b1 * x1 + b2 * x2 + b3 * x3
                table[2 * k + 1] = b0 * y0 + b1 * y1 + b2 * y2 + b3 * y3
                if (k > 0) table[len + k] = table[len + k - 1] + hypot(table[2 * k] - table[2 * k - 2], table[2 * k + 1] - table[2 * k - 1])
            }
            table.also { cache[a] = it }
        }
        val d = p.coerceIn(0f, 1f) * c[len + CURVE_SAMPLES]
        var k = 1
        while (k < CURVE_SAMPLES && c[len + k] < d) k++
        val span = c[len + k] - c[len + k - 1]
        val u = if (span > 0f) (d - c[len + k - 1]) / span else 0f
        out[0] = c[2 * k - 2] + (c[2 * k] - c[2 * k - 2]) * u
        out[1] = c[2 * k - 1] + (c[2 * k + 1] - c[2 * k - 1]) * u
    }
}

// --- paths: traced into a sink as cubic segments -------------------------------------------
internal interface PathSink {
    fun moveTo(x: Float, y: Float)
    fun cubicTo(x1: Float, y1: Float, x2: Float, y2: Float, x: Float, y: Float)
    fun close()
}

private class CanvasSink : PathSink {
    var target: AcsCanvas? = null
    override fun moveTo(x: Float, y: Float) = target!!.moveTo(x, y)
    override fun cubicTo(x1: Float, y1: Float, x2: Float, y2: Float, x: Float, y: Float) = target!!.cubicTo(x1, y1, x2, y2, x, y)
    override fun close() = target!!.close()
}

/** Passes points on through an affine matrix [a, b, c, d, e, f]. */
internal class MatrixSink : PathSink {
    var next: PathSink? = null
    val m = FloatArray(6)
    private fun x(x: Float, y: Float) = m[0] * x + m[2] * y + m[4]
    private fun y(x: Float, y: Float) = m[1] * x + m[3] * y + m[5]
    override fun moveTo(x: Float, y: Float) = next!!.moveTo(x(x, y), y(x, y))
    override fun cubicTo(x1: Float, y1: Float, x2: Float, y2: Float, x: Float, y: Float) =
        next!!.cubicTo(x(x1, y1), y(x1, y1), x(x2, y2), y(x2, y2), x(x, y), y(x, y))
    override fun close() = next!!.close()
}

/** One contour as data: x0, y0, then six numbers per cubic segment. */
internal class Contour(var closed: Boolean = false) {
    var p = FloatArray(32)
    var n = 0
    fun add(x: Float) {
        if (n == p.size) p = p.copyOf(n * 2)
        p[n++] = x
    }
    fun emit(sink: PathSink) {
        sink.moveTo(p[0], p[1])
        var k = 2
        while (k + 5 < n) {
            sink.cubicTo(p[k], p[k + 1], p[k + 2], p[k + 3], p[k + 4], p[k + 5])
            k += 6
        }
        if (closed) sink.close()
    }
}

/** Keeps contours as data, to be trimmed. */
private class Collector : PathSink {
    val contours = ArrayList<Contour>()
    private var cur: Contour? = null
    override fun moveTo(x: Float, y: Float) {
        cur = Contour().also { it.add(x); it.add(y); contours.add(it) }
    }
    override fun cubicTo(x1: Float, y1: Float, x2: Float, y2: Float, x: Float, y: Float) {
        val c = cur!!
        c.add(x1); c.add(y1); c.add(x2); c.add(y2); c.add(x); c.add(y)
    }
    override fun close() {
        cur?.closed = true
    }
}

/** An ellipse as four cubic arcs, clockwise from the top, as lottie draws it. */
private fun ellipse(sink: PathSink, cx: Float, cy: Float, w: Float, h: Float) {
    val rx = w / 2; val ry = h / 2; val kx = rx * KAPPA; val ky = ry * KAPPA
    sink.moveTo(cx, cy - ry)
    sink.cubicTo(cx + kx, cy - ry, cx + rx, cy - ky, cx + rx, cy)
    sink.cubicTo(cx + rx, cy + ky, cx + kx, cy + ry, cx, cy + ry)
    sink.cubicTo(cx - kx, cy + ry, cx - rx, cy + ky, cx - rx, cy)
    sink.cubicTo(cx - rx, cy - ky, cx - kx, cy - ry, cx, cy - ry)
    sink.close()
}

/** w = p * l, for affine matrices [a, b, c, d, e, f]. */
private fun multiply(p: FloatArray, l: FloatArray, w: FloatArray) {
    w[0] = p[0] * l[0] + p[2] * l[1]
    w[1] = p[1] * l[0] + p[3] * l[1]
    w[2] = p[0] * l[2] + p[2] * l[3]
    w[3] = p[1] * l[2] + p[3] * l[3]
    w[4] = p[0] * l[4] + p[2] * l[5] + p[4]
    w[5] = p[1] * l[4] + p[3] * l[5] + p[5]
}

// --- trim paths, cut as lottie cuts them ----------------------------------------------------
private class Segment(val contour: Int, val q: FloatArray, val table: FloatArray, val at: Float) {
    val len get() = table[SAMPLES]
}

/** The cumulative lengths of a cubic at SAMPLES + 1 evenly spaced parameters. */
private fun lengths(q: FloatArray): FloatArray {
    val out = FloatArray(SAMPLES + 1)
    var px = q[0]; var py = q[1]
    for (k in 1..SAMPLES) {
        val t = k.toFloat() / SAMPLES; val u = 1 - t
        val a = u * u * u; val b = 3 * u * u * t; val c = 3 * u * t * t; val d = t * t * t
        val x = a * q[0] + b * q[2] + c * q[4] + d * q[6]
        val y = a * q[1] + b * q[3] + c * q[5] + d * q[7]
        out[k] = out[k - 1] + hypot(x - px, y - py)
        px = x; py = y
    }
    return out
}

/** The parameter at a length along a segment, from its length table. */
private fun paramAt(table: FloatArray, d: Float): Float {
    if (d <= 0f) return 0f
    if (d >= table[SAMPLES]) return 1f
    var k = 1
    while (table[k] < d) k++
    return (k - 1 + (d - table[k - 1]) / (table[k] - table[k - 1])) / SAMPLES
}

/** The part of a cubic [x0, y0, x1, y1, x2, y2, x3, y3] after parameter t. */
private fun after(q: FloatArray, t: Float): FloatArray {
    fun l(u: Float, v: Float) = u + (v - u) * t
    val abx = l(q[0], q[2]); val aby = l(q[1], q[3]); val bcx = l(q[2], q[4]); val bcy = l(q[3], q[5])
    val cdx = l(q[4], q[6]); val cdy = l(q[5], q[7])
    val abcx = l(abx, bcx); val abcy = l(aby, bcy); val bcdx = l(bcx, cdx); val bcdy = l(bcy, cdy)
    return floatArrayOf(l(abcx, bcdx), l(abcy, bcdy), bcdx, bcdy, cdx, cdy, q[6], q[7])
}

/** The part of a cubic between parameters t0 and t1. */
private fun between(q0: FloatArray, t0: Float, t1: Float): FloatArray {
    val q = if (t0 > 0f) after(q0, t0) else q0
    val t = if (t0 >= 1f) 1f else (t1 - t0) / (1 - t0)
    if (t >= 1f) return q
    val r = after(floatArrayOf(q[6], q[7], q[4], q[5], q[2], q[3], q[0], q[1]), 1 - t)   // reversed: the part before t
    return floatArrayOf(r[6], r[7], r[4], r[5], r[2], r[3], r[0], r[1])
}

/** Trims a run of contours to start..end percent, turned by offset degrees, as lottie-web does. */
private fun trim(contours: List<Contour>, start: Float, end: Float, offset: Float): List<Contour> {
    var o = (offset % 360.0) / 360.0
    if (o < 0) o += 1.0
    var s = start.toDouble().coerceIn(0.0, 100.0) / 100 + o
    var e = end.toDouble().coerceIn(0.0, 100.0) / 100 + o
    if (s > e) s = e.also { e = s }
    s = Math.round(s * 10000) * 0.0001
    e = Math.round(e * 10000) * 0.0001
    if (s == e) return emptyList()
    if ((s == 0.0 && e == 1.0) || (s == 1.0 && e == 0.0)) return contours
    val segs = ArrayList<Segment>()
    var total = 0f
    contours.forEachIndexed { ci, c ->
        var k = 2
        while (k + 5 < c.n) {
            val q = c.p.copyOfRange(k - 2, k + 6)
            val table = lengths(q)
            segs.add(Segment(ci, q, table, total))
            total += table[SAMPLES]
            k += 6
        }
    }
    fun cut(a: Float, b: Float): MutableList<Contour> {
        val out = ArrayList<Contour>()
        val whole = ArrayList<Boolean>()
        val from = ArrayList<Int>()
        var cur: Contour? = null
        for (g in segs) {
            if (g.at + g.len < a || g.at > b) {
                cur = null
                continue
            }
            val all = a <= g.at && b >= g.at + g.len
            val q = if (all) g.q else between(g.q, paramAt(g.table, a - g.at), paramAt(g.table, b - g.at))
            if (cur == null || from.last() != g.contour) {
                cur = Contour().also { it.add(q[0]); it.add(q[1]) }
                out.add(cur); whole.add(true); from.add(g.contour)
            }
            for (j in 2 until 8) cur.add(q[j])
            if (!all) whole[whole.size - 1] = false
        }
        out.forEachIndexed { n, c ->                     // a closed contour that survives whole stays closed
            val src = contours[from[n]]
            if (whole[n] && src.closed && c.n == src.n) c.closed = true
        }
        return out
    }
    val sf = s.toFloat(); val ef = e.toFloat()
    if (e <= 1.0) return cut(sf * total, ef * total)
    if (s >= 1.0) return cut((sf - 1) * total, (ef - 1) * total)
    val a = cut(sf * total, total)
    val b = cut(0f, (ef - 1) * total)
    if (a.isNotEmpty() && b.isNotEmpty() && contours.last().closed) {
        // across the start of a closed path the two pieces are one stroke
        val tail = a.last()
        val head = b.removeAt(0)
        tail.closed = false
        val x = tail.p[tail.n - 2]; val y = tail.p[tail.n - 1]
        if (x != head.p[0] || y != head.p[1]) {
            tail.add(x); tail.add(y); tail.add(head.p[0]); tail.add(head.p[1]); tail.add(head.p[0]); tail.add(head.p[1])
        }
        for (k in 2 until head.n) tail.add(head.p[k])
    }
    return a + b
}

// --- reading -------------------------------------------------------------------------------
private const val COORD = 16f
private const val KAPPA = 0.5519f
private const val SAMPLES = 24
private const val CURVE_SAMPLES = 64
private const val GRADIENT = 9
private const val MOTION = 10
private val KIND_DIMS = intArrayOf(0, 2, 2, 1, 1, 1, 1, 3, 1, 0, 2)
private val KIND_SCALE = floatArrayOf(1f, 16f, 10f, 10f, 10f, 1000f, 1f, 1f, 16f, 255f, 16f)
private val PRESETS = mapOf(
    0 to floatArrayOf(0f, 0f, 1f, 1f), 2 to floatArrayOf(0.42f, 0f, 0.58f, 1f),
    3 to floatArrayOf(0.18f, 0.7f, 0.35f, 1f), 4 to floatArrayOf(0.65f, 0f, 0.85f, 0.5f),
    5 to floatArrayOf(0.3f, 0.3f, 0.25f, 1f), 6 to floatArrayOf(0.2f, 0.6f, 0.4f, 1f),
    7 to floatArrayOf(0.6f, 0f, 0.8f, 0.4f), 8 to floatArrayOf(0.37f, 0f, 0.63f, 1f),
)

internal class Reader(private val d: ByteArray) {
    var i = 0
    fun u8(): Int {
        if (i >= d.size) throw AcsFormatException("unexpected end of data")
        return d[i++].toInt() and 0xFF
    }
    fun uv(): Int {
        var v = 0
        var shift = 0
        while (true) {
            val b = u8()
            v = v or ((b and 0x7F) shl shift)
            if (b and 0x80 == 0) return v
            shift += 7
        }
    }
    fun sv(): Int {
        val v = uv()
        return (v ushr 1) xor -(v and 1)
    }
}

private fun inflate(data: ByteArray): ByteArray {
    val inflater = Inflater(true)
    inflater.setInput(data + 0)                     // raw deflate wants a spare byte at the end
    val out = ByteArrayOutputStream(data.size * 4)
    val buf = ByteArray(8192)
    try {
        while (!inflater.finished()) {
            val n = inflater.inflate(buf)
            if (n == 0 && (inflater.needsInput() || inflater.needsDictionary())) break
            out.write(buf, 0, n)
        }
    } finally {
        inflater.end()
    }
    return out.toByteArray()
}

private fun fnv1a(data: ByteArray): Int {
    var h = 0x811C9DC5.toInt()
    for (b in data) h = (h xor (b.toInt() and 0xFF)) * 0x01000193
    return h
}

private fun byte(v: Float): Int = (v + 0.5f).toInt().coerceIn(0, 255)

private fun argb(a: Float, r: Int, g: Int, b: Int): Int =
    ((a * 255f + 0.5f).toInt().coerceIn(0, 255) shl 24) or (r shl 16) or (g shl 8) or b

/** Colour stops [pos, r, g, b] and opacity stops [pos, alpha], interpolated separately, merged into ARGB stops. */
private fun mergeStops(stops: List<FloatArray>, alphas: List<FloatArray>): Pair<IntArray, FloatArray> {
    if (stops.isEmpty()) return IntArray(0) to FloatArray(0)
    val positions = (stops.map { it[0] } + alphas.map { it[0] }).distinct().sorted()
    val colors = IntArray(positions.size) { k ->
        val c = lookup(stops, positions[k])
        val a = if (alphas.isEmpty()) 1f else lookup(alphas, positions[k])[0]
        argb(a, byte(c[0]), byte(c[1]), byte(c[2]))
    }
    return colors to FloatArray(positions.size) { positions[it].coerceIn(0f, 1f) }
}

private fun readStops(r: Reader): Pair<IntArray, FloatArray> {
    val stops = List(r.u8()) { floatArrayOf(r.u8() / 255f, r.u8().toFloat(), r.u8().toFloat(), r.u8().toFloat()) }
    val alphas = List(r.u8()) { floatArrayOf(r.u8() / 255f, r.u8() / 255f) }
    return mergeStops(stops, alphas)
}

private fun readPaints(r: Reader): List<AcsPaint> = List(r.uv()) {
    when (val type = r.u8()) {
        AcsPaint.SOLID -> AcsPaint(type, argb(1f, r.u8(), r.u8(), r.u8()), 0f, 0f, 0f, 0f, IntArray(0), FloatArray(0))
        AcsPaint.LINEAR, AcsPaint.RADIAL -> {
            val x0 = r.sv() / COORD; val y0 = r.sv() / COORD; val x1 = r.sv() / COORD; val y1 = r.sv() / COORD
            val (colors, positions) = readStops(r)
            AcsPaint(type, 0, x0, y0, x1, y1, colors, positions)
        }
        else -> throw AcsFormatException("unknown paint type $type")
    }
}

private fun lookup(list: List<FloatArray>, x: Float): FloatArray {
    if (x <= list[0][0]) return list[0].copyOfRange(1, list[0].size)
    for (k in 1 until list.size) {
        if (x <= list[k][0]) {
            val a = list[k - 1]; val b = list[k]
            val u = if (b[0] == a[0]) 0f else (x - a[0]) / (b[0] - a[0])
            return FloatArray(a.size - 1) { j -> a[j + 1] + (b[j + 1] - a[j + 1]) * u }
        }
    }
    return list.last().copyOfRange(1, list.last().size)
}

private fun readPaths(r: Reader): List<AcsPathData> = List(r.uv()) {
    val closed = r.u8() == 1
    val n = r.uv()
    val v = FloatArray(2 * n); val i = FloatArray(2 * n); val o = FloatArray(2 * n)
    var x = 0; var y = 0
    for (k in 0 until n) {
        x += r.sv(); y += r.sv()
        v[2 * k] = x / COORD; v[2 * k + 1] = y / COORD
    }
    for (k in 0 until n) {
        i[2 * k] = r.sv() / COORD; i[2 * k + 1] = r.sv() / COORD
        o[2 * k] = r.sv() / COORD; o[2 * k + 1] = r.sv() / COORD
    }
    AcsPathData(closed, v, i, o)
}

private fun readTrack(r: Reader): Track {
    val kind = r.u8()
    if (kind !in 1..10) throw AcsFormatException("unknown track kind $kind")
    val dims = if (kind == GRADIENT) r.u8() else KIND_DIMS[kind]
    val scale = KIND_SCALE[kind]
    val n = r.uv()
    val times = FloatArray(n); val values = FloatArray(n * dims); val eases = arrayOfNulls<FloatArray>(n)
    val handles = if (kind == MOTION) FloatArray(4 * n) else null
    val raw = IntArray(dims)
    var t = 0
    for (k in 0 until n) {
        if (k > 0) {
            val id = r.u8()
            eases[k - 1] = when (id) {
                1 -> null
                255 -> floatArrayOf(r.u8() / 255f, r.sv() / 200f, r.u8() / 255f, r.sv() / 200f)
                else -> PRESETS[id] ?: throw AcsFormatException("unknown ease $id")
            }
            t += r.uv()
        } else {
            t = r.uv()
        }
        times[k] = t.toFloat()
        for (j in 0 until dims) {
            raw[j] = if (kind == 6) r.uv() else (if (k > 0) raw[j] else 0) + r.sv()
            values[k * dims + j] = if (kind == 6) raw[j].toFloat() else raw[j] / scale
        }
        if (handles != null && k > 0) for (j in 0 until 4) handles[4 * (k - 1) + j] = r.sv() / COORD
    }
    return Track(kind, dims, times, values, eases, handles)
}

private fun readProp(r: Reader, present: Int, animated: Int, bit: Int, dims: Int, scale: Float, rest: FloatArray): Prop = when {
    present and bit == 0 -> Prop(rest, 0, dims)
    animated and bit != 0 -> Prop(null, r.uv(), dims)
    else -> Prop(FloatArray(dims) { r.sv() / scale }, 0, dims)
}

private fun readGeom(r: Reader): Geom = when (val g = r.u8()) {
    0 -> Geom.Path(r.uv(), r.sv() / COORD, r.sv() / COORD)
    1 -> Geom.Ellipse(r.sv() / COORD, r.sv() / COORD, r.sv() / COORD, r.sv() / COORD)
    2 -> Geom.Blend(r.uv(), r.uv(), r.sv() / COORD, r.sv() / COORD, r.uv())
    3 -> Geom.Keyed(r.uv(), r.sv() / COORD, r.sv() / COORD)
    4 -> {
        val present = r.u8(); val animated = r.u8()
        val anchor = readProp(r, present, animated, 1, 2, COORD, floatArrayOf(0f, 0f))
        val position = readProp(r, present, animated, 2, 2, COORD, floatArrayOf(0f, 0f))
        val scale = readProp(r, present, animated, 4, 2, 10f, floatArrayOf(100f, 100f))
        val rotation = readProp(r, present, animated, 8, 1, 10f, floatArrayOf(0f))
        Geom.Transform(anchor, position, scale, rotation, List(r.uv()) { readGeom(r) })
    }
    5 -> {
        val mode = r.u8()
        val present = r.u8(); val animated = r.u8()
        val start = readProp(r, present, animated, 1, 1, 10f, floatArrayOf(0f))
        val end = readProp(r, present, animated, 2, 1, 10f, floatArrayOf(100f))
        val offset = readProp(r, present, animated, 4, 1, 10f, floatArrayOf(0f))
        Geom.Trim(mode, start, end, offset, List(r.uv()) { readGeom(r) })
    }
    else -> throw AcsFormatException("unknown geometry $g")
}

private fun readPoint(r: Reader, animated: Boolean): Prop =
    if (animated) Prop(null, r.uv(), 2) else Prop(floatArrayOf(r.sv() / COORD, r.sv() / COORD), 0, 2)

private fun readNode(r: Reader): Node {
    val tag = r.u8()
    if (tag == 1) {
        val present = r.u8(); val animated = r.u8()
        val anchor = readProp(r, present, animated, 1, 2, COORD, floatArrayOf(0f, 0f))
        val position = readProp(r, present, animated, 2, 2, COORD, floatArrayOf(0f, 0f))
        val scale = readProp(r, present, animated, 4, 2, 10f, floatArrayOf(100f, 100f))
        val rotation = readProp(r, present, animated, 8, 1, 10f, floatArrayOf(0f))
        val opacity = readProp(r, present, animated, 16, 1, 10f, floatArrayOf(100f))
        val clip = if (present and 32 != 0) FloatArray(4) { r.sv() / COORD } else null
        val children = List(r.uv()) { readNode(r) }
        return Node.Group(anchor, position, scale, rotation, opacity, clip, children)
    }
    if (tag != 2) throw AcsFormatException("unknown node $tag")
    val geoms = List(r.uv()) { readGeom(r) }
    val uses = List(r.uv()) {
        val f = r.u8()
        val stroke = f and 1 != 0
        var paint = -1
        var colorTrack = -1
        var gradient: Gradient? = null
        when {
            f and 8 != 0 -> colorTrack = r.uv()
            f and 32 != 0 -> {
                val type = r.u8(); val a = r.u8()
                val start = readPoint(r, a and 1 != 0)
                val end = readPoint(r, a and 2 != 0)
                gradient = if (a and 4 != 0) {
                    Gradient(type, start, end, r.u8(), r.uv(), null, null)
                } else {
                    val (colors, positions) = readStops(r)
                    Gradient(type, start, end, 0, -1, colors, positions)
                }
            }
            else -> paint = r.uv()
        }
        val opacity = if (f and 2 != 0) Prop(null, r.uv(), 1) else Prop(floatArrayOf(r.uv() / 10f), 0, 1)
        var width = Prop(floatArrayOf(0f), 0, 1)
        var cap = 0; var join = 0; var miter = 4f
        var dashes: FloatArray? = null; var dashOffset = 0f
        if (stroke) {
            width = if (f and 16 != 0) Prop(null, r.uv(), 1) else Prop(floatArrayOf(r.uv() / COORD), 0, 1)
            val cj = r.u8()
            cap = cj and 15; join = cj shr 4
            if (join == AcsPaint.JOIN_MITER) miter = r.uv() / 10f
            if (f and 64 != 0) {
                dashes = FloatArray(r.uv()) { r.uv() / COORD }
                dashOffset = r.sv() / COORD
            }
        }
        Use(stroke, f and 4 != 0, paint, colorTrack, gradient, opacity, width, cap, join, miter, dashes, dashOffset)
    }
    return Node.Shape(geoms, uses)
}

// --- easing: a cubic bezier from (0, 0) to (1, 1) -----------------------------------------
private fun bez(a: Float, b: Float, s: Float) = 3 * (1 - s) * (1 - s) * s * a + 3 * (1 - s) * s * s * b + s * s * s

private fun progress(h: FloatArray, u: Float): Float {
    if (h[0] == h[1] && h[2] == h[3]) return u
    var lo = 0f
    var hi = 1f
    repeat(24) {
        val m = (lo + hi) / 2
        if (bez(h[0], h[2], m) < u) lo = m else hi = m
    }
    return bez(h[1], h[3], (lo + hi) / 2)
}
