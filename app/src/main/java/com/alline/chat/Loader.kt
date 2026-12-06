package com.alline.chat

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

/**
 * 8-bar rotating spinner. Each bar has a fixed opacity (0.25 → 1.0, peaking at the
 * "head" position); the whole arrangement rotates 360° in 800ms in 8 discrete
 * 45° steps, so the brightest bar appears to march clockwise around the ring
 * one tick at a time — the standard system-spinner cadence.
 *
 * This is the default loader for any "we're waiting on something" state in the
 * app. Use it instead of `CircularProgressIndicator`.
 */
@Composable
fun AppLoader(
    modifier: Modifier = Modifier,
    color: Color = Color.White,
    size: Dp = 32.dp
) {
    // Static per-bar opacities lifted straight from the SVG. The bar at angle 180°
    // (bar index 4) is fully opaque, the bar 45° behind it is faintest (0.25), and
    // the gradient sweeps back up to 0.80 just ahead of the head — the bar visible
    // shape doesn't change frame-to-frame, the whole group just rotates.
    val opacities = remember {
        floatArrayOf(0.40f, 0.50f, 0.65f, 0.80f, 1.00f, 0.25f, 0.30f, 0.35f)
    }
    var step by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(100L)
            step = (step + 1) % 8
        }
    }
    Canvas(modifier = modifier.size(size)) {
        val cx = this.size.width / 2f
        val cy = this.size.height / 2f
        // Source SVG viewBox is 100x100; bar rect is (x=46, y=12, w=8, h=24, rx=4).
        // Scale uniformly to whatever the caller asked for.
        val s = kotlin.math.min(this.size.width, this.size.height) / 100f
        val barW = 8f * s
        val barH = 24f * s
        val barTop = 12f * s
        val barCorner = 4f * s
        val barLeft = cx - barW / 2f

        for (i in 0 until 8) {
            // Rotating the group by `step * 45°` is equivalent to drawing bar `i`
            // at angle (i + step)*45°; opacity stays fixed per-bar so the gradient
            // visually marches around the ring.
            val angle = ((i + step) % 8) * 45f
            rotate(degrees = angle, pivot = Offset(cx, cy)) {
                drawRoundRect(
                    color = color.copy(alpha = opacities[i]),
                    topLeft = Offset(barLeft, barTop),
                    size = Size(barW, barH),
                    cornerRadius = CornerRadius(barCorner, barCorner)
                )
            }
        }
    }
}
