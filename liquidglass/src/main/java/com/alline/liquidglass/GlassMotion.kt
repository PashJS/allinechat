package com.alline.liquidglass

import android.os.Build
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import kotlinx.coroutines.CoroutineScope
import kotlin.math.abs

/**
 * Springs tuned to feel like iOS. SwiftUI describes a spring by its response (seconds per
 * oscillation) and damping fraction; Compose wants stiffness, which is (2π / response)².
 */
object GlassMotion {
    private fun ios(response: Float, damping: Float): FiniteAnimationSpec<Float> =
        spring(dampingRatio = damping, stiffness = GlassMath.stiffness(response))

    /** Finger down: quick, a hint of overshoot. */
    val press = ios(0.22f, 0.62f)

    /** Finger up: settles back with a soft bounce. */
    val release = ios(0.42f, 0.58f)

    /** Shapes changing into each other (button into menu, tab to tab). */
    val morph = ios(0.46f, 0.78f)

    /** Things following a finger. */
    val track = ios(0.16f, 0.86f)

    /** Bouncy settle after a fling or toggle. */
    val bouncy = ios(0.5f, 0.68f)

    /** Calm fades and tint changes. */
    val smooth = ios(0.5f, 1f)

    fun <T> offsetSpring(response: Float = 0.46f, damping: Float = 0.78f) =
        spring<T>(dampingRatio = damping, stiffness = GlassMath.stiffness(response))

    /** With Reduce Motion on, motion jumps and only fades remain. */
    fun reduced(spec: FiniteAnimationSpec<Float>, reduceMotion: Boolean): FiniteAnimationSpec<Float> =
        if (reduceMotion) snap() else spec

    /** How much glass grows when pressed. */
    const val PRESS_SCALE = 1.12f
}

/**
 * How a [GlassWobble] moves: its springs and how its speed squashes the glass.
 *
 * [follow]: stiffness of the critically damped spring the value follows a finger on.
 * [hopStiffness], [hopDamping]: the spring it goes somewhere by itself on (a tap, a let-go).
 * [speedStiffness], [speedDamping]: the spring its speed is chased by; it overshoots, so the
 * squash swings past zero after a flick or a stop. [widthDamping], [heightDamping]: the
 * stiffness-250 springs of its size as it is grabbed and let go. [gainX], [gainY],
 * [clampX], [clampY]: how far a speed of one range per second squashes it, and the most
 * either way (see [GlassMath.squashX]). [signed]: the squash follows the way it moves
 * (wider going forwards, narrower going back) rather than its speed alone. [squashOnHop]:
 * whether going somewhere by itself squashes it too.
 */
@Immutable
class GlassJelly(
    val follow: Float,
    val hopStiffness: Float,
    val hopDamping: Float,
    val speedStiffness: Float,
    val speedDamping: Float,
    val widthDamping: Float,
    val heightDamping: Float,
    val gainX: Float,
    val gainY: Float,
    val clampX: Float,
    val clampY: Float,
    val signed: Boolean,
    val squashOnHop: Boolean,
) {
    companion object {
        /**
         * Kyant's DampedDragAnimation exactly (his switch and slider, what `:app` ships): the
         * value on spring(1, 1000) whether following or sent, its tracked speed on
         * spring(0.5, 300) and only while following, size on spring(0.6 / 0.7, 250), and his
         * squash (scaleX /= 1 - clamp(v * 0.75 / 10, 0.2), scaleY *= 1 - clamp(v * 0.25 / 10,
         * 0.2)), which follows the way it moves.
         */
        val Kyant = GlassJelly(
            follow = 1000f, hopStiffness = 1000f, hopDamping = 1f,
            speedStiffness = 300f, speedDamping = 0.5f, widthDamping = 0.6f, heightDamping = 0.7f,
            gainX = 0.075f, gainY = 0.025f, clampX = 0.2f, clampY = 0.2f,
            signed = true, squashOnHop = false,
        )

        /**
         * The tab bar's: smoother than Kyant's. It follows a finger on stiffness 700, glides by
         * itself on a soft spring (about 0.4 s, damping 0.72) with one small overshoot, as on
         * iOS, and its squash is gentle and capped, so a fast slide doesn't blow it up; the
         * squash swings past once after a stop.
         */
        val Smooth = GlassJelly(
            follow = GlassWobble.FOLLOW, hopStiffness = GlassWobble.HOP_STIFFNESS, hopDamping = GlassWobble.HOP_DAMPING,
            speedStiffness = GlassWobble.SPEED_STIFFNESS, speedDamping = GlassWobble.SPEED_DAMPING,
            widthDamping = 0.55f, heightDamping = 0.65f,
            gainX = 0.06f, gainY = 0.02f, clampX = 0.12f, clampY = 0.08f,
            signed = false, squashOnHop = true,
        )
    }
}

