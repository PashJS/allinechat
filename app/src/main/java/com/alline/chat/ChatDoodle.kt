package com.alline.chat

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.drawable.BitmapDrawable
import android.os.Build
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ImageShader
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntSize
import coil.ImageLoader
import coil.decode.SvgDecoder
import coil.request.ImageRequest
import coil.request.SuccessResult
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sqrt

// ═════════════════════════════════════════════════════════════════════
//  The default chat background: Alline's own doodle pattern.
//
//  Built the way a pattern wallpaper is built everywhere it is done well:
//
//    1. a FILL — a soft four-colour "freeform" gradient (each colour is a
//       blob that fades with distance, not a straight sweep);
//    2. a PATTERN — a transparent tile whose only ink is line art
//       (assets/svg/alline_doodle.svg), used purely as a mask;
//    3. the two combined at an INTENSITY. In light mode the lines are a
//       deeper tone of whatever fill colour sits under them, so they read
//       as a watermark rather than as grey ink. In dark mode it inverts:
//       the page is black and the gradient shows only THROUGH the lines.
//
//  Every sent message steps the four colours one place round a ring, so
//  the background drifts a little as the conversation moves.
//
//  The artwork is original — drawn for Alline in tools/doodle/, where the
//  tile is generated. See docs/DOODLE_BACKGROUND.md.
// ═════════════════════════════════════════════════════════════════════

/** Tile size in dp. One tile is about one phone screen, so the repeat only
 *  ever shows on tablets and in landscape. Must match tools/doodle/build.mjs. */
private const val TILE_W_DP = 432f
private const val TILE_H_DP = 864f

private class DoodlePalette(
    /** The four fill colours, or null for a flat [base]. */
    val fill: List<Color>?,
    val base: Color,
    /** The four colours the pattern lines take. */
    val line: List<Color>,
    /** How strongly the lines show, 0..1. */
    val intensity: Float
)

// Light: cotton-candy pastels. Each line colour is its fill colour run
// through a soft-light blend with black (per channel, c → c²), which is what
// keeps the lines tinted instead of grey.
private val DoodleLight = DoodlePalette(
    fill = listOf(Color(0xFFC9DBFF), Color(0xFFE2D4FF), Color(0xFFCFEFF5), Color(0xFFFBD9EA)),
    base = Color(0xFFDCDCF8),
    line = listOf(Color(0xFF9EBCFF), Color(0xFFC5AEFF), Color(0xFFA8E0EC), Color(0xFFF7B5D4)),
    intensity = 0.9f
)

// Dark: true black, so OLED pixels stay off, with the gradient glowing
// faintly through the line art.
private val DoodleDark = DoodlePalette(
    fill = null,
    base = Color.Black,
    line = listOf(Color(0xFF5B8DEF), Color(0xFF9B7BFF), Color(0xFF4FD1C5), Color(0xFFF58FBF)),
    intensity = 0.38f
)

object ChatDoodle {
    /** Steps taken round the gradient ring. Bumped by every sent message. */
    var phase by mutableIntStateOf(0)
        private set

    /** Call when the user sends a message: the gradient drifts one step. */
    fun nudge() { phase++ }

    /** The decoded pattern tile, or null until [warm] finishes. */
    var tile: ImageBitmap? by mutableStateOf(null)
        private set

    /** Device px per tile px — 1 unless the decode was capped to save memory. */
    var tileScale = 1f
        private set

    private val loading = AtomicBoolean(false)

    /**
     * Decode the tile once per process. Only the alpha channel matters (the
     * tile is a mask), so where the renderer handles alpha-only bitmaps in
     * shaders reliably — the Skia pipeline, API 28+ — it is kept as ALPHA_8,
     * a quarter of the memory. Older devices keep ARGB at a capped density.
     */
    suspend fun warm(context: Context) {
        if (tile != null) return
        if (!loading.compareAndSet(false, true)) return
        try {
            val app = context.applicationContext
            val density = app.resources.displayMetrics.density
            val alphaOnly = Build.VERSION.SDK_INT >= 28
            val decodeDensity = if (alphaOnly) density.coerceAtMost(3f) else density.coerceAtMost(2f)
            val w = (TILE_W_DP * decodeDensity).roundToInt()
            val h = (TILE_H_DP * decodeDensity).roundToInt()
            val loader = ImageLoader.Builder(app).components { add(SvgDecoder.Factory()) }.build()
            val request = ImageRequest.Builder(app)
                .data("file:///android_asset/svg/alline_doodle.svg")
                .size(w, h)
                // extractAlpha() needs readable pixels.
                .allowHardware(false)
                .build()
            val decoded = ((loader.execute(request) as? SuccessResult)?.drawable as? BitmapDrawable)?.bitmap
            if (decoded != null) {
                val mask = if (alphaOnly) decoded.extractAlpha() else decoded
                tileScale = density / decodeDensity
                tile = mask.asImageBitmap()
            }
        } catch (_: Throwable) {
            // No tile → the gradient alone, which is still a fine background.
        } finally {
            loading.set(false)
        }
    }
}

