package com.alline.liquidglass.components

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import com.alline.liquidglass.glassDark
import com.alline.liquidglass.GlassBackdrop
import com.alline.liquidglass.GlassHaptics
import com.alline.liquidglass.GlassJelly
import com.alline.liquidglass.GlassMath
import com.alline.liquidglass.GlassShape
import com.alline.liquidglass.GlassState
import com.alline.liquidglass.GlassStyle
import com.alline.liquidglass.GlassWobble
import com.alline.liquidglass.glass
import com.alline.liquidglass.glassSource
import com.alline.liquidglass.rememberGlassBackdrop
import com.alline.liquidglass.rememberGlassWobble
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Kyant's switch knob at rest: his white surface over glass frosted by 8 dp, with his shadow
 * (4 dp, black 5 %, a sixth of that down) and, at no strength yet, his ambient highlight at
 * two thirds of its width.
 */
private val SwitchKnobRest = GlassStyle(
    blur = 8.dp, bevel = 0.dp, refraction = 0.dp, dispersion = 0f, saturation = 1f, lift = 0f,
    innerShadow = 0.dp, innerShadowAlpha = 0f,
    highlight = 0f, rim = (0.5f / 1.5f).dp, ambientLight = true,
    shadowOffset = (4f / 6f).dp, shadowSoftness = 4.dp, shadowAlpha = 0f,
    lightTint = Color.White, darkTint = Color.White, adaptive = false,
)

/**
 * Kyant's switch knob held: clear, no frost, his lens (10 dp drawn into a 5 dp rim) with
 * chromatic aberration, his ambient highlight and a 4 dp inner shadow. Between the two the
 * knob is part way, as his is at press progress p.
 */
private val SwitchKnobHeld = SwitchKnobRest.copy(
    blur = 0.dp, bevel = 5.dp, refraction = 10.dp, dispersion = 1f,
    innerShadow = 4.dp, innerShadowAlpha = 0.15f, highlight = 1f,
    lightTint = Color.White.copy(alpha = 0f), darkTint = Color.White.copy(alpha = 0f),
)

/** Kyant's slider knob held: his lens 14 dp drawn into a 10 dp rim. */
private val SliderKnobHeld = SwitchKnobHeld.copy(bevel = 10.dp, refraction = 14.dp)

/** Kyant's track colours under the switch and slider. */
@Composable
private fun trackColor(): Color =
    if (glassDark()) Color(0xFF787880).copy(alpha = 0.36f) else Color(0xFF787878).copy(alpha = 0.2f)

/** Moves [knob]: grows into the glass drop as it is held, squashes as it moves, sits [x] px along. */
private fun GlassState.followKnob(w: GlassWobble, x: Float) {
    val p = w.press
    press = p
    morph = p
    scaleX = w.scaleX
    scaleY = w.scaleY
    offset = Offset(x, 0f)
}

/**
 * iOS 26 switch, Kyant's `LiquidToggle` (what `:app` ships) on this engine: a 64 x 28 dp
 * track and a white 40 x 24 dp knob. Held, the knob grows 1.5x into a clear drop of glass
 * that sees the page and the track shrunk round itself (2/3 x 0 at rest, 3/4 held, as his),
 * through his lens. It moves on his damped drag ([GlassJelly.Kyant]), squashing by a fifth
 * of his slider's speed. Drag the knob or tap the switch; dragging it across the middle
 * ticks (the only glass with haptics).
 */
