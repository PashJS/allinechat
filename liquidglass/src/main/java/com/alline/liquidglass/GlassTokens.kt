package com.alline.liquidglass

import android.content.res.Configuration
import androidx.compose.runtime.Immutable
import androidx.compose.ui.node.CompositionLocalConsumerModifierNode
import androidx.compose.ui.node.currentValueOf
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isUnspecified
import kotlin.math.min

/**
 * Every number that decides how a piece of glass looks, in one place.
 *
 * Tint follows the backdrop when [adaptive] is on: over bright content the glass takes
 * [lightTint] and dark symbols, over dark content [darkTint] and light symbols, easing
 * between the two. Without it the glass takes the theme's: [lightTint] and dark symbols in
 * light, [darkTint] and light symbols in dark, whatever is behind it, as iOS 27's glass
 * does (light glass stays light over a dark photo).
 */
@Immutable
data class GlassStyle(
    /** Frost before the lens. */
    val blur: Dp = 2.5.dp,
    /** Width of the curved edge that bends the background. */
    val bevel: Dp = 16.dp,
    /**
     * How far the edge shifts the background: positive pulls it in (the rim magnifies what's
     * under it), negative is Kyant's lens (the rim draws in what lies just outside).
     */
    val refraction: Dp = 16.dp,
    /** Colour split towards the corners (Kyant's chromatic aberration): 1 is his, up to 2. */
    val dispersion: Float = 0f,
    val saturation: Float = 1.4f,
    /** Brightness added to the background, 0..1. */
    val lift: Float = 0f,
    /** Width of a soft shadow just inside the rim, as a thick drop of glass has. */
    val innerShadow: Dp = 0.dp,
    /** How dark that inner shadow is, 0..1. */
    val innerShadowAlpha: Float = 0f,
    /** Strength of the light on the edge (Kyant's highlight alpha). */
    val highlight: Float = 1f,
    /** Width of the crisp edge line, as Kyant's highlight width; blurred by half of it. */
    val rim: Dp = 0.5.dp,
    /**
     * How much of the rim is lit all the way round rather than only where it faces the light,
     * 0..1: iOS 26 and iOS 27 light two opposite lobes, along the light (0); more lights the
     * whole edge, brightest facing it.
     */
    val around: Float = 0f,
    /**
     * iOS 27's outline: a thin dark line round the glass, this dark (0..1) at its sides and a
     * sixth of that along its top and bottom, where the light from above lies, [edgeWidth]
     * wide, with the rim's light just inside it. It is all that shows of white glass on a
     * white page.
     */
    val edge: Float = 0f,
    val edgeWidth: Dp = 0.5.dp,
    /**
     * Kyant's ambient highlight instead of the specular one: laid over rather than added,
     * white where the edge faces the light and shade where it faces away (his switch knob).
     */
    val ambientLight: Boolean = false,
    /**
     * Kyant's shadow: moved down by [shadowOffset], blurred by [shadowSoftness]. His offset
     * is a sixth of his radius unless given: 4 dp for his 24 dp.
     */
    val shadowOffset: Dp = 4.dp,
    val shadowSoftness: Dp = 24.dp,
    val shadowAlpha: Float = 0f,
    val lightTint: Color = Color.White.copy(alpha = 0f),
    val darkTint: Color = Color(0xFF1C1C1E).copy(alpha = 0f),
    /**
     * How solid the glass turns where what's behind it is plain white or black, 0..1: with
     * nothing there to bend (a settings page, a login screen) iOS 26's controls take the
     * page's own material, white in light and graphite in dark, rather than show the page
     * through an outline. Pictures and coloured content behind keep the glass clear.
     */
    val fill: Float = 0f,
    val adaptive: Boolean = true,
    /** Shapes in one GlassContainer closer than this melt into one. */
    val spacing: Dp = 7.dp,
    /** Fill used where the backdrop can't be blurred (Android 11 and older). */
    val fallbackLight: Color = Color(0xFFF7F7F9).copy(alpha = 0.82f),
    val fallbackDark: Color = Color(0xFF242427).copy(alpha = 0.84f),
) {
    /** The style with the user's tuning and accessibility settings applied. */
    fun resolve(a: GlassAccessibility): GlassStyle {
        var s = tuned(GlassCustomization.current)
        if (a.reduceTransparency) {
            s = s.copy(
                fill = maxOf(fill, 0.9f),
                blur = 24.dp,
                lightTint = lightTint.copy(alpha = 0.86f).compositeOverWhite(),
                darkTint = darkTint.copy(alpha = 0.90f),
                refraction = refraction * 0.5f,
                dispersion = 0f,
            )
        }
        if (a.tinting != 0f) s = s.tinted(a.tinting.coerceIn(-1f, 1f))
        if (a.increaseContrast) {
            s = s.copy(
                highlight = min(s.highlight * 1.4f, 1.6f),
                rim = s.rim * 1.6f,
                edge = min(s.edge * 2f + 0.1f, 0.6f),
                shadowAlpha = min(s.shadowAlpha * 1.8f, 0.5f),
                lightTint = s.lightTint.copy(alpha = min(s.lightTint.alpha + 0.18f, 1f)),
                darkTint = s.darkTint.copy(alpha = min(s.darkTint.alpha + 0.18f, 1f)),
            )
        }
        return s
    }

    /**
     * The user's own tuning (Personalization → Liquid Glass). Each knob SCALES this
     * style's own value, so every kind of glass — a button, the tab bar, a menu —
     * moves in proportion and keeps its character; dispersion is added instead,
     * since most styles have none to scale. Only material tints change, as with
     * [tinted]: a faint shade (a tab bar's indicator) stays as it is.
     */
    private fun tuned(t: GlassCustomization): GlassStyle {
        if (t == GlassCustomization.Default) return this
        fun tint(c: Color): Color = if (c.alpha < MATERIAL) c else c.copy(alpha = (c.alpha * t.tint).coerceIn(0f, 1f))
        return copy(
            blur = blur * t.blur,
            refraction = refraction * t.refraction,
            bevel = bevel * t.bevel,
            highlight = highlight * t.highlight,
            saturation = 1f + (saturation - 1f) * t.saturation,
            dispersion = maxOf(dispersion, t.dispersion).coerceIn(0f, 1f),
            lightTint = tint(lightTint),
            darkTint = tint(darkTint),
        )
    }

    /**
     * iOS 27's Liquid Glass setting at [t]: towards -1 More Clear (less frost and tint, the
     * content behind shows), towards 1 More Tinted (frostier, its tint nearly solid). Only a
     * material's tint changes; a faint shade (a tab bar's indicator) stays as it is.
     */
    private fun tinted(t: Float): GlassStyle {
        fun tint(c: Color, solid: Float): Color = when {
            c.alpha < MATERIAL -> c
            t < 0f -> c.copy(alpha = c.alpha * (1f + t * (1f - MORE_CLEAR)))
            else -> c.copy(alpha = c.alpha + (maxOf(c.alpha, solid) - c.alpha) * t)
        }
        // in the dark, tinted glass darkens what's behind it and keeps its colour (Apple's
        // goes deep purple over purple), rather than turning it grey
        val darker = if (t > 0f && darkTint.alpha >= MATERIAL) {
            androidx.compose.ui.graphics.lerp(darkTint, MORE_TINTED_DARK.copy(alpha = darkTint.alpha), t)
        } else darkTint
        return copy(
            blur = blur * (1f + t * (if (t < 0f) 0.5f else 0.6f)),
            fill = if (t < 0f) fill * (1f + t * 0.4f) else fill,
            saturation = if (t > 0f) saturation * (1f + t * 0.25f) else saturation,
            lightTint = tint(lightTint, MORE_TINTED),
            darkTint = tint(darker, MORE_TINTED_DARK.alpha),
        )
    }
}

