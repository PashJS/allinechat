package com.alline.liquidglass

import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.TargetBasedAnimation
import androidx.compose.animation.core.VectorConverter
import androidx.compose.ui.geometry.Offset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.sqrt

class GlassMathTest {
    @Test
    fun boxDistanceIsExactOnTheSides() {
        // 100 x 40 capsule: sides are flat, so distance is plain
        assertEquals(-20f, GlassMath.box(0f, 0f, 50f, 20f, 20f, 1f), 1e-3f)
        assertEquals(0f, GlassMath.box(0f, 20f, 50f, 20f, 20f, 1f), 1e-3f)
        assertEquals(5f, GlassMath.box(0f, -25f, 50f, 20f, 20f, 1f), 1e-3f)
    }

    @Test
    fun capsuleEndsStayCircularEvenWhenContinuous() {
        // A capsule can't take a longer continuous corner, so its ends must be semicircles.
        for (deg in 0..90 step 15) {
            val a = Math.toRadians(deg.toDouble())
            val x = 30f + 20f * kotlin.math.cos(a).toFloat()
            val y = 20f * kotlin.math.sin(a).toFloat()
            assertEquals(0f, GlassMath.box(x, y, 50f, 20f, 20f, 1f), 0.01f)
        }
        // and a circle is a circle
        assertEquals(0f, GlassMath.box(22f / sqrt(2f), 22f / sqrt(2f), 22f, 22f, 22f, 1f), 0.01f)
    }

    @Test
    fun continuousCornersAreSmootherThanCircular() {
        // Continuous corner starts further along the side (1.528 r) ...
        val (extent, e) = GlassMath.corner(100f, 60f, 20f, 1f)
        assertEquals(20f * GlassMath.CONTINUOUS_EXTENT, extent, 1e-3f)
        assertEquals(GlassMath.CONTINUOUS_EXPONENT, e, 1e-3f)
        // ... and cuts the corner by about as much as a circle of radius r does.
        val diag = 1f / sqrt(2f)
        val circle = 20f * (1f - diag)
        val px = 100f - circle * 1f + 0.0f
        val cornerDistance = GlassMath.box(px - 0f, 60f - circle, 100f, 60f, 20f, 1f)
        assertTrue("continuous corner cut $cornerDistance", abs(cornerDistance) < 1.5f)
    }

    @Test
    fun outlineLiesOnTheZeroContour() {
        val pts = GlassMath.outline(10f, 20f, 210f, 120f, 30f, 1f, 12)
        var i = 0
        while (i < pts.size) {
            val d = GlassMath.box(pts[i] - 110f, pts[i + 1] - 70f, 100f, 50f, 30f, 1f)
            assertEquals("point ${i / 2}", 0f, d, 0.05f)
            i += 2
        }
    }

    @Test
    fun smoothUnionMeltsOnlyWhenClose() {
        val k = 20f
        // far apart: plain minimum
        assertEquals(5f, GlassMath.smoothUnion(5f, 40f, k).first, 1e-4f)
        // equal distances: dips by k / 4, so a gap under k / 2 closes
        assertEquals(4f - k / 4f, GlassMath.smoothUnion(4f, 4f, k).first, 1e-4f)
        assertTrue(GlassMath.smoothUnion(9f, 9f, k).first > 0f)
        assertTrue(GlassMath.smoothUnion(4f, 4f, k).first < 0f)
        // blend weight follows the nearer shape
        assertEquals(1f, GlassMath.smoothUnion(40f, 5f, k).second, 1e-4f)
        assertEquals(0.5f, GlassMath.smoothUnion(7f, 7f, k).second, 1e-4f)
    }

    @Test
    fun buttonsRestingInTheirBarAreHidden() {
        // bar 192 x 48 and a 48 dp button at its left end, as (cx, cy, hx, hy, radius, smoothing)
        val bar = floatArrayOf(96f, 24f, 96f, 24f, 24f, 1f)
        val atRest = floatArrayOf(24f, 24f, 24f, 24f, 24f, 1f)
        val pressed = floatArrayOf(24f, 24f, 26.9f, 26.9f, 26.9f, 1f)
        val middle = floatArrayOf(72f, 24f, 24f, 24f, 24f, 1f)
        assertTrue(GlassMath.contains(bar, atRest))
        assertTrue(GlassMath.contains(bar, middle))
        assertTrue(!GlassMath.contains(bar, pressed))
        assertTrue(!GlassMath.contains(atRest, bar))
    }