@Composable
fun GlassToggle(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    backdrop: GlassBackdrop,
    modifier: Modifier = Modifier,
    accent: Color = if (glassDark()) Color(0xFF30D158) else Color(0xFF34C759),
    enabled: Boolean = true,
) {
    // Floating and Flat: a plain switch, nothing refracted.
    if (com.alline.liquidglass.GlassMaterial.floating) {
        CasualSwitch(checked, onCheckedChange, modifier, accent, enabled)
        return
    }
    val view = LocalView.current
    val density = LocalDensity.current
    val knob = remember { GlassState() }
    val current by rememberUpdatedState(checked)
    val onChange by rememberUpdatedState(onCheckedChange)
    var dragging by remember { mutableStateOf(false) }
    val local = rememberGlassBackdrop()
    val track = trackColor()
    val travel = with(density) { 20.dp.toPx() }
    val inset = with(density) { 2.dp.toPx() }
    val halfKnob = with(density) { 20.dp.toPx() }
    val wobble = rememberGlassWobble(
        if (checked) 1f else 0f, 0f..1f, pressedScale = 1.5f, sensitivity = 0.2f, jelly = GlassJelly.Kyant,
    ) {
        knob.followKnob(this, travel * value)
    }
    SideEffect { knob.followKnob(wobble, travel * wobble.value) }
    LaunchedEffect(checked) {
        val target = if (checked) 1f else 0f
        if (!dragging && wobble.targetValue != target) wobble.hopTo(target)
    }

    Box(
        modifier
            .size(64.dp, 28.dp)
            .semantics {
                role = Role.Switch
                stateDescription = if (checked) "On" else "Off"
            }
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                awaitEachGesture {
                    val down = awaitFirstDown()
                    dragging = true
                    wobble.press()
                    var moved = 0f
                    var f = wobble.targetValue
                    while (true) {
                        val change = awaitPointerEvent(PointerEventPass.Main).changes.firstOrNull { it.id == down.id } ?: break
                        // the knob follows from the first move, as Kyant's
                        val dx = change.positionChange().x
                        if (dx != 0f) {
                            moved += abs(dx)
                            val next = (f + dx / travel).coerceIn(0f, 1f)
                            // a tick each time the knob passes from off to on or back
                            if (GlassMath.crossed(f, next)) GlassHaptics.toggle(view, next >= 0.5f)
                            f = next
                            wobble.moveTo(f)
                        }
                        change.consume()
                        if (!change.pressed) break
                    }
                    // a drag leaves it where it is nearest; a tap flips it
                    val dragged = moved > viewConfiguration.touchSlop
                    val target = if (dragged) f >= 0.5f else !current
                    wobble.moveTo(if (target) 1f else 0f)
                    wobble.release()
                    dragging = false
                    if (!dragged) GlassHaptics.toggle(view, target)
                    if (target != current) onChange(target)
                }
            },
        contentAlignment = Alignment.CenterStart,
    ) {
        Box(
            Modifier
                .matchParentSize()
                // the knob sees the track shrunk round its own middle, as Kyant's
                .glassSource(local, behind = backdrop) {
                    val p = wobble.press
                    val pivot = Offset(inset + travel * wobble.value + halfKnob, size.height / 2f)
                    scale(lerp(2f / 3f, 0.75f, p), lerp(0f, 0.75f, p), pivot)
                }
                .drawBehind {
                    drawRoundRect(
                        lerp(track, accent, wobble.value.coerceIn(0f, 1f)),
                        cornerRadius = CornerRadius(size.height / 2f),
                    )
                }
        )
        // Laid out at "off"; it moves by its glass state, so moving it lays nothing out.
        Box(
            Modifier
                .offset { IntOffset(inset.roundToInt(), 0) }
                .size(40.dp, 24.dp)
                .then(if (enabled) Modifier else Modifier.alpha(0.4f))
                .glass(local, knob, GlassShape.Capsule, SwitchKnobRest, morphTo = SwitchKnobHeld)
        )
    }
}

/**
 * iOS 26 slider, Kyant's `LiquidSlider` (what `:app` ships) on this engine: a 6 dp track
 * filled to the value and a white 40 x 24 dp knob centred on it, overhanging the ends by a
 * quarter of itself at most. Held, the knob grows 1.5x into a clear drop of glass that sees
 * the page and the track (2/3 x 0 at rest, full size held, as his) through his lens. Drag
 * the knob: it follows the finger on his damped drag ([GlassJelly.Kyant]), squashing with
 * its speed. Tap the track: the knob goes there.
 */