/** Tints this solid or more are a material's, which iOS 27's Liquid Glass setting changes. */
internal const val MATERIAL = 0.3f

/** How much of its tint glass keeps with More Clear. */
private const val MORE_CLEAR = 0.45f

/** How solid More Tinted makes glass's tint in the light. */
private const val MORE_TINTED = 0.8f

/** ...and what it turns it to in the dark. */
private val MORE_TINTED_DARK = Color(0xFF141416).copy(alpha = 0.5f)

private fun Color.compositeOverWhite(): Color = Color(
    red = red * alpha + (1 - alpha),
    green = green * alpha + (1 - alpha),
    blue = blue * alpha + (1 - alpha),
    alpha = 0.92f,
)

/**
 * iOS 27's Liquid Glass. Against iOS 26's it casts no shadow; it is lit from straight above,
 * so a bright line runs along its top and its bottom edge, and a thin dark line holds its
 * sides against the page; it is frostier and milkier by default, light in the light and a
 * lifted grey in the dark, and it keeps those over whatever passes behind instead of
 * flipping.
 */
object GlassStyles {
    /** Default glass for controls. */
    val Regular = GlassStyle(
        blur = 5.dp,
        saturation = 1.5f,
        lift = 0.04f,
        innerShadow = 6.dp,
        innerShadowAlpha = 0.07f,
        highlight = 1.8f,
        rim = 1.dp,
        around = 0f,
        edge = 0.42f,
        shadowAlpha = 0f,
        lightTint = Color.White.copy(alpha = 0.48f),
        darkTint = GRAPHITE.copy(alpha = 0.32f),
        fill = 0.72f,
        // Follows the backdrop so its symbols stay legible over photos.
        adaptive = true,
    )

