package com.alline.liquidglass

import android.os.SystemClock
import androidx.compose.runtime.withFrameNanos
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.sqrt

/**
 * A damped spring pulling [value] towards [target], unit mass. Stepped by hand from the frame
 * clock instead of run as an animation, so a moving piece of glass costs one loop per frame
 * however many springs it has, and its exact speed ([velocity]) is known: the wobble is driven
 * by that, not by a speed estimated from past frames, which jitters.
 */
internal class GlassSpring(var stiffness: Float, var damping: Float, initial: Float = 0f) {
    var value = initial
    var velocity = 0f
    var target = initial

    /** Advances [dt] seconds (semi-implicit Euler in 2 ms steps: stable and smooth). */
    fun step(dt: Float) {
        val c = 2f * damping * sqrt(stiffness)
        var left = dt
        while (left > 0f) {
            val h = min(left, STEP)
            velocity += (-stiffness * (value - target) - c * velocity) * h
            value += velocity * h
            left -= h
        }
    }

    fun settled(epsilon: Float): Boolean = abs(value - target) < epsilon && abs(velocity) < epsilon * 10f

    fun snapTo(to: Float) {
        value = to
        target = to
        velocity = 0f
    }

    fun set(stiffness: Float, damping: Float) {
        this.stiffness = stiffness
        this.damping = damping
    }

    private companion object {
        const val STEP = 0.002f
    }
}

/**
 * Runs [frame] once per display frame, with the seconds since the last one, until it returns
 * true (everything settled). Starting it again while it runs does nothing.
 */
internal class GlassFrameLoop(private val scope: CoroutineScope, private val frame: (dt: Float) -> Boolean) {
    private var job: Job? = null

    fun start() {
        GlassActivity.moved()
        if (job?.isActive == true) return
        job = scope.launch {
            var last = -1L
            while (true) {
                val done = withFrameNanos { now ->
                    // the first frame has no previous one: assume one frame of the display's
                    // rate, as last measured (a 1/60 s guess would jump on a 120 Hz screen)
                    val dt = if (last < 0L) frameTime else ((now - last) / 1e9f).coerceIn(0f, 0.05f)
                    if (last >= 0L && dt in 0.004f..0.034f) frameTime = dt
                    last = now
                    GlassActivity.moved()
                    frame(dt)
                }
                if (done) break
            }
        }
    }

    internal companion object {
        /** Seconds per display frame, as last measured by any loop. */
        @Volatile
        var frameTime = 1f / 60f
    }
}

/** How much glass work was done, counted for the frame-by-frame performance harness. */
internal object GlassStats {
    /** Glass bodies recorded again (each one a blur and a lens pass on the GPU). */
    var bodies = 0

    /** Backdrops exported for glass placed on glass, recorded again. */
    var exports = 0

    /** Glass drawn at all. */
    var draws = 0

    /** Glass that only moved over its backdrop and recorded again just what it sees. */
    var follows = 0

    fun reset() {
        follows = 0
        bodies = 0
        exports = 0
        draws = 0
    }
}

/**
 * When glass last moved. Brightness sampling (a PixelCopy of the window) holds off while glass
 * is moving, so it never competes with an animation for the render thread.
 */
internal object GlassActivity {
    @Volatile
    private var lastMoved = 0L

    fun moved() {
        lastMoved = SystemClock.uptimeMillis()
    }

    fun quietFor(millis: Long): Boolean = SystemClock.uptimeMillis() - lastMoved >= millis
}