    @Test
    fun bendIsZeroInsideAndFullAtTheEdge() {
        assertEquals(1f, GlassMath.bend(0f, 16f), 1e-4f)
        assertEquals(0f, GlassMath.bend(16f, 16f), 1e-4f)
        assertEquals(0f, GlassMath.bend(40f, 16f), 1e-4f)
        // gentle near the flat part, steep at the rim, like a quarter-round edge
        assertTrue(GlassMath.bend(12f, 16f) < 0.04f)
        assertTrue(GlassMath.bend(2f, 16f) > 0.5f)
    }

    @Test
    fun rubberBandResistsMoreTheFurtherYouPull() {
        val a = GlassMath.rubberBand(50f, 300f)
        val b = GlassMath.rubberBand(100f, 300f)
        assertTrue(a in 20f..50f)
        assertTrue(b - a < a)
        assertTrue(GlassMath.rubberBand(1e6f, 300f) < 300f)
        assertEquals(-a, GlassMath.rubberBand(-50f, 300f), 1e-4f)
    }

    @Test
    fun springStiffnessMatchesIosResponse() {
        // SwiftUI's default spring: response 0.5 s
        assertEquals(157.91f, GlassMath.stiffness(0.5f), 0.01f)
    }

    @Test
    fun perceivedLuminanceSpansBlackToWhite() {
        assertEquals(0f, perceivedLuminance(0xFF000000.toInt()), 1e-4f)
        assertEquals(1f, perceivedLuminance(0xFFFFFFFF.toInt()), 1e-3f)
        // mid grey 0x77 is about L* 50
        assertEquals(0.5f, perceivedLuminance(0xFF777777.toInt()), 0.02f)
    }

    @Test
    fun squashStretchesWhileRushingAndNarrowsSwingingBack() {
        assertEquals(1.5f, GlassMath.squashX(1.5f, 0f), 1e-6f)
        assertEquals(1.5f, GlassMath.squashY(1.5f, 0f), 1e-6f)
        // rushing on: wider and a little flatter
        assertTrue(GlassMath.squashX(1f, 1f) > 1f)
        assertTrue(GlassMath.squashY(1f, 1f) < 1f)
        // swinging back: narrower and a little taller
        assertTrue(GlassMath.squashX(1f, -1f) < 1f)
        assertTrue(GlassMath.squashY(1f, -1f) > 1f)
        // never more than 0.12 wider or narrower, 0.08 flatter or taller
        assertEquals(1f / 0.88f, GlassMath.squashX(1f, 100f), 1e-5f)
        assertEquals(1f / 1.12f, GlassMath.squashX(1f, -100f), 1e-5f)
        assertEquals(0.92f, GlassMath.squashY(1f, 1000f), 1e-5f)
        // a little gentler than Kyant's damped drag (scaleX /= 1 - clamp(v / 10 * 0.75))
        assertEquals(1f / (1f - 2f * 0.06f), GlassMath.squashX(1f, 2f), 1e-5f)
        // the held tab indicator (78/56) never grows past 1.6 tabs, however fast it slides
        assertTrue(GlassMath.squashX(78f / 56f, 1000f) <= 1.6f)
    }

    @Test
    fun switchTicksOnlyWhenTheKnobCrossesTheMiddle() {
        assertTrue(GlassMath.crossed(0.4f, 0.6f))
        assertTrue(GlassMath.crossed(0.6f, 0.4f))
        assertTrue(GlassMath.crossed(0f, 1f))
        assertTrue(!GlassMath.crossed(0.1f, 0.4f))
        assertTrue(!GlassMath.crossed(0.5f, 0.9f))
        assertTrue(!GlassMath.crossed(0.7f, 0.7f))
    }

