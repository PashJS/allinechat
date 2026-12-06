package com.alline.liquidglass

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope

/**
 * How glass answers a finger, as in Kyant's glass (what `:app` uses) and on iOS: it swells
 * with a little bounce and lights up from inside. Dragged, it leans after the finger and
 * stretches along the drag keeping its shape, as a round button turns oval; a long pill or
 * bar hardly gets wider along its length. There is no point where it stops, but every bit
 * further takes more pull. Let go, it snaps back like jelly. All of it is stepped once per
 * display frame (see [GlassSpring]); nothing recomposes.
 */
@Stable
class GlassPress internal constructor(
    scope: CoroutineScope,
    private val state: GlassState,
    private val reduceMotion: Boolean,
    /** 4 dp in px: how much a drag of the glass's own length grows it, as Kyant's. */
    private val dragGrow: Float,
) {
    // Kyant's press and position springs: damping 0.5, stiffness 300
    private val press = GlassSpring(300f, 0.5f)
    private val glow = GlassSpring(300f, 1f)
    private val scale = GlassSpring(300f, 0.5f, 1f)
    private val pullX = GlassSpring(FOLLOW, 1f)
    private val pullY = GlassSpring(FOLLOW, 1f)
    private val lean = GlassSpring(FOLLOW, 1f)
    private val springs = arrayOf(press, glow, scale, pullX, pullY, lean)
    private val loop = GlassFrameLoop(scope) { dt -> step(dt) }

    /** Size when held. */
    var pressedScale = GlassMotion.PRESS_SCALE

    /** How much the glass answers a dragging finger: 1 normally, 0 for glass dragged around whole. */
    var follow = 1f

    /** Called after each frame of motion, for glass that moves along with this one. */
    var onFrame: (() -> Unit)? = null

    /** Size and press when not held (a focused field sits a little raised). */
    private var restScale = 1f
    private var restPress = 0f
    private var held = false

    private var size = IntSize.Zero
    private var start = Offset.Zero

    fun down(at: Offset, size: IntSize) {
        this.size = size
        held = true
        start = at
        state.glowCenter = at
        press.target = 1f
        glow.target = 1f
        scale.target = pressedScale
        loop.start()
    }

    fun move(at: Offset) {
        state.glowCenter = at
        if (reduceMotion || follow == 0f) return
        pullX.set(FOLLOW, 1f)
        pullY.set(FOLLOW, 1f)
        pullX.target = (at.x - start.x) * follow
        pullY.target = (at.y - start.y) * follow
        loop.start()
    }

    /** Moves the glass sideways by [x] px without changing its shape (a tab bar's lean). */
    fun leanTo(x: Float) {
        if (reduceMotion) return
        lean.set(FOLLOW, 1f)
        lean.target = x
        loop.start()
    }

    fun up() {
        held = false
        press.target = restPress
        glow.target = 0f
        scale.target = restScale
        pullX.set(300f, 0.5f)
        pullY.set(300f, 0.5f)
        pullX.target = 0f
        pullY.target = 0f
        // Kyant's tab bar eases its lean back without a bounce
        lean.set(300f, 1f)
        lean.target = 0f
        loop.start()
    }

    /** Where the glass settles when not held: [scale] its size, [press] how raised it looks. */
    fun rest(scale: Float, press: Float) {
        restScale = scale
        restPress = press
        if (!held) {
            this.scale.target = scale
            this.press.target = press
            loop.start()
        }
    }

    private fun step(dt: Float): Boolean {
        var done = true
        for (s in springs) {
            if (reduceMotion) s.snapTo(s.target) else s.step(dt)
            if (!s.settled(if (s === press || s === glow || s === scale) 0.0005f else 0.05f)) done = false
        }
        if (done) for (s in springs) s.snapTo(s.target)
        apply()
        onFrame?.invoke()
        return done
    }

    private fun apply() {
        state.press = press.value.coerceAtLeast(0f)
        state.glow = glow.value.coerceAtLeast(0f)
        val w = size.width.toFloat().coerceAtLeast(1f)
        val h = size.height.toFloat().coerceAtLeast(1f)
        val dx = pullX.value
        val dy = pullY.value
        val k = scale.value
        if (GlassMaterial.floating) {
            // Floating surfaces never grow or stretch; a tab bar's indicator still
            // slides along with the finger.
            state.scaleX = 1f
            state.scaleY = 1f
            val at = Offset(lean.value, 0f)
            state.offset = at
            state.setContent(1f, at)
            return
        }
        // the drag stretches the whole shape as a layer, so round glass and pills turn oval
        GlassMath.dragPose(k, dx, dy, w, h, dragGrow, pose)
        state.scaleX = pose[0]
        state.scaleY = pose[1]
        val at = Offset(pose[2] + lean.value, pose[3])
        state.offset = at
        // what's on it grows with the press and leans along, but never stretches
        state.setContent(k, at)
    }

    private val pose = FloatArray(4)

    private companion object {
        /** Follows the finger closely: stiff and critically damped. */
        const val FOLLOW = 1000f
    }
}

@Composable
fun rememberGlassPress(state: GlassState): GlassPress {
    val scope = rememberCoroutineScope()
    val reduce = LocalGlassAccessibility.current.reduceMotion
    val grow = with(LocalDensity.current) { 4.dp.toPx() }
    return remember(state, scope, reduce, grow) { GlassPress(scope, state, reduce, grow) }
}

/**
 * Press handling for glass: drives [press] and calls [onClick] when released over the
 * element (with a little slop around it, as iOS allows).
 */
fun Modifier.glassPressable(
    press: GlassPress,
    enabled: Boolean = true,
    onClick: () -> Unit,
): Modifier = if (!enabled) this else composed {
    pointerInput(press, onClick) {
        val slop = 28f * density
        awaitEachGesture {
            val down = awaitFirstDown()
            press.down(down.position, size)
            var inside = true
            var lifted = false
            while (!lifted) {
                val event = awaitPointerEvent(PointerEventPass.Main)
                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                if (change.positionChange() != Offset.Zero) {
                    press.move(change.position)
                    val p = change.position
                    inside = p.x > -slop && p.y > -slop && p.x < size.width + slop && p.y < size.height + slop
                }
                if (!change.pressed) {
                    lifted = true
                    change.consume()
                }
            }
            press.up()
            if (lifted && inside) onClick()
        }
    }
}

/**
 * Lets glass answer a finger without taking it: it grows [grow] wider, lights up under the
 * finger and gives way as it drags, while what's on it (a text field) still gets its taps.
 */
fun Modifier.glassTouchable(press: GlassPress, grow: Dp = 12.dp): Modifier = pointerInput(press, grow) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        press.pressedScale = 1f + grow.toPx() / size.width.coerceAtLeast(1)
        press.down(down.position, size)
        while (true) {
            val change = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id } ?: break
            press.move(change.position)
            if (!change.pressed) break
        }
        press.up()
    }
}