    /**
     * Highly see-through; only for controls over rich media, as on iOS. Its symbols still
     * turn light or dark with what's behind it, as it has no frost of its own to read on.
     */
    val Clear = GlassStyle(
        blur = 0.5.dp,
        saturation = 1.15f,
        highlight = 1.8f,
        rim = 1.dp,
        around = 0f,
        edge = 0.32f,
        shadowAlpha = 0f,
    )

    /** Tab bars: Kyant's lens, 24 dp deep across a 24 dp rim, under 5 dp of frost. */
    val Bar = GlassStyle(
        blur = 5.dp,
        bevel = 24.dp,
        refraction = 24.dp,
        saturation = 1.5f,
        lift = 0.04f,
        innerShadow = 8.dp,
        innerShadowAlpha = 0.07f,
        highlight = 1.8f,
        rim = 1.dp,
        around = 0f,
        edge = 0.42f,
        shadowAlpha = 0f,
        lightTint = Color.White.copy(alpha = 0.48f),
        darkTint = GRAPHITE.copy(alpha = 0.36f),
        adaptive = false,
    )

    /**
     * Sheets and popovers: more frost so text on them reads well. Glass this big still lifts
     * a little off the page.
     */
    val Thick = GlassStyle(
        blur = 16.dp,
        bevel = 20.dp,
        refraction = 18.dp,
        saturation = 1.8f,
        highlight = 1f,
        rim = 1.dp,
        around = 0f,
        edge = 0.36f,
        shadowOffset = 8.dp,
        shadowSoftness = 28.dp,
        shadowAlpha = 0f,
        lightTint = Color(0xFFFBFBFD).copy(alpha = 0.5f),
        darkTint = Color(0xFF2C2C2E).copy(alpha = 0.5f),
        fill = 0.8f,
        adaptive = false,
    )

