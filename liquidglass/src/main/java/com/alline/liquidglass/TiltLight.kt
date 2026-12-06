package com.alline.liquidglass

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.view.Surface
import android.view.WindowManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/** Unit vector towards the light, on screen: x right, y down, z out of the glass. */
@Immutable
data class LightDirection(val x: Float, val y: Float, val z: Float) {
    companion object {
        /**
         * Straight up, 40° above the screen: iOS 27 lights glass from above, so its edge
         * shines along the top and the bottom and stays dark at the sides. (iOS 26 and Kyant
         * lit it from the top left, at -135°.)
         */
        val Default = fromAngles(-90f, 40f)

        fun fromAngles(azimuthDegrees: Float, elevationDegrees: Float): LightDirection {
            val az = Math.toRadians(azimuthDegrees.toDouble())
            val el = Math.toRadians(elevationDegrees.toDouble())
            return LightDirection(
                (cos(az) * cos(el)).toFloat(),
                (sin(az) * cos(el)).toFloat(),
                sin(el).toFloat(),
            )
        }
    }
}

val LocalGlassLight = staticCompositionLocalOf<State<LightDirection>> { mutableStateOf(LightDirection.Default) }

/**
 * Light that moves as the phone tilts, as on iOS: highlights slide round the glass edges.
 *
 * Gravity gives the world's "up" in phone coordinates. The light is the default direction
 * pushed by how far "up" has moved from where it has been for the last second or so, so
 * any tilt slides the highlight, and holding still lets it drift home.
 */
@Composable
fun rememberTiltLight(enabled: Boolean = true, gain: Float = 1.8f): State<LightDirection> {
    val context = LocalContext.current
    val state = remember { mutableStateOf(LightDirection.Default) }
    DisposableEffect(context, enabled, gain) {
        val sensors = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
        val sensor = sensors?.getDefaultSensor(Sensor.TYPE_GRAVITY)
            ?: sensors?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        if (!enabled || sensors == null || sensor == null) {
            state.value = LightDirection.Default
            return@DisposableEffect onDispose { }
        }
        val listener = TiltListener(context, state, gain)
        sensors.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_GAME)
        onDispose { sensors.unregisterListener(listener) }
    }
    return state
}

private class TiltListener(
    private val context: Context,
    private val out: MutableState<LightDirection>,
    private val gain: Float,
) : SensorEventListener {
    private val fast = FloatArray(3)
    private val slow = FloatArray(3)
    private var last = 0L
    private var published = 0L
    private var rotation = Surface.ROTATION_0
    private var rotationRead = 0L

    override fun onSensorChanged(event: SensorEvent) {
        val v = event.values
        val n = sqrt(v[0] * v[0] + v[1] * v[1] + v[2] * v[2])
        if (n < 0.1f) return
        // phone axes (x right, y up, z out) -> screen axes for the current rotation, y down;
        // the rotation is looked up once a second, not on every event
        if (event.timestamp - rotationRead > 1_000_000_000L) {
            rotation = rotation()
            rotationRead = event.timestamp
        }
        val (dx, dy) = when (rotation) {
            Surface.ROTATION_90 -> -v[1] to v[0]
            Surface.ROTATION_180 -> -v[0] to -v[1]
            Surface.ROTATION_270 -> v[1] to -v[0]
            else -> v[0] to v[1]
        }
        val up = floatArrayOf(dx / n, -dy / n, v[2] / n)
        val dt = if (last == 0L) 0f else ((event.timestamp - last) / 1e9f).coerceIn(0f, 0.1f)
        last = event.timestamp
        if (dt == 0f) {
            up.copyInto(fast)
            up.copyInto(slow)
            return
        }
        val a = 1f - exp(-dt / 0.06f)
        val b = 1f - exp(-dt / 1.4f)
        for (i in 0..2) {
            fast[i] += (up[i] - fast[i]) * a
            slow[i] += (up[i] - slow[i]) * b
        }
        val d = LightDirection.Default
        val x = d.x + gain * (fast[0] - slow[0])
        val y = d.y + gain * (fast[1] - slow[1])
        val z = max(d.z + gain * (fast[2] - slow[2]), 0.2f)
        val m = sqrt(x * x + y * y + z * z)
        val next = LightDirection(x / m, y / m, z / m)
        // the highlight only follows the light's angle round the screen: publish that at most
        // 15 times a second, and only when it turned by more than a degree
        val prev = out.value
        if (event.timestamp - published >= 66_000_000L && turn(prev, next) > ONE_DEGREE) {
            out.value = next
            published = event.timestamp
        }
    }

    /** How far the light turned round the screen from [a] to [b], in radians. */
    private fun turn(a: LightDirection, b: LightDirection): Float {
        val d = abs(atan2(b.y, b.x) - atan2(a.y, a.x))
        return if (d > PI.toFloat()) 2f * PI.toFloat() - d else d
    }

    @Suppress("DEPRECATION")
    private fun rotation(): Int =
        (context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager)?.defaultDisplay?.rotation
            ?: Surface.ROTATION_0

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    private companion object {
        const val ONE_DEGREE = (PI / 180.0).toFloat()
    }
}
