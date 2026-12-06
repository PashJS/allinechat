package com.alline.chat

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.withFrameNanos
import kotlinx.coroutines.delay
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.core.graphics.ColorUtils
import androidx.palette.graphics.Palette
import coil.request.ImageRequest
import kotlin.math.cos
import kotlin.math.sin

/**
 * A profile's colours: three taken from their picture, toned for the theme,
 * drifting slowly into each other behind the whole page (as Apple Music's
 * lyrics do), with the banner fading into them.
 *
 * Real drawing, nothing faked: three large radial gradients over a base of
 * their average, each one moving on its own slow loop. The gradients are made
 * once per size and colour; a frame only moves them.
 */
object ProfileAura {
    /** Picked colours per picture URL, so reopening a profile is instant. */
    private val cache = object : LinkedHashMap<String, List<Int>>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<Int>>?) = size > 64
    }

    @Synchronized fun cached(url: String): List<Int>? = cache[url]
    @Synchronized fun put(url: String, colors: List<Int>) { cache[url] = colors }

    /**
     * Three colours from a picture: the biggest swatches that differ in hue
     * by at least 28°, topped up with neighbours of the strongest when the
     * picture has fewer than three.
     */
    fun pick(bitmap: android.graphics.Bitmap): List<Int> {
        val palette = Palette.from(bitmap).maximumColorCount(20).generate()
        val swatches = palette.swatches.sortedByDescending { it.population }
        val picked = ArrayList<Int>(3)
        fun hue(c: Int) = FloatArray(3).also { ColorUtils.colorToHSL(c, it) }[0]
        fun far(c: Int) = picked.all {
            val d = kotlin.math.abs(hue(it) - hue(c)); minOf(d, 360f - d) >= 28f
        }
        for (s in swatches) { if (picked.size == 3) break; if (far(s.rgb)) picked += s.rgb }
        return topUp(picked.ifEmpty { listOf(palette.getDominantColor(0xFF5856D6.toInt())) })
    }

    /** Three from one or two: the missing ones are hue neighbours of the first. */
    fun topUp(from: List<Int>): List<Int> {
        val out = from.take(3).toMutableList()
        val hsl = FloatArray(3).also { ColorUtils.colorToHSL(out[0], it) }
        var step = 1
        while (out.size < 3) {
            val h = FloatArray(3) { hsl[it] }
            h[0] = (h[0] + 36f * (if (step % 2 == 1) 1 else -1) * ((step + 1) / 2) + 360f) % 360f
            out += ColorUtils.HSLToColor(h)
            step++
        }
        return out
    }

    /**
     * Toned so the page's text stays readable: deep and rich in dark mode, soft
     * and light in light mode, never grey (a floor on saturation).
     */
    fun tone(c: Int, dark: Boolean): Color {
        val hsl = FloatArray(3).also { ColorUtils.colorToHSL(c, it) }
        hsl[1] = hsl[1].coerceIn(0.38f, 0.8f)
        hsl[2] = if (dark) hsl[2].coerceIn(0.20f, 0.34f) else hsl[2].coerceIn(0.80f, 0.88f)
        return Color(ColorUtils.HSLToColor(hsl))
    }
}

/**
 * The three colours for a profile, toned for the theme; null until known.
 * Without a picture: from the colour of their letter avatar.
 */
@Composable
fun rememberProfileAuraColors(name: String, avatarUrl: String?): List<Color>? {
    val context = LocalContext.current
    val dark = AppTheme.dark
    val url = avatarUrl?.takeIf { it.isNotBlank() }?.let { NetworkModule.absoluteUrl(it) }
    val letter = avatarColorFor(name).toArgb()
    var raw by remember(url, name) {
        mutableStateOf(
            if (url == null) ProfileAura.topUp(listOf(letter))
            else ProfileAura.cached(url)
        )
    }
    LaunchedEffect(url) {
        if (url == null || raw != null) return@LaunchedEffect
        runCatching {
            val request = ImageRequest.Builder(context)
                .data(url)
                .size(96)                // colours don't need pixels
                .allowHardware(false)    // Palette reads the pixels
                .build()
            val bmp = (coil.Coil.imageLoader(context).execute(request).drawable
                as? android.graphics.drawable.BitmapDrawable)?.bitmap ?: return@runCatching
            val picked = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { ProfileAura.pick(bmp) }
            ProfileAura.put(url, picked)
            raw = picked
        }
    }
    return raw?.map { ProfileAura.tone(it, dark) }
}