/**
 * A value moved by a finger, with the jelly of iOS 26's glass (Kyant's damped drag, which
 * `:app` uses today, or a smoother version of it; see [GlassJelly]):
 *
 *  - while a finger moves it, the value follows on a stiff, critically damped spring;
 *  - sent somewhere by itself (a tap, or let go between two places) it goes there on its own
 *    spring;
 *  - its speed is chased by a springy one that overshoots, so after a flick or a stop the
 *    squash it drives swings past zero and back: wider while rushing, narrower as it swings
 *    back;
 *  - press and size ease on their own springs with a little bounce, wider slightly faster
 *    than taller, and only let go once the value has nearly arrived.
 *
 * All five springs are stepped together once per display frame from the frame clock, and the
 * speed is the value spring's own, not one estimated from past frames, so the motion is as
 * smooth as the display. [onFrame] runs once per frame to move glass state; reading [value],
 * [press] or the scales inside a draw or layout lambda redraws it every frame; nothing
 * recomposes.
 */
@Stable
class GlassWobble internal constructor(
    scope: CoroutineScope,
    initial: Float,
    private val range: ClosedFloatingPointRange<Float>,
    private val pressedScale: Float,
    private val sensitivity: Float,
    private val jelly: GlassJelly,
    private val reduceMotion: Boolean,
    private val onFrame: GlassWobble.() -> Unit,
) {
    private val pos = GlassSpring(jelly.follow, 1f, initial.coerceIn(range))
    private val speed = GlassSpring(jelly.speedStiffness, jelly.speedDamping)
    private val held = GlassSpring(1000f, 1f)
    private val width = GlassSpring(250f, jelly.widthDamping, 1f)
    private val height = GlassSpring(250f, jelly.heightDamping, 1f)
    private var letGo = false

    /** True while a finger moves the value (or it heads where one left it). */
    private var following = true
    private val span = (range.endInclusive - range.start).let { if (it > 0f) it else 1f }
    private var frames by mutableIntStateOf(0)
    private val loop = GlassFrameLoop(scope) { dt -> step(dt) }

    val value: Float get() = frames.let { pos.value }
    val targetValue: Float get() = pos.target

    /** 0 at rest, 1 held. */
    val press: Float get() = frames.let { held.value }

    /** Speed in ranges per second, scaled by the sensitivity; negative while swinging back. */
    val wobble: Float get() = frames.let { if (reduceMotion) 0f else speed.value * sensitivity }

    /** Size against rest (grown while held), corners staying round. */
    val sizeX: Float get() = frames.let { width.value }
    val sizeY: Float get() = frames.let { height.value }

    /** The glass's layer scale: its size with the squash and stretch of the wobble (ends turn oval). */
    val scaleX: Float get() = GlassMath.squashX(sizeX, wobble, jelly.gainX, jelly.clampX)
    val scaleY: Float get() = GlassMath.squashY(sizeY, wobble, jelly.gainY, jelly.clampY)

    fun press() {
        letGo = false
        held.target = 1f
        width.target = pressedScale
        height.target = pressedScale
        loop.start()
    }

    /** Lets go once the value is nearly where it is heading. */
    fun release() {
        letGo = true
        loop.start()
    }

    /** Follows a finger to [target], feeding the wobble as it goes. */
    fun moveTo(target: Float) {
        following = true
        pos.set(jelly.follow, 1f)
        pos.target = target.coerceIn(range)
        loop.start()
    }

    /** Goes to [target] by itself, grown, and settles there (a tap, a let-go, a new selection). */
    fun hopTo(target: Float) {
        press()
        following = false
        pos.set(jelly.hopStiffness, jelly.hopDamping)
        pos.target = target.coerceIn(range)
        release()
    }

    fun snapTo(target: Float) {
        pos.snapTo(target.coerceIn(range))
        speed.snapTo(0f)
        frames++
        onFrame()
    }

    private fun step(dt: Float): Boolean {
        if (reduceMotion) {
            pos.snapTo(pos.target)
            speed.snapTo(0f)
        } else {
            pos.step(dt)
            // the wobble feeds on the value's own speed (or velocity, with the way it goes)
            speed.target = when {
                !following && !jelly.squashOnHop -> 0f
                jelly.signed -> pos.velocity / span
                else -> abs(pos.velocity) / span
            }
            speed.step(dt)
        }
        if (letGo && abs(pos.value - pos.target) < span * 0.025f) {
            letGo = false
            held.target = 0f
            width.target = 1f
            height.target = 1f
        }
        if (reduceMotion) {
            held.snapTo(held.target)
            width.snapTo(width.target)
            height.snapTo(height.target)
        } else {
            held.step(dt)
            width.step(dt)
            height.step(dt)
        }
        val done = !letGo && pos.settled(span * 0.0005f) && speed.settled(0.002f) &&
            held.settled(0.001f) && width.settled(0.001f) && height.settled(0.001f)
        if (done) {
            pos.snapTo(pos.target)
            speed.snapTo(0f)
            held.snapTo(held.target)
            width.snapTo(width.target)
            height.snapTo(height.target)
        }
        frames++
        onFrame()
        return done
    }

    internal companion object {
        /** Following a finger: stiff and critically damped. */
        const val FOLLOW = 700f

        /** Gliding by itself: about 0.41 s per swing, one small overshoot. */
        const val HOP_STIFFNESS = 230f
        const val HOP_DAMPING = 0.72f

        /** The jelly: the squash's speed swings past zero once and a little back. */
        const val SPEED_STIFFNESS = 260f
        const val SPEED_DAMPING = 0.45f

        // the springs above, as animation specs (for tests and for anything animating alike)
        val VALUE = spring(1f, FOLLOW, 0.0005f)
        val SPEED = spring(SPEED_DAMPING, SPEED_STIFFNESS, 0.01f)
    }
}

