package com.alline.chat.sticker

import android.graphics.Canvas as NativeCanvas
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas

/** Draws ACS stickers onto an android.graphics.Canvas. One instance can be reused frame after frame. */
class AndroidAcsCanvas : AcsCanvas {
    var canvas: NativeCanvas? = null
    private val path = Path()
    private val matrix = Matrix()
    private val values = FloatArray(9).also { it[8] = 1f }
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val clipPath = Path()
    private val clips = ArrayList<Int>()
    private val dashEffects = HashMap<FloatArray, DashPathEffect>()   // by identity: one pattern per paint use

    override fun setMatrix(m: FloatArray) {
        values[0] = m[0]; values[1] = m[2]; values[2] = m[4]
        values[3] = m[1]; values[4] = m[3]; values[5] = m[5]
        matrix.setValues(values)
    }

    override fun beginPath() = path.reset()
    override fun moveTo(x: Float, y: Float) = path.moveTo(x, y)
    override fun cubicTo(x1: Float, y1: Float, x2: Float, y2: Float, x: Float, y: Float) = path.cubicTo(x1, y1, x2, y2, x, y)
    override fun close() = path.close()

    override fun fill(paint: AcsPaint, alpha: Float, evenOdd: Boolean) {
        path.fillType = if (evenOdd) Path.FillType.EVEN_ODD else Path.FillType.WINDING
        this.paint.style = Paint.Style.FILL
        draw(paint, alpha)
    }

    override fun stroke(
        paint: AcsPaint, alpha: Float, width: Float, cap: Int, join: Int, miter: Float,
        dashes: FloatArray?, dashOffset: Float,
    ) {
        this.paint.style = Paint.Style.STROKE
        this.paint.strokeWidth = width
        this.paint.strokeMiter = miter
        this.paint.pathEffect = dashes?.let { d -> dashEffects.getOrPut(d) { DashPathEffect(d, dashOffset) } }
        this.paint.strokeCap = when (cap) {
            AcsPaint.CAP_ROUND -> Paint.Cap.ROUND
            AcsPaint.CAP_SQUARE -> Paint.Cap.SQUARE
            else -> Paint.Cap.BUTT
        }
        this.paint.strokeJoin = when (join) {
            AcsPaint.JOIN_ROUND -> Paint.Join.ROUND
            AcsPaint.JOIN_BEVEL -> Paint.Join.BEVEL
            else -> Paint.Join.MITER
        }
        draw(paint, alpha)
        this.paint.pathEffect = null
    }

    override fun clipRect(x: Float, y: Float, w: Float, h: Float) {
        val c = canvas ?: return
        clips.add(c.save())
        clipPath.reset()
        clipPath.addRect(x, y, x + w, y + h, Path.Direction.CW)
        clipPath.transform(matrix)
        c.clipPath(clipPath)
    }

    override fun restoreClip() {
        val c = canvas ?: return
        if (clips.isNotEmpty()) c.restoreToCount(clips.removeAt(clips.size - 1))
    }

    private fun draw(p: AcsPaint, alpha: Float) {
        val c = canvas ?: return
        if (p.type == AcsPaint.SOLID) {
            paint.shader = null
            paint.color = p.color
        } else {
            paint.shader = (p.cache as? Shader) ?: shaderFor(p).also { p.cache = it }
            paint.color = -0x1000000   // opaque black: the shader supplies the colour
        }
        paint.alpha = (alpha * 255f + 0.5f).toInt().coerceIn(0, 255)
        val saved = c.save()
        c.concat(matrix)
        c.drawPath(path, paint)
        c.restoreToCount(saved)
    }

    private fun shaderFor(p: AcsPaint): Shader {
        // android wants at least two stops: one stop is that colour throughout
        val one = p.colors.size < 2
        val colors = if (one) IntArray(2) { p.colors.firstOrNull() ?: 0 } else p.colors
        val positions = if (one) floatArrayOf(0f, 1f) else p.positions
        return if (p.type == AcsPaint.LINEAR) LinearGradient(p.x0, p.y0, p.x1, p.y1, colors, positions, Shader.TileMode.CLAMP)
        else RadialGradient(p.x0, p.y0, p.radius.coerceAtLeast(0.001f), colors, positions, Shader.TileMode.CLAMP)
    }
}

/**
 * Shows an ACS sticker. While [playing] it plays the intro once and then loops the rest of the
 * animation, so it settles on the sticker's expression; when not playing it shows that expression still.
 */
@Composable
fun AcsStickerImage(sticker: AcsSticker, modifier: Modifier = Modifier, playing: Boolean = true) {
    var frame by remember(sticker) { mutableFloatStateOf(sticker.restingFrame) }
    LaunchedEffect(sticker, playing) {
        if (!playing) {
            frame = sticker.restingFrame
            return@LaunchedEffect
        }
        val start = withFrameNanos { it }
        while (true) {
            withFrameNanos { now -> frame = sticker.frameAt((now - start) / 1e9) }
        }
    }
    val target = remember { AndroidAcsCanvas() }
    Canvas(modifier) {
        drawIntoCanvas { canvas ->
            target.canvas = canvas.nativeCanvas
            sticker.render(target, frame, size.minDimension / sticker.width)
            target.canvas = null
        }
    }
}