    /**
     * Menus, as iOS 26's: glass grown big gets thicker, Apple says, with "deeper, richer
     * shadows, more pronounced lensing and refraction, and a softer scattering of light",
     * and more frost under its rows so they read. Its tint is set light or dark with the
     * system (big glass doesn't flip with what's behind). As iOS 27's it is glass that takes
     * the colour under it, diffused, with a darker edge that floats it off the page.
     */
    val Menu = GlassStyle(
        blur = 20.dp,
        bevel = 24.dp,
        refraction = 26.dp,
        saturation = 1.9f,
        highlight = 1f,
        rim = 1.dp,
        around = 0f,
        edge = 0.42f,
        shadowOffset = 8.dp,
        shadowSoftness = 48.dp,
        shadowAlpha = 0f,
        lightTint = Color.White.copy(alpha = 0.42f),
        darkTint = Color(0xFF1C1C1E).copy(alpha = 0.46f),
        adaptive = false,
    )

    /** Coloured glass, like iOS's prominent buttons. */
    fun tinted(color: Color, amount: Float = 0.62f) = GlassStyle(
        saturation = 1.3f,
        highlight = 1.7f,
        rim = 1.dp,
        around = 0f,
        edge = 0.3f,
        shadowAlpha = 0f,
        lightTint = color.copy(alpha = amount),
        darkTint = color.copy(alpha = amount),
        adaptive = false,
        fallbackLight = color.copy(alpha = 0.92f),
        fallbackDark = color.copy(alpha = 0.92f),
    )

    /**
     * The tab bar's indicator held: Kyant's clear lens made a little stronger, 20 dp deep
     * across a 12 dp rim (his is 14 across 10), with more of his chromatic aberration towards
     * the corners, a 9 dp inner shadow and his shadow.
     */
    val Lens = GlassStyle(
        blur = 0.dp,
        bevel = 12.dp,
        refraction = 20.dp,
        dispersion = 1.6f,
        saturation = 1f,
        innerShadow = 9.dp,
        innerShadowAlpha = 0.17f,
        lightTint = Color.Black.copy(alpha = 0.03f),
        darkTint = Color.Black.copy(alpha = 0.03f),
        adaptive = false,
    )
}

/**
 * Glass outline: a capsule when [cornerRadius] is unspecified, otherwise a rounded
 * rectangle. [continuous] gives Apple's smooth corners instead of circular ones.
 */
@Immutable
data class GlassShape(
    val cornerRadius: Dp = Dp.Unspecified,
    val continuous: Boolean = true,
) {
    fun radiusPx(size: Size, density: Density): Float {
        val half = size.minDimension / 2f
        return if (cornerRadius.isUnspecified) half else min(with(density) { cornerRadius.toPx() }, half)
    }

    val smoothing: Float get() = if (continuous) 1f else 0f

    companion object {
        val Capsule = GlassShape()
        fun rounded(radius: Dp, continuous: Boolean = true) = GlassShape(radius, continuous)
    }
}

@Immutable
data class GlassAccessibility(
    val reduceTransparency: Boolean = false,
    val reduceMotion: Boolean = false,
    val increaseContrast: Boolean = false,
    /** iOS 27's Liquid Glass setting: -1 More Clear, 0 Default, 1 More Tinted. */
    val tinting: Float = 0f,
)

val LocalGlassAccessibility = staticCompositionLocalOf { GlassAccessibility() }

/**
 * How the person likes their glass: multipliers on every style's own blur, refraction,
 * edge width, highlight, tint and saturation (1 = as designed), plus added dispersion.
 *
 * Global snapshot state rather than a CompositionLocal: glass reads it while it draws,
 * so dragging a slider redraws the glass and nothing else — a static local would
 * recompose the whole app on every frame of the drag.
 */
/**
 * How every glass surface is drawn, app-wide.
 *
 * Floating: the same round, floating layout as Liquid Glass, drawn as solid
 * raised surfaces (a fill, a hairline and a soft shadow). Nothing behind is
 * sampled, blurred, refracted or stretched, so it looks right on phones whose
 * GPU path can't do real glass (Android 12 and older). Glass meant to be
 * nearly clear (a tab bar's indicator) shows what is under it as it is, with a
 * soft highlight, so the selected tab still reads in its accent colour.
 *
 * Snapshot state read while drawing: switching redraws the glass, nothing else.
 */