/**
 * Paints the aura behind this element's content. [colors] null = the plain
 * page colour (until the picture's colours arrive, then they fade in).
 */
@Composable
fun Modifier.profileAura(colors: List<Color>?, drift: Boolean = true): Modifier {
    val base = AppTheme.screenBg
    val c0 by animateColorAsState(colors?.getOrNull(0) ?: base, tween(600), label = "aura0")
    val c1 by animateColorAsState(colors?.getOrNull(1) ?: base, tween(600), label = "aura1")
    val c2 by animateColorAsState(colors?.getOrNull(2) ?: base, tween(600), label = "aura2")
    // System "remove animations" (animator scale 0): the colours stay still.
    val context = LocalContext.current
    val still = remember {
        android.provider.Settings.Global.getFloat(
            context.contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f
        ) == 0f || PerfFlags.noAura
    }
    // The drift advances ~24 times a second, not once per 120 Hz frame. A 26 s
    // loop moves too little per frame for the difference to show, while every
    // tick repaints the whole page AND makes every glass control over it (the
    // header, the composer) re-blur its backdrop — at 120 Hz that alone kept
    // a chat rendering flat out while nobody touched it.
    //
    // [drift] false holds it still: while the page slides open and while the
    // list is being scrolled, when the page is repainting anyway and a moving
    // backdrop would make every glass control over it re-blur each frame.
    // Time keeps running, so it resumes where it would have been.
    var phase by remember { mutableFloatStateOf(0.6f) }
    val start = remember { System.nanoTime() }
    LaunchedEffect(still, drift) {
        if (still || (!drift && !PerfFlags.auraAlways)) return@LaunchedEffect
        while (true) {
            val now = withFrameNanos { it }
            phase = (((now - start) / 26_000_000_000.0) % 1.0 * 2 * Math.PI).toFloat()
            delay(41)
        }
    }
    return this.drawWithCache {
        val w = size.width; val h = size.height
        val r = maxOf(w, h) * 0.85f
        // One soft disc per colour, centred on the origin, moved each frame.
        fun disc(c: Color) = Brush.radialGradient(
            0f to c, 0.45f to c.copy(alpha = 0.72f), 1f to c.copy(alpha = 0f),
            center = Offset.Zero, radius = r
        )
        val d0 = disc(c0); val d1 = disc(c1); val d2 = disc(c2)
        val mix = Color(
            (c0.red + c1.red + c2.red) / 3f, (c0.green + c1.green + c2.green) / 3f,
            (c0.blue + c1.blue + c2.blue) / 3f, 1f
        )
        onDrawBehind {
            drawRect(mix)
            if (PerfFlags.noAura) return@onDrawBehind
            val t = if (still) 0.6f else phase
            // Three slow loops at different speeds and sizes: they keep meeting
            // and parting, which is what reads as liquid rather than a gradient.
            translate(w * (0.25f + 0.2f * sin(t)), h * (0.18f + 0.12f * cos(t * 1.0f))) {
                drawCircle(d0, radius = r, center = Offset.Zero)
            }
            translate(w * (0.8f + 0.18f * cos(t + 2.1f)), h * (0.45f + 0.18f * sin(2f * t + 1f))) {
                drawCircle(d1, radius = r, center = Offset.Zero)
            }
            translate(w * (0.35f + 0.25f * sin(t * 1f + 4.2f)), h * (0.85f + 0.12f * cos(t + 0.7f))) {
                drawCircle(d2, radius = r, center = Offset.Zero)
            }
        }
    }
}

/** True inside a profile page painted with its colours (ProfileAura). */
val LocalOnProfileAura = androidx.compose.runtime.staticCompositionLocalOf { false }

/**
 * Surfaces on a profile: see-through over its colours (a faint white tint in
 * dark mode, frosted white in light), the usual solid card everywhere else.
 */
object ProfileSurfaces {
    val card: Color
        @Composable get() = if (LocalOnProfileAura.current) {
            if (AppTheme.dark) Color.White.copy(alpha = 0.09f) else Color.White.copy(alpha = 0.42f)
        } else AppTheme.card
    val cardAlt: Color
        @Composable get() = if (LocalOnProfileAura.current) {
            if (AppTheme.dark) Color.White.copy(alpha = 0.05f) else Color.White.copy(alpha = 0.28f)
        } else AppTheme.cardAlt
}