    @Test
    fun wobbleSpeedOvershootsWhileTheValueDoesNot() {
        fun extremes(spec: FiniteAnimationSpec<Float>): Pair<Float, Float> {
            val a = TargetBasedAnimation(spec, Float.VectorConverter, 1f, 0f)
            var lo = 1f
            var hi = -1f
            var t = 0L
            while (t < a.durationNanos) {
                val v = a.getValueFromNanos(t)
                lo = minOf(lo, v)
                if (v < 0f) hi = maxOf(hi, v)
                t += 4_000_000L
            }
            return lo to a.getValueFromNanos(a.durationNanos)
        }
        // the speed swings well past zero (the squash flips) and then settles
        val (speedLow, speedEnd) = extremes(GlassWobble.SPEED)
        assertTrue(speedLow < -0.1f)
        assertEquals(0f, speedEnd, 0.02f)
        // the position itself never overshoots its target
        val (valueLow, _) = extremes(GlassWobble.VALUE)
        assertTrue(valueLow >= -0.001f)
    }

    @Test
    fun draggedGlassResistsButNeverStopsAndKeepsItsShape() {
        val w = 300f
        val h = 144f
        val grow = 12f // 4 dp at 3x
        // at rest it is just the press scale
        assertEquals(1.12f, GlassMath.draggedScaleX(1.12f, 0f, 0f, w, h, grow), 1e-6f)
        assertEquals(0f, GlassMath.dragLean(0f, w, h), 1e-6f)
        // it leans a twentieth of the drag at first, then ever less, never past its thickness
        assertEquals(1f, GlassMath.dragLean(20f, w, h), 0.01f)
        assertTrue(GlassMath.dragLean(5000f, w, h) < h)
        assertTrue(GlassMath.dragLean(2000f, w, h) - GlassMath.dragLean(1000f, w, h) < GlassMath.dragLean(1000f, w, h))
        assertEquals(-GlassMath.dragLean(300f, w, h), GlassMath.dragLean(-300f, w, h), 1e-5f)
        // it grows along the drag without a ceiling: 4 dp for a drag as long as it is that way...
        var last = 1f
        var step = Float.MAX_VALUE
        for (drag in listOf(300f, 600f, 900f, 1200f, 1500f)) {
            val x = GlassMath.draggedScaleX(1f, drag, 0f, w, h, grow)
            assertTrue(x > last)
            // ...and every further length stretches it less than the one before
            assertTrue(x - last < step)
            step = x - last
            last = x
        }
        assertEquals(1f + grow / w, GlassMath.draggedScaleX(1f, w, 0f, w, h, grow), 1e-5f)
        // and keeps its shape: a sideways drag leaves the height alone, nothing gets thinner
        assertEquals(1f, GlassMath.draggedScaleY(1f, 500f, 0f, w, h, grow), 1e-6f)
        assertTrue(GlassMath.draggedScaleY(1f, 0f, 500f, w, h, grow) > 1f)
        assertTrue(GlassMath.draggedScaleX(1f, 0f, 500f, w, h, grow) >= 1f)
    }

    private fun run(spring: GlassSpring, seconds: Float, fps: Float, each: (GlassSpring) -> Unit = {}) {
        var t = 0f
        while (t < seconds) {
            spring.step(1f / fps)
            each(spring)
            t += 1f / fps
        }
    }

    @Test
    fun followSpringArrivesWithoutOvershootAndSettles() {
        val s = GlassSpring(GlassWobble.FOLLOW, 1f, 0f).apply { target = 1f }
        var high = 0f
        run(s, 0.7f, 60f) { high = maxOf(high, it.value) }
        assertTrue(high <= 1.0005f)
        assertTrue(s.settled(0.001f))
    }