object GlassMaterial {
    var mode by mutableStateOf(GlassMode.Liquid)
    /** Floating or Flat: nothing behind is sampled, blurred, refracted or stretched. */
    val floating: Boolean get() = mode != GlassMode.Liquid
    /** Flat: bare icons, flat filled fields and sheets, no floating surfaces. */
    val flat: Boolean get() = mode == GlassMode.Flat
}

/**
 * Liquid: real glass. Floating: solid raised surfaces in the same floating layout.
 * Flat: the familiar flat Android look; buttons are bare icons, only fields, sheets and
 * menus keep a (flat) surface, and coloured buttons stay filled.
 */
enum class GlassMode { Liquid, Floating, Flat }

@Immutable
data class GlassCustomization(
    val blur: Float = 1f,
    val refraction: Float = 1f,
    val bevel: Float = 1f,
    val highlight: Float = 1f,
    val tint: Float = 1f,
    val saturation: Float = 1f,
    val dispersion: Float = 0f,
) {
    companion object {
        val Default = GlassCustomization()
        /** What every glass surface in the app is drawn with right now. */
        var current by mutableStateOf(Default)
    }
}

/**
 * Whether glass is drawn for a dark theme: menus, bars and controls take their colours from
 * it. Null (the default) follows the system; an app with its own light and dark setting
 * provides it.
 */
val LocalGlassDark = compositionLocalOf<Boolean?> { null }

/** Dark theme for glass: [LocalGlassDark], or the system's. */
@androidx.compose.runtime.Composable
fun glassDark(): Boolean = LocalGlassDark.current ?: androidx.compose.foundation.isSystemInDarkTheme()

/** [glassDark] for a modifier node, read while it draws. */
internal fun CompositionLocalConsumerModifierNode.glassDarkNow(): Boolean =
    currentValueOf(LocalGlassDark)
        ?: ((currentValueOf(LocalConfiguration).uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES)

/** Colour for symbols and text on glass; set by each glass surface from what's behind it. */
val LocalGlassContentColor = compositionLocalOf { Color.Black }

/** A style part way from this one to [to]; for glass that changes character as it moves. */
fun GlassStyle.lerp(to: GlassStyle, t: Float): GlassStyle {
    val f = t.coerceIn(0f, 1f)
    if (f == 0f) return this
    if (f == 1f) return to
    fun l(a: Float, b: Float) = a + (b - a) * f
    fun d(a: Dp, b: Dp) = Dp(l(a.value, b.value))
    return GlassStyle(
        blur = d(blur, to.blur),
        bevel = d(bevel, to.bevel),
        refraction = d(refraction, to.refraction),
        dispersion = l(dispersion, to.dispersion),
        saturation = l(saturation, to.saturation),
        lift = l(lift, to.lift),
        innerShadow = d(innerShadow, to.innerShadow),
        innerShadowAlpha = l(innerShadowAlpha, to.innerShadowAlpha),
        highlight = l(highlight, to.highlight),
        rim = d(rim, to.rim),
        around = l(around, to.around),
        edge = l(edge, to.edge),
        edgeWidth = d(edgeWidth, to.edgeWidth),
        ambientLight = if (f < 0.5f) ambientLight else to.ambientLight,
        shadowOffset = d(shadowOffset, to.shadowOffset),
        shadowSoftness = d(shadowSoftness, to.shadowSoftness),
        shadowAlpha = l(shadowAlpha, to.shadowAlpha),
        lightTint = androidx.compose.ui.graphics.lerp(lightTint, to.lightTint, f),
        darkTint = androidx.compose.ui.graphics.lerp(darkTint, to.darkTint, f),
        fill = l(fill, to.fill),
        adaptive = if (f < 0.5f) adaptive else to.adaptive,
        spacing = d(spacing, to.spacing),
        fallbackLight = androidx.compose.ui.graphics.lerp(fallbackLight, to.fallbackLight, f),
        fallbackDark = androidx.compose.ui.graphics.lerp(fallbackDark, to.fallbackDark, f),
    )
}
