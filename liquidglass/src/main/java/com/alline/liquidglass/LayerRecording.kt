package com.alline.liquidglass

import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.toIntSize

/**
 * `layer.record { }` from inside a node's draw, with the density pinned to a plain value.
 * Compose hands the recording scope the node's draw scope as its density, and that
 * delegates back to a draw scope whose density is the node's scope again: reading the
 * density inside (any `toPx()`) recurses until the stack overflows.
 */
internal inline fun DrawScope.recordInto(
    layer: GraphicsLayer,
    size: IntSize = this.size.toIntSize(),
    crossinline block: DrawScope.() -> Unit,
) {
    val fixed = Density(density, fontScale)
    layer.record(size) {
        val previous = drawContext.density
        drawContext.density = fixed
        try {
            block()
        } finally {
            drawContext.density = previous
        }
    }
}
