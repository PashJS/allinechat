package com.alline.chat

import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.alline.liquidglass.GlassShape
import com.alline.liquidglass.GlassSurface
import com.alline.liquidglass.GlassCustomization
import com.alline.liquidglass.components.GlassIcon
import com.alline.liquidglass.components.GlassLabel
import com.alline.liquidglass.glassSource
import com.alline.liquidglass.rememberGlassBackdrop

/**
 * Personalization → Components and → Liquid Glass.
 *
 * Components: which kind of surface the app is built from. Liquid Glass is the
 * only one that exists today; Floating and Flat are shown as coming, never as
 * choosable.
 *
 * Liquid Glass tuning: the person's own blur, refraction, edge width,
 * highlight, tint, saturation and dispersion, applied to EVERY glass surface
 * through the library's [GlassCustomization] (scales each style's own values, so the
 * tab bar, menus and buttons all move together). Stored per device.
 */
object GlassSettings {
    const val COMPONENT = "Liquid Glass"
    const val FLOATING = "Floating"
    const val FLAT = "Flat"
    private const val KEY_COMPONENT = "component"

    const val T_BLUR = "Blur"
    const val T_REFRACTION = "Refraction"
    const val T_EDGE = "Edge width"
    const val T_HIGHLIGHT = "Highlight"
    const val T_TINT = "Tint"
    const val T_SATURATION = "Saturation"
    const val T_DISPERSION = "Dispersion"
    const val RESET = "Reset glass to default"

    private const val PREFS = "glass_settings"

    /** Alline's own starting point: the library's design, with the edge
     *  highlight at half strength. What a new install gets and what Reset
     *  returns to. */
    val AppDefault = GlassCustomization(highlight = 0.5f)
    private var prefs: android.content.SharedPreferences? = null

    fun init(context: Context) {
        val p = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs = p
        // Real glass needs Android 13's GPU shaders; older phones start on Floating.
        val fallback = if (android.os.Build.VERSION.SDK_INT >= 33) COMPONENT else FLOATING
        com.alline.liquidglass.GlassMaterial.mode = modeOf(p.getString(KEY_COMPONENT, fallback) ?: fallback)
        GlassCustomization.current = GlassCustomization(
            blur = p.getFloat(T_BLUR, 1f),
            refraction = p.getFloat(T_REFRACTION, 1f),
            bevel = p.getFloat(T_EDGE, 1f),
            highlight = p.getFloat(T_HIGHLIGHT, AppDefault.highlight),
            tint = p.getFloat(T_TINT, 1f),
            saturation = p.getFloat(T_SATURATION, 1f),
            dispersion = p.getFloat(T_DISPERSION, 0f),
        )
    }

    /** Slider positions, in percent, as the settings page shows them. */
    fun sliderSeed(): Map<String, Float> {
        val t = GlassCustomization.current
        return mapOf(
            T_BLUR to t.blur * 100f,
            T_REFRACTION to t.refraction * 100f,
            T_EDGE to t.bevel * 100f,
            T_HIGHLIGHT to t.highlight * 100f,
            T_TINT to t.tint * 100f,
            T_SATURATION to t.saturation * 100f,
            T_DISPERSION to t.dispersion * 100f,
        )
    }

    fun isTuning(title: String) = title in sliderSeed().keys

    /** A slider moved: the glass everywhere follows on its next frame. */
    fun setSlider(title: String, percent: Float) {
        val v = (percent / 100f).coerceIn(0f, 2f)
        val t = GlassCustomization.current
        GlassCustomization.current = when (title) {
            T_BLUR -> t.copy(blur = v)
            T_REFRACTION -> t.copy(refraction = v)
            T_EDGE -> t.copy(bevel = v)
            T_HIGHLIGHT -> t.copy(highlight = v)
            T_TINT -> t.copy(tint = v)
            T_SATURATION -> t.copy(saturation = v)
            T_DISPERSION -> t.copy(dispersion = v.coerceAtMost(1f))
            else -> return
        }
        prefs?.edit()?.putFloat(title, v)?.apply()
    }

    /** The chosen component style: [COMPONENT] (Liquid Glass) or [FLOATING]. */
    val component: String get() = when (com.alline.liquidglass.GlassMaterial.mode) {
        com.alline.liquidglass.GlassMode.Floating -> FLOATING
        com.alline.liquidglass.GlassMode.Flat -> FLAT
        else -> COMPONENT
    }

    private fun modeOf(title: String) = when (title) {
        FLOATING -> com.alline.liquidglass.GlassMode.Floating
        FLAT -> com.alline.liquidglass.GlassMode.Flat
        else -> com.alline.liquidglass.GlassMode.Liquid
    }

    fun setComponent(title: String) {
        if (title != COMPONENT && title != FLOATING && title != FLAT) return
        com.alline.liquidglass.GlassMaterial.mode = modeOf(title)
        prefs?.edit()?.putString(KEY_COMPONENT, title)?.apply()
    }

    fun reset() {
        GlassCustomization.current = AppDefault
        val keep = component
        prefs?.edit()?.clear()?.putString(KEY_COMPONENT, keep)?.apply()
    }
}

/**
 * A live sample for the tuning sliders: real glass over a busy, colourful card,
 * so refraction, blur and dispersion are visible as they change.
 */
@Composable
fun GlassTuningPreview() {
    val backdrop = rememberGlassBackdrop()
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(12.dp)
            .height(168.dp)
            .clip(RoundedCornerShape(20.dp))
    ) {
        // What the glass sits on: brand colours, diagonal stripes and big type.
        Box(
            modifier = Modifier
                .matchParentSize()
                .glassSource(backdrop)
                .drawWithCache {
                    val bg = Brush.linearGradient(
                        listOf(Color(0xFF0062FF), Color(0xFF7B2BFF), Color(0xFFDD00FF), Color(0xFFFF8A00)),
                        start = Offset.Zero, end = Offset(size.width, size.height)
                    )
                    val stripe = size.minDimension / 9f
                    onDrawBehind {
                        drawRect(bg)
                        rotate(-24f) {
                            var x = -size.width
                            while (x < size.width * 2f) {
                                drawRect(Color.White.copy(alpha = 0.22f), topLeft = Offset(x, -size.height), size = androidx.compose.ui.geometry.Size(stripe * 0.45f, size.height * 3f))
                                x += stripe * 1.6f
                            }
                        }
                    }
                },
            contentAlignment = Alignment.Center
        ) {
            androidx.compose.material3.Text(
                "Aa  Alline  ✦",
                color = Color.White,
                fontSize = 40.sp,
                fontWeight = FontWeight.Black,
                fontFamily = SFRoundedFontFamily
            )
        }
        GlassSurface(
            backdrop,
            Modifier.align(Alignment.Center).fillMaxWidth(0.72f).height(64.dp),
            GlassShape.Capsule
        ) {
            GlassLabel("Liquid Glass", size = 18.sp)
        }
        GlassSurface(
            backdrop,
            Modifier.align(Alignment.TopEnd).padding(12.dp).size(46.dp),
            GlassShape.Capsule
        ) {
            GlassIcon(SFIcons.Sparkles, null, size = 22.dp)
        }
    }
}