    @Test
    fun hopGlidesOverWithOneSmallOvershoot() {
        // a tap sends the indicator gliding: past its tab by 2-6 %, back, and still within 0.9 s
        val s = GlassSpring(GlassWobble.HOP_STIFFNESS, GlassWobble.HOP_DAMPING, 0f).apply { target = 1f }
        var high = 0f
        var undershoots = 0
        var wasOver = false
        var t = 0f
        var settledAt = Float.NaN
        while (t < 2f) {
            s.step(1f / 120f)
            t += 1f / 120f
            high = maxOf(high, s.value)
            if (wasOver && s.value < 0.999f) undershoots++
            wasOver = s.value > 1f
            if (settledAt.isNaN() && s.settled(0.002f)) settledAt = t
        }
        assertTrue("overshoot ${high - 1f}", high - 1f in 0.02f..0.06f)
        assertEquals(0, undershoots)
        assertTrue("settled at $settledAt", settledAt < 0.9f)
    }

    @Test
    fun wobbleSpringSwingsPastOnceAndSettles() {
        // the speed spring let go from full speed: swings clearly past zero (the squash
        // flips) and a little back, no more, then settles within 1.5 s
        val s = GlassSpring(GlassWobble.SPEED_STIFFNESS, GlassWobble.SPEED_DAMPING, 1f).apply { target = 0f }
        var low = 1f
        var swings = 0
        var above = true
        run(s, 1.5f, 60f) {
            low = minOf(low, it.value)
            // a swing that shows: past zero by more than 2 %
            if ((it.value > 0f) != above && abs(it.value) > 0.02f) {
                above = !above
                swings++
            }
        }
        assertTrue(low < -0.1f)
        assertTrue("swings $swings", swings in 1..2)
        assertTrue(s.settled(0.002f))
    }

    @Test
    fun pillsStretchAcrossAsRoundButtonsOfTheirThickness() {
        val w = 480f // a 160 x 48 dp capsule at 3x
        val h = 144f
        val grow = 12f // 4 dp
        for (drag in listOf(150f, 450f, 1200f)) {
            // dragged down, it turns oval exactly as a 48 dp circle does
            val pill = GlassMath.draggedScaleY(1f, 0f, drag, w, h, grow)
            val circle = GlassMath.draggedScaleY(1f, 0f, drag, h, h, grow)
            assertEquals(circle, pill, 1e-5f)
            // and only taller: a downward drag leaves its width alone
            assertEquals(1f, GlassMath.draggedScaleX(1f, 0f, drag, w, h, grow), 1e-6f)
        }
        // 150 dp down: about 17 % taller, a visible oval
        assertEquals(1.17f, GlassMath.draggedScaleY(1f, 0f, 450f, w, h, grow), 0.01f)
        // round buttons are Kyant's, unchanged: 4 dp for a drag of their size, ever less after
        assertEquals(1f + grow / h, GlassMath.draggedScaleY(1f, 0f, h, h, h, grow), 1e-5f)
        assertEquals(1f + grow / h, GlassMath.draggedScaleX(1f, h, 0f, h, h, grow), 1e-5f)
    }

    @Test
    fun pillsAndBarsHardlyWidenAlongTheirLength() {
        val w = 900f // a 300 x 48 dp bar at 3x
        val h = 144f
        val grow = 12f // 4 dp
        // dragged along by its own length it gains 4 dp of its 300, and ever less after:
        // never a stop, but it keeps its shape as a circle does
        var last = 1f
        for (drag in listOf(450f, 900f, 2700f, 9000f)) {
            val x = GlassMath.draggedScaleX(1f, drag, 0f, w, h, grow)
            assertTrue(x > last)
            last = x
        }
        assertEquals(1f + grow / w, GlassMath.draggedScaleX(1f, w, 0f, w, h, grow), 1e-5f)
        assertTrue("wider by ${(last - 1f) * w} px", (last - 1f) * w < 4f * grow)
        // a circle dragged the same way stretches as Kyant's: the same px for its own size
        assertEquals(1f + grow / h, GlassMath.draggedScaleX(1f, h, 0f, h, h, grow), 1e-5f)
    }

