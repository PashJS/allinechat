package com.alline.liquidglass

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.ui.graphics.lerp
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlin.math.abs

/**
 * Live state of one piece of glass. Components animate these; the glass reads them while
 * drawing, so changes redraw without recomposing.
 */
@Stable
class GlassState {
    /** 0 at rest, 1 held down: deeper lens, brighter rim. */
    var press by mutableFloatStateOf(0f)

    /** Something you type into: in the Flat material it keeps a filled surface. */
    var flatSurface = false

    /**
     * Scale of the whole glass about its centre, as Kyant's layerBlock scales it: the shape,
     * its rim, its lens and what's on it, all together; non-uniform, a circle turns oval.
     * Presses, squash and stretch use this.
     */
    var scaleX by mutableFloatStateOf(1f)
    var scaleY by mutableFloatStateOf(1f)

    /**
     * Size of the glass's box against its layout bounds, about the centre, with its corners
     * kept round (a menu growing out of its button). Unlike [scaleX] the rim stays as it is.
     */
    var resizeX by mutableFloatStateOf(1f)
    var resizeY by mutableFloatStateOf(1f)

    /** Glass moved from its layout position, in px. */
    var offset by mutableStateOf(Offset.Zero)

    /**
     * Size and place of the symbols and labels on the glass. They grow with a press and lean
     * with the glass, but never stretch or slide with it: a stretched bar keeps its icons
     * upright and where they were.
     */
    var contentScale by mutableFloatStateOf(1f)
    var contentOffset by mutableStateOf(Offset.Zero)

    /**
     * Where the finger is, in the element's px, and how strongly it lights the glass. The light
     * never leaves the glass: a finger outside it lights the nearest part of its middle.
     */
    var glowCenter by mutableStateOf(Offset.Zero)
    var glow by mutableFloatStateOf(0f)

    /** How far the light round [glowCenter] reaches, in px; NaN for the usual (the glass's length and a half). */
    var glowRadius by mutableFloatStateOf(Float.NaN)

    /**
     * Glass lit white from within, 0..1: its tint goes this far towards white. Liquid Glass
     * flares like this as it morphs (a menu popping out of its button).
     */
    var whiten by mutableFloatStateOf(0f)

    /** Magnification through the glass; 1 is none. */
    var zoom by mutableFloatStateOf(1f)

    /** Corner radius in px overriding the shape's, for morphs; NaN to use the shape. */
    var radius by mutableFloatStateOf(Float.NaN)

    /** Own tint, or Unspecified to follow the style. */
    var tint by mutableStateOf(Color.Unspecified)

    /** How far the glass has turned from its style into its `morphTo` style, 0..1. */
    var morph by mutableFloatStateOf(0f)

    /** 0 invisible, 1 fully formed. Glass appears by gaining its lens, not by fading. */
    var materialize by mutableFloatStateOf(1f)

    /** Brightness of the backdrop behind, eased: 0 black, 1 white. */
    var tone by mutableFloatStateOf(0.75f)
        internal set

    /**
     * True when symbols on this glass should be dark: the backdrop is bright, or (glass that
     * isn't adaptive) the theme is light.
     */
    var darkContent by mutableStateOf(true)
        internal set

    /**
     * [darkContent], eased: 1 dark symbols, 0 light. Symbols blend between the two inks
     * on this rather than snapping, so a flip over a changing backdrop reads as a fade.
     */
    var ink by mutableFloatStateOf(1f)
        internal set

    /** The glass is drawn for a dark theme. */
    var dark by mutableStateOf(false)
        internal set

    /** Where the glass is, in backdrop px; kept by the glass node, used to sample tone. */
    internal var bounds by mutableStateOf(Rect.Zero)

    fun setScale(scale: Float) {
        scaleX = scale
        scaleY = scale
    }

    /** Places the symbols on the glass: [scale] about their middle, moved by [offset]. */
    fun setContent(scale: Float, offset: Offset) {
        contentScale = scale
        contentOffset = offset
    }
}

/**
 * State for one piece of glass. With an adaptive [style] it follows the brightness of the
 * backdrop behind it and flips its symbols between dark and light, with some hysteresis so
 * it doesn't flicker at the boundary; otherwise its symbols are the theme's, as on iOS 27.
 */
@Composable
fun rememberGlassState(backdrop: GlassBackdrop, style: GlassStyle = GlassStyles.Regular): GlassState {
    // until the backdrop is first looked at, the theme's page is the best guess of what's behind
    val dark = glassDark()
    val state = remember {
        GlassState().apply {
            this.dark = dark
            if (dark) {
                tone = 0.1f
                darkContent = false
            }
            ink = if (darkContent) 1f else 0f
        }
    }
    // Ease the ink toward whichever symbol colour the glass now wants.
    LaunchedEffect(state) {
        val ink = Animatable(state.ink)
        snapshotFlow { state.darkContent }
            .collectLatest { darkInk ->
                ink.animateTo(if (darkInk) 1f else 0f, tween(durationMillis = 260)) { state.ink = value }
            }
    }
    val follow = style.adaptive
    SideEffect {
        state.dark = dark
        if (!follow) state.darkContent = !dark
    }
    if (follow) {
        DisposableEffect(backdrop) {
            backdrop.adaptiveUsers++
            onDispose { backdrop.adaptiveUsers-- }
        }
        LaunchedEffect(backdrop, state) {
            val tone = Animatable(state.tone)
            snapshotFlow { backdrop.luminanceIn(state.bounds) }
                .filterNotNull()
                // only this glass's own backdrop matters; ignore changes elsewhere on screen
                .distinctUntilChanged { old, new -> abs(old - new) < 0.03f }
                .collectLatest { target ->
                    state.darkContent = if (state.darkContent) target > 0.42f else target > 0.58f
                    tone.animateTo(target, spring(stiffness = GlassMath.stiffness(0.6f))) { state.tone = value }
                }
        }
    }
    return state
}

/** Near-black and white, the two inks glass symbols switch between. */
object GlassInk {
    val Dark = Color(0xFF1D1D1F)
    val Light = Color.White
}

/**
 * Symbol colour for glass in [style] whose state is [state]: on glass coloured nearly solid
 * (a prominent button) whichever reads on its colour.
 */
fun GlassStyle.contentColor(state: GlassState): Color {
    val tint = if (state.dark) darkTint else lightTint
    // Floating surfaces are solid in the theme's colour: their symbols are the theme's.
    if (GlassMaterial.floating && tint.alpha < 0.55f) return if (state.dark) GlassInk.Light else GlassInk.Dark
    return when {
        !adaptive && tint.alpha >= 0.55f ->
            if (0.2126f * tint.red + 0.7152f * tint.green + 0.0722f * tint.blue > 0.6f) GlassInk.Dark else GlassInk.Light
        // Blended on the eased ink, so the flip is a short fade, not a snap.
        else -> lerp(GlassInk.Light, GlassInk.Dark, state.ink)
    }
}
