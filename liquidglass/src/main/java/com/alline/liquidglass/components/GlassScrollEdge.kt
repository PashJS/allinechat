package com.alline.liquidglass.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.alline.liquidglass.GlassBackdrop
import com.alline.liquidglass.GlassShape
import com.alline.liquidglass.GlassState
import com.alline.liquidglass.GlassStyle
import com.alline.liquidglass.glass
import com.alline.liquidglass.glassDark

/**
 * iOS 27's scroll edge: once content scrolls under the floating controls at the top, a
 * uniform bar of frosted material comes up across the whole width behind them, with a hairline
 * under it, so the controls never sit on busy content (iOS 26 only faded the content out).
 * [progress] is how far it has come up, 0..1 (how far the content has scrolled under it,
 * say); it is read in the bar's layer, so scrolling fades it without recomposing.
 *
 * [backdrop] records the content it covers. Record the two of them together into a second
 * backdrop and give that to the controls on top, so they sit on the bar, not on the content:
 *
 *     Box(Modifier.glassSource(top)) {
 *         Column(Modifier.glassSource(content).verticalScroll(list)) { ... }
 *         GlassScrollEdge(content, { list.value / 100f })
 *     }
 *     GlassSearchField(query, onQuery, top)
 */
@Composable
fun GlassScrollEdge(
    backdrop: GlassBackdrop,
    progress: () -> Float,
    modifier: Modifier = Modifier,
    height: Dp = 120.dp,
) {
    val dark = glassDark()
    val state = remember { GlassState() }
    val line = if (dark) Color.White.copy(alpha = 0.14f) else Color.Black.copy(alpha = 0.12f)
    Box(
        modifier
            .fillMaxWidth()
            .height(height)
            // fades in as it comes up, read in the layer so a scroll doesn't recompose
            .graphicsLayer { alpha = progress().coerceIn(0f, 1f) }
            .drawWithContent {
                drawContent()
                val y = size.height - 0.5f
                drawLine(line, Offset(0f, y), Offset(size.width, y), strokeWidth = 1f)
            }
            .glass(backdrop, state, SquareEdge, ScrollEdgeStyle),
    )
}

private val SquareEdge = GlassShape.rounded(0.dp, continuous = false)

/** Heavy frost and the page's own colour, no lens and no light: a bar, not a control. */
private val ScrollEdgeStyle = GlassStyle(
    blur = 24.dp,
    bevel = 0.dp,
    refraction = 0.dp,
    saturation = 1.8f,
    highlight = 0f,
    rim = 0.dp,
    edge = 0f,
    shadowAlpha = 0f,
    lightTint = Color(0xFFF9F9FB).copy(alpha = 0.78f),
    darkTint = Color(0xFF121214).copy(alpha = 0.78f),
    adaptive = false,
)