@Composable
fun GlassSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    backdrop: GlassBackdrop,
    modifier: Modifier = Modifier,
    accent: Color = if (glassDark()) Color(0xFF0091FF) else Color(0xFF0088FF),
    steps: Int = 0,
    enabled: Boolean = true,
    onValueChangeFinished: () -> Unit = {},
) {
    // Floating and Flat: a plain slider, nothing refracted.
    if (com.alline.liquidglass.GlassMaterial.floating) {
        CasualSlider(value, onValueChange, modifier, accent, steps, enabled, onValueChangeFinished)
        return
    }
    val density = LocalDensity.current
    val knob = remember { GlassState() }
    var dragging by remember { mutableStateOf(false) }
    val onChange by rememberUpdatedState(onValueChange)
    val onFinished by rememberUpdatedState(onValueChangeFinished)
    val local = rememberGlassBackdrop()
    val track = trackColor()
    val knobW = with(density) { 40.dp.toPx() }
    // the track's width in px; read on animation frames, never observed
    val trackOf = remember { floatArrayOf(1f) }
    // where the knob's left edge sits for a value: centred on it, overhanging a quarter at most
    fun knobLeft(v: Float, trackW: Float) =
        (trackW * v.coerceIn(0f, 1f) - knobW / 2f).coerceIn(-knobW / 4f, max(trackW - knobW * 3f / 4f, -knobW / 4f))
    val wobble = rememberGlassWobble(value.coerceIn(0f, 1f), 0f..1f, pressedScale = 1.5f, jelly = GlassJelly.Kyant) {
        knob.followKnob(this, knobLeft(value, trackOf[0]))
    }
    LaunchedEffect(value) {
        if (!dragging && abs(wobble.targetValue - value) > 0.0005f) wobble.moveTo(value)
    }

    BoxWithConstraints(
        modifier
            .fillMaxWidth()
            .height(36.dp)
            .semantics { stateDescription = "${(value * 100).roundToInt()}%" },
        contentAlignment = Alignment.CenterStart,
    ) {
        val trackW = constraints.maxWidth.toFloat().coerceAtLeast(1f)
        trackOf[0] = trackW
        SideEffect { knob.followKnob(wobble, knobLeft(wobble.value, trackW)) }

        fun snap(v: Float) = if (steps > 0) (v * steps).roundToInt() / steps.toFloat() else v

        Box(
            Modifier
                .matchParentSize()
                // the knob sees the track shrunk round its own middle, as Kyant's
                .glassSource(local, behind = backdrop) {
                    val p = wobble.press
                    val pivot = Offset(knobLeft(wobble.value, trackW) + knobW / 2f, size.height / 2f)
                    scale(lerp(2f / 3f, 1f, p), lerp(0f, 1f, p), pivot)
                }
                .drawBehind {
                    // whole pixels, as Kyant's laid-out track and fill
                    val h = 6.dp.roundToPx().toFloat()
                    val y = ((size.height - h) / 2f).roundToInt().toFloat()
                    val r = CornerRadius(h / 2f)
                    drawRoundRect(track, Offset(0f, y), Size(size.width, h), r)
                    val fill = (size.width * wobble.value.coerceIn(0f, 1f)).roundToInt().toFloat()
                    drawRoundRect(accent, Offset(0f, y), Size(fill, h), r)
                }
                .pointerInput(enabled, steps) {
                    if (!enabled) return@pointerInput
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        val centre = knobLeft(wobble.targetValue, trackW) + knobW / 2f
                        if (abs(down.position.x - centre) <= knobW / 2f) {
                            // the knob: dragged by how far the finger moves, as Kyant's
                            dragging = true
                            wobble.press()
                            var raw = wobble.targetValue
                            var last = snap(raw)
                            while (true) {
                                val change = awaitPointerEvent(PointerEventPass.Main).changes.firstOrNull { it.id == down.id } ?: break
                                val dx = change.positionChange().x
                                if (dx != 0f) {
                                    raw = (raw + dx / trackW).coerceIn(0f, 1f)
                                    val v = snap(raw)
                                    wobble.moveTo(v)
                                    if (v != last) {
                                        last = v
                                        onChange(v)
                                    }
                                }
                                change.consume()
                                if (!change.pressed) break
                            }
                            wobble.release()
                            dragging = false
                            onFinished()
                        } else {
                            // the track: a tap sends the knob there
                            var up: Offset? = null
                            while (true) {
                                val change = awaitPointerEvent(PointerEventPass.Main).changes.firstOrNull { it.id == down.id } ?: break
                                if (!change.pressed) {
                                    up = change.position
                                    change.consume()
                                    break
                                }
                            }
                            val at = up
                            if (at != null && at.x in 0f..size.width.toFloat() && at.y in 0f..size.height.toFloat()) {
                                val v = snap((at.x / trackW).coerceIn(0f, 1f))
                                wobble.hopTo(v)
                                onChange(v)
                                onFinished()
                            }
                        }
                    }
                }
        )
        // Laid out at the start; it moves by its glass state, so moving it lays nothing out.
        Box(
            Modifier
                .size(40.dp, 24.dp)
                .then(if (enabled) Modifier else Modifier.alpha(0.4f))
                .glass(local, knob, GlassShape.Capsule, SwitchKnobRest, morphTo = SliderKnobHeld)
        )
    }
}