/**
 * A [GlassWobble] starting at [initial] in [range], growing to [pressedScale] while held,
 * moving as [jelly] says. [sensitivity] scales how much speed squashes it (Kyant's switch
 * uses a fifth of his slider's).
 */
@Composable
fun rememberGlassWobble(
    initial: Float,
    range: ClosedFloatingPointRange<Float>,
    pressedScale: Float,
    sensitivity: Float = 1f,
    jelly: GlassJelly = GlassJelly.Smooth,
    onFrame: GlassWobble.() -> Unit,
): GlassWobble {
    val scope = rememberCoroutineScope()
    val reduce = LocalGlassAccessibility.current.reduceMotion
    val frame = rememberUpdatedState(onFrame)
    return remember(scope, range, pressedScale, sensitivity, jelly, reduce) {
        GlassWobble(scope, initial, range, pressedScale, sensitivity, jelly, reduce) { frame.value(this) }
    }
}

/** Light taps that match the motion, falling back gracefully on older phones. */
object GlassHaptics {
    fun tick(view: View) = view.performHapticFeedback(
        if (Build.VERSION.SDK_INT >= 34) HapticFeedbackConstants.SEGMENT_TICK else HapticFeedbackConstants.CLOCK_TICK
    )

    fun press(view: View) = view.performHapticFeedback(
        if (Build.VERSION.SDK_INT >= 27) HapticFeedbackConstants.KEYBOARD_PRESS else HapticFeedbackConstants.VIRTUAL_KEY
    )

    fun toggle(view: View, on: Boolean) = view.performHapticFeedback(
        when {
            Build.VERSION.SDK_INT >= 34 -> if (on) HapticFeedbackConstants.TOGGLE_ON else HapticFeedbackConstants.TOGGLE_OFF
            Build.VERSION.SDK_INT >= 30 -> HapticFeedbackConstants.CONFIRM
            else -> HapticFeedbackConstants.VIRTUAL_KEY
        }
    )

    fun edge(view: View) = view.performHapticFeedback(
        if (Build.VERSION.SDK_INT >= 34) HapticFeedbackConstants.SEGMENT_FREQUENT_TICK else HapticFeedbackConstants.CLOCK_TICK
    )
}
