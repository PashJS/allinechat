package com.alline.liquidglass.components

import android.os.Build
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.alline.liquidglass.GlassMath
import com.alline.liquidglass.LightDirection
import com.alline.liquidglass.LocalGlassLight
import kotlin.math.atan2
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * How an icon tile is lit and shaped. One set of numbers for every tile in the app, so they
 * read as one family; change it here, not per call.
 */
@Immutable
data class GlassIconTileStyle(
    /** Corner radius as a share of the tile's side; continuous (Apple's smooth) corners. */
    val corner: Float = 0.3f,
    /** Glyph size as a share of the tile's side. */
    val glyph: Float = 0.6f,
    /** How much lighter the top of the tile is than [color], and darker the bottom. */
    val lift: Float = 0.07f,
    val sink: Float = 0.05f,
    /** The specular rim: its width, its peak, and the share lit all the way round. */
    val rim: Dp = 0.8.dp,
    val rimAlpha: Float = 0.6f,
    val around: Float = 0f,
    /** How tightly the light gathers where the edge faces it (the glass shader's falloff). */
    val falloff: Float = 3.5f,
    /** The edge facing away from the light catches this much of it: light passing through. */
    val farSide: Float = 0.45f,
    /** Gloss over the upper part of the face. */
    val sheen: Float = 0.06f,
    /** The glyph's shadow on the face. */
    val glyphShadow: Float = 0.18f,
)

/**
 * An app icon tile in Liquid Glass: a coloured squircle with a lit glass rim and a slightly
 * raised white glyph.
 *
 * The rim is lit by the same light as every other glass surface ([LocalGlassLight]) and by
 * the same rule as the glass shader's highlight: `around + |n·L|^falloff` per point of the
 * edge, with the real edge normals of the continuous outline. That gives the two opposite
 * lobes: bright where the edge faces the light, softer on the far side where light passing
 * through the glass comes out. If the app provides a tilting light, the rims follow it.
 *
 * Everything is drawn on the tile itself: nothing behind it is sampled, so it costs a few
 * paths, and nothing is redrawn unless the light moves.
 */
@Composable
fun GlassIconTile(
    icon: ImageVector,
    color: Color,
    modifier: Modifier = Modifier,
    size: Dp = 38.dp,
    contentDescription: String? = null,
    style: GlassIconTileStyle = GlassIconTileStyle(),
) {
    val light = LocalGlassLight.current
    val glyphSize = size * style.glyph
    Box(
        modifier = modifier
            .size(size)
            .then(if (contentDescription != null) Modifier.semantics { this.contentDescription = contentDescription } else Modifier)
            .drawWithCache {
                val w = this.size.width
                val h = this.size.height
                val radius = w * style.corner
                val pts = GlassMath.outline(0f, 0f, w, h, radius, 1f, segments = 16)
                val shape = Path().apply {
                    moveTo(pts[0], pts[1])
                    var i = 2
                    while (i < pts.size) { lineTo(pts[i], pts[i + 1]); i += 2 }
                    close()
                }
                val face = Brush.verticalGradient(
                    0f to lerp(color, Color.White, style.lift),
                    0.55f to color,
                    1f to lerp(color, Color.Black, style.sink),
                )
                val sheen = Brush.verticalGradient(
                    0f to Color.White.copy(alpha = style.sheen),
                    0.5f to Color.White.copy(alpha = 0f),
                )
                val rim = rimBrush(pts, w / 2f, h / 2f, light.value, style)
                val rimPx = style.rim.toPx()
                onDrawBehind {
                    drawPath(shape, face)
                    drawPath(shape, sheen)
                    // the stroke is centred on the edge and clipped to the face: its inner
                    // half is the rim
                    clipPath(shape) {
                        drawPath(shape, rim, style = Stroke(width = rimPx * 2f))
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        // The glyph's shadow on the face: the tile's own colour, deeper, a little below.
        Image(
            imageVector = icon,
            contentDescription = null,
            colorFilter = ColorFilter.tint(lerp(color, Color.Black, 0.45f).copy(alpha = style.glyphShadow)),
            modifier = Modifier
                .size(glyphSize)
                .graphicsLayer {
                    translationY = 0.5.dp.toPx()
                    if (Build.VERSION.SDK_INT >= 31) {
                        val r = 1.dp.toPx()
                        renderEffect = BlurEffect(r, r, TileMode.Decal)
                    }
                },
        )
        Image(
            imageVector = icon,
            contentDescription = null,
            colorFilter = ColorFilter.tint(Color.White),
            modifier = Modifier.size(glyphSize),
        )
    }
}

/**
 * The rim's light all the way round, as a sweep about the centre: for each point of the
 * outline, its angle from the centre and how lit its edge is.
 */
private fun rimBrush(pts: FloatArray, cx: Float, cy: Float, light: LightDirection, style: GlassIconTileStyle): Brush {
    val lm = sqrt(light.x * light.x + light.y * light.y).takeIf { it > 1e-4f } ?: 1f
    val lx = light.x / lm
    val ly = light.y / lm
    val n = pts.size / 2
    val stops = ArrayList<Pair<Float, Color>>(n + 2)
    for (i in 0 until n) {
        val px = pts[2 * i]; val py = pts[2 * i + 1]
        val prev = (i - 1 + n) % n; val next = (i + 1) % n
        // the outline runs clockwise on screen, so the outward normal is the tangent turned left
        val tx = pts[2 * next] - pts[2 * prev]
        val ty = pts[2 * next + 1] - pts[2 * prev + 1]
        val tm = sqrt(tx * tx + ty * ty).takeIf { it > 1e-4f } ?: continue
        val nx = ty / tm
        val ny = -tx / tm
        val d = nx * lx + ny * ly
        val lobe = if (d >= 0f) d.pow(style.falloff) else (-d).pow(style.falloff) * style.farSide
        val lit = style.around + (1f - style.around) * lobe
        var a = (atan2(py - cy, px - cx) / (2.0 * Math.PI)).toFloat()
        if (a < 0f) a += 1f
        stops += a to Color.White.copy(alpha = (lit * style.rimAlpha).coerceIn(0f, 1f))
    }
    stops.sortBy { it.first }
    // close the circle: the colour at 0 and 1 is the one between the last stop and the first
    val first = stops.first(); val last = stops.last()
    val span = max(first.first + 1f - last.first, 1e-4f)
    val t = (1f - last.first) / span
    val wrap = lerp(last.second, first.second, t)
    val all = buildList {
        add(0f to wrap)
        addAll(stops)
        add(1f to wrap)
    }.toTypedArray()
    return Brush.sweepGradient(*all, center = Offset(cx, cy))
}
