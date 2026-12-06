package com.alline.liquidglass.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import com.alline.liquidglass.glassDark
import kotlin.math.roundToInt

// ─────────────────────────────────────────────────────────────────────────────
//  Plain controls for the Floating and Flat materials, where nothing is
//  refracted: an ordinary switch and slider, solid and quiet. GlassToggle and
//  GlassSlider hand over to these, so every switch and slider in the app
//  follows the chosen material without changes at the call sites.
// ─────────────────────────────────────────────────────────────────────────────

/** A plain switch: a rounded track, a white knob that slides across. Tap or drag. */
@Composable
fun CasualSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    accent: Color = if (glassDark()) Color(0xFF30D158) else Color(0xFF34C759),
    enabled: Boolean = true,
) {
    val dark = glassDark()
    val current by rememberUpdatedState(checked)
    val onChange by rememberUpdatedState(onCheckedChange)
    val track by animateColorAsState(
        if (checked) accent else if (dark) Color(0xFF39393D) else Color(0xFFE3E3E8), tween(180), label = "switchTrack"
    )
    val knobX by animateDpAsState(if (checked) 22.dp else 2.dp, spring(dampingRatio = 0.8f, stiffness = 600f), label = "switchKnob")
    Box(
        modifier
            .size(51.dp, 31.dp)
            .alpha(if (enabled) 1f else 0.4f)
            .clip(CircleShape)
            .background(track)
            .semantics {
                role = Role.Switch
                stateDescription = if (checked) "On" else "Off"
            }
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                detectTapGestures { onChange(!current) }
            }
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                var dx = 0f
                detectHorizontalDragGestures(
                    onDragStart = { dx = 0f },
                    onDragEnd = { if (dx > 8f && !current) onChange(true) else if (dx < -8f && current) onChange(false) }
                ) { _, d -> dx += d }
            },
        contentAlignment = Alignment.CenterStart
    ) {
        Box(
            Modifier
                .offset(x = knobX)
                .size(27.dp)
                .shadow(2.dp, CircleShape)
                .background(Color.White, CircleShape)
        )
    }
}

/** A plain slider: a thin track filled in the accent up to a white knob. Drag or tap. */
@Composable
fun CasualSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    accent: Color = if (glassDark()) Color(0xFF0091FF) else Color(0xFF0088FF),
    steps: Int = 0,
    enabled: Boolean = true,
    onValueChangeFinished: () -> Unit = {},
) {
    val dark = glassDark()
    val onChange by rememberUpdatedState(onValueChange)
    val onFinished by rememberUpdatedState(onValueChangeFinished)
    val density = LocalDensity.current
    val knob = 24.dp
    BoxWithConstraints(
        modifier
            .fillMaxWidth()
            .height(32.dp)
            .alpha(if (enabled) 1f else 0.4f)
            .semantics { stateDescription = "${(value.coerceIn(0f, 1f) * 100).roundToInt()}%" },
        contentAlignment = Alignment.CenterStart
    ) {
        val widthPx = with(density) { maxWidth.toPx() }
        val knobPx = with(density) { knob.toPx() }
        fun valueAt(x: Float): Float {
            val raw = ((x - knobPx / 2f) / (widthPx - knobPx).coerceAtLeast(1f)).coerceIn(0f, 1f)
            return if (steps > 0) (raw * (steps + 1)).roundToInt() / (steps + 1).toFloat() else raw
        }
        val v = value.coerceIn(0f, 1f)
        val inactive = if (dark) Color(0xFF39393D) else Color(0xFFE3E3E8)
        Box(
            Modifier
                .fillMaxWidth()
                .fillMaxHeight()
                .pointerInput(enabled, widthPx) {
                    if (!enabled) return@pointerInput
                    detectTapGestures { onChange(valueAt(it.x)); onFinished() }
                }
                .pointerInput(enabled, widthPx) {
                    if (!enabled) return@pointerInput
                    detectHorizontalDragGestures(
                        onDragStart = { onChange(valueAt(it.x)) },
                        onDragEnd = { onFinished() },
                        onDragCancel = { onFinished() }
                    ) { change, _ -> onChange(valueAt(change.position.x)) }
                },
            contentAlignment = Alignment.CenterStart
        ) {
            // track
            Box(Modifier.fillMaxWidth().padding(horizontal = knob / 2).height(4.dp).clip(CircleShape).background(inactive))
            Box(
                Modifier
                    .padding(start = knob / 2)
                    .width(with(density) { ((widthPx - knobPx) * v).toDp() })
                    .height(4.dp)
                    .clip(CircleShape)
                    .background(accent)
            )
            // knob
            Box(
                Modifier
                    .offset(x = with(density) { ((widthPx - knobPx) * v).toDp() })
                    .size(knob)
                    .shadow(2.dp, CircleShape)
                    .background(Color.White, CircleShape)
            )
        }
    }
}