// ── Freeform gradient ────────────────────────────────────────────────
// Eight stops round a loop. Colour i rests on stop 2i; each sent message
// moves all four on by one, so they chase each other round the screen.
private val RING = floatArrayOf(
    0.82f, 0.12f,   0.58f, 0.18f,   0.30f, 0.22f,   0.22f, 0.55f,
    0.18f, 0.88f,   0.42f, 0.82f,   0.70f, 0.78f,   0.78f, 0.45f
)
private const val GRAD_W = 48
private const val GRAD_H = 96

/**
 * Renders the four colours as blobs: each pixel is the average of the four,
 * weighted by how close it is to each colour's point (falling off as the
 * fourth power, which gives broad cores and soft seams). Drawn tiny and
 * stretched with filtering — a gradient has no detail to lose.
 */
private fun freeformGradient(colors: List<Color>, phase: Float): ImageBitmap {
    val px = FloatArray(4)
    val py = FloatArray(4)
    val base = floor(phase)
    val t = phase - base
    for (i in 0 until 4) {
        val a = (((base.toInt() + i * 2) % 8) + 8) % 8
        val b = (a + 1) % 8
        px[i] = RING[a * 2] + (RING[b * 2] - RING[a * 2]) * t
        py[i] = RING[a * 2 + 1] + (RING[b * 2 + 1] - RING[a * 2 + 1]) * t
    }
    val r = FloatArray(4) { colors[it].red }
    val g = FloatArray(4) { colors[it].green }
    val b = FloatArray(4) { colors[it].blue }
    val out = IntArray(GRAD_W * GRAD_H)
    for (y in 0 until GRAD_H) {
        val v = (y + 0.5f) / GRAD_H
        for (x in 0 until GRAD_W) {
            val u = (x + 0.5f) / GRAD_W
            var sum = 0f
            var rr = 0f
            var gg = 0f
            var bb = 0f
            for (i in 0 until 4) {
                val dx = u - px[i]
                val dy = v - py[i]
                var wgt = max(0f, 0.95f - sqrt(dx * dx + dy * dy))
                wgt *= wgt
                wgt *= wgt
                sum += wgt
                rr += r[i] * wgt
                gg += g[i] * wgt
                bb += b[i] * wgt
            }
            if (sum < 1e-6f) sum = 1e-6f
            out[y * GRAD_W + x] = Color(rr / sum, gg / sum, bb / sum).toArgb()
        }
    }
    return Bitmap.createBitmap(out, GRAD_W, GRAD_H, Bitmap.Config.ARGB_8888).asImageBitmap()
}

private fun DrawScope.stretch(image: ImageBitmap) {
    drawImage(
        image,
        dstSize = IntSize(size.width.roundToInt().coerceAtLeast(1), size.height.roundToInt().coerceAtLeast(1)),
        filterQuality = FilterQuality.Low
    )
}

/**
 * The doodle background. Fill its parent with it, behind the messages:
 *
 *     Box { ChatDoodleBackground(); … }
 */
@Composable
fun BoxScope.ChatDoodleBackground(modifier: Modifier = Modifier, forceDark: Boolean = false) {
    val context = LocalContext.current
    LaunchedEffect(Unit) { ChatDoodle.warm(context) }

    // forceDark: places that are always dark (WatchTogether's waiting room).
    val dark = forceDark || AppTheme.dark
    val palette = if (dark) DoodleDark else DoodleLight
    val phase by animateFloatAsState(
        targetValue = ChatDoodle.phase.toFloat(),
        animationSpec = tween(durationMillis = 700, easing = FastOutSlowInEasing),
        label = "doodlePhase"
    )
    val fill = remember(dark, phase) { palette.fill?.let { freeformGradient(it, phase) } }
    val line = remember(dark, phase) { freeformGradient(palette.line, phase) }

    val tile = ChatDoodle.tile
    val tileBrush = remember(tile) {
        tile?.let { bmp ->
            val shader = ImageShader(bmp, TileMode.Repeated, TileMode.Repeated)
            val scale = ChatDoodle.tileScale
            if (scale != 1f) shader.setLocalMatrix(Matrix().apply { setScale(scale, scale) })
            ShaderBrush(shader)
        }
    }

    Box(modifier.matchParentSize()) {
        Canvas(Modifier.matchParentSize()) {
            if (fill != null) stretch(fill) else drawRect(palette.base)
        }
        if (tileBrush != null) {
            // Its own offscreen layer: the gradient is drawn, then everything
            // outside the line art is erased (DstIn keeps the destination only
            // where the tile has ink). The layer is cached by the renderer, so
            // messages scrolling over it do not redo the mask.
            Canvas(
                Modifier
                    .matchParentSize()
                    .graphicsLayer {
                        compositingStrategy = CompositingStrategy.Offscreen
                        alpha = palette.intensity
                    }
            ) {
                stretch(line)
                drawRect(brush = tileBrush, blendMode = BlendMode.DstIn)
            }
        }
    }
}