    @Test
    fun draggedGlassLeansAndTurnsOvalAboutItsMiddle() {
        val w = 900f
        val h = 144f
        val out = FloatArray(4)
        val k = 1.04f
        GlassMath.dragPose(k, 0f, 450f, w, h, 12f, out)
        // dragged down: taller about its middle, as a button, and moved down, the top too
        assertEquals(GlassMath.draggedScaleY(k, 0f, 450f, w, h, 12f), out[1], 1e-6f)
        assertEquals(k, out[0], 1e-6f)
        assertEquals(GlassMath.dragLean(450f, w, h), out[3], 1e-5f)
        val topMoved = out[3] - h * (out[1] - k) / 2f
        assertTrue("top moved $topMoved", topMoved > 0f)
        // dragged along: it leans after the finger and barely widens
        GlassMath.dragPose(k, 450f, 0f, w, h, 12f, out)
        assertEquals(GlassMath.dragLean(450f, w, h), out[2], 1e-5f)
        assertEquals(k, out[1], 1e-6f)
        assertTrue(out[0] - k < 0.01f)
    }

    @Test
    fun switchAndSliderMoveExactlyAsKyants() {
        // his DampedDragAnimation: value spring(1, 1000), velocity spring(0.5, 300), size
        // spring(0.6 / 0.7, 250); his squash for the slider: scaleX /= 1 - clamp(v / 10 * 0.75)
        val j = GlassJelly.Kyant
        assertEquals(1000f, j.follow, 0f)
        assertEquals(1000f, j.hopStiffness, 0f)
        assertEquals(1f, j.hopDamping, 0f)
        assertEquals(300f, j.speedStiffness, 0f)
        assertEquals(0.5f, j.speedDamping, 0f)
        assertEquals(0.6f, j.widthDamping, 0f)
        assertEquals(0.7f, j.heightDamping, 0f)
        assertTrue(j.signed)
        assertTrue(!j.squashOnHop)
        val v = 2f
        assertEquals(1f / (1f - (v / 10f * 0.75f)), GlassMath.squashX(1f, v, j.gainX, j.clampX), 1e-5f)
        assertEquals(1f - (v / 10f * 0.25f), GlassMath.squashY(1f, v, j.gainY, j.clampY), 1e-5f)
        // going back it narrows, as his (his velocity keeps its sign), at most a fifth
        assertTrue(GlassMath.squashX(1f, -v, j.gainX, j.clampX) < 1f)
        assertEquals(1f / 1.2f, GlassMath.squashX(1f, -100f, j.gainX, j.clampX), 1e-5f)
    }

    @Test
    fun touchLightNeverLeavesTheGlass() {
        val p = GlassPiece().apply {
            left = 0f; top = 0f; right = 480f; bottom = 144f; radius = 72f
        }
        val inset = 144f * 0.3f
        for (finger in listOf(Offset(240f, 72f), Offset(240f, 900f), Offset(-500f, -500f), Offset(2000f, 60f))) {
            for (k in listOf(1f, 1.3f)) {
                p.scaleX = k
                p.scaleY = k
                val g = p.glowPoint(finger, layerScaled = true)
                assertTrue("$finger -> $g", g.x in inset..480f - inset && g.y in inset..144f - inset)
                val f = p.glowPoint(finger, layerScaled = false)
                val hx = (240f - inset) * k
                val hy = (72f - inset) * k
                assertTrue("$finger -> $f", f.x in 240f - hx..240f + hx && f.y in 72f - hy..72f + hy)
            }
        }
        // a finger on the middle of the glass lights exactly there
        p.scaleX = 1f
        p.scaleY = 1f
        assertEquals(Offset(200f, 80f), p.glowPoint(Offset(200f, 80f), layerScaled = true))
    }

    @Test
    fun springMovesTheSameAtAnyFrameRate() {
        // stepped from the frame clock, motion doesn't depend on 60, 90 or 120 Hz
        val a = GlassSpring(300f, 0.5f, 0f).apply { target = 1f }
        val b = GlassSpring(300f, 0.5f, 0f).apply { target = 1f }
        run(a, 0.25f, 60f)
        run(b, 0.25f, 120f)
        assertEquals(a.value, b.value, 0.01f)
        assertEquals(a.velocity, b.velocity, 0.1f)
    }
}
