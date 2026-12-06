package com.alline.chat

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * App-wide theme state (light / dark) + a small semantic colour palette.
 *
 * Persisted in SharedPreferences, reactive via Compose snapshot state, so
 * toggling [setDark] re-themes every screen that reads these getters live.
 * Initialised from [MainActivity.onCreate]. Toggled from Personalization →
 * Appearance.
 *
 * The dark surface is a deep, near-neutral grey with a barely-there purple
 * lean (B slightly above R/G) — "grey with a slight purple accent you can't
 * quite notice."
 */
/** Dark-mode page colour (#151515). */
val DarkPage = Color(0xFF151515)

object AppTheme {
    private var prefs: SharedPreferences? = null
    var dark by mutableStateOf(false); private set

    // ── Personalization ──
    /** Brand accent — recolours the app's blue. */
    var accent by mutableStateOf(Color(0xFF007AFF)); private set

    /**
     * What an outgoing bubble is filled with: the accent, flat.
     *
     * There used to be a second path here — a violet gradient
     * (0xFFB5678B -> 0xFF7B5AA6) swapped in whenever the accent's hue landed in
     * the 245-300 range. It meant the purple accent alone was rendered as a
     * two-colour sweep while every other accent was a flat fill, so "purple"
     * was not the colour you picked but a different treatment entirely. One
     * accent, one fill, whichever one it is.
     */
    val outgoingBubbleBrush: androidx.compose.ui.graphics.Brush
        get() = androidx.compose.ui.graphics.SolidColor(accent)

    /** Message bubble corner radius (dp). Driven by [bubbleStyle] presets and
     *  the Corner radius slider; both write here. */
    var bubbleRadius by mutableStateOf(20f); private set
    /** Message bubble shape preset name: "Rounded" | "Square" | "Pill" | "Custom". */
    var bubbleStyle by mutableStateOf("Rounded"); private set
    /** Chat font family: "System" | "Rounded" | "Serif" | "Monospace". */
    var fontChoice by mutableStateOf("System"); private set
    /** Render emoji-only messages larger. */
    var largerEmoji by mutableStateOf(true); private set
    /** Heavier message text. */
    var boldText by mutableStateOf(false); private set
    /** Boost foreground contrast (stronger secondary text + dividers). */
    var increaseContrast by mutableStateOf(false); private set
    /** Minimize animations (Personalization → Reduce motion). */
    var reduceMotion by mutableStateOf(false); private set

    /**
     * What UI should actually check before animating: the user's own Reduce
     * motion preference OR Battery → Reduce animations while the app is in a
     * power-saving state. Reading [reduceMotion] directly ignores the battery
     * half, so prefer this everywhere.
     */
    val motionReduced: Boolean
        get() = reduceMotion || BatterySettings.motionSimplified

    fun init(context: Context) {
        if (prefs != null) return
        val p = context.applicationContext.getSharedPreferences("app_theme", Context.MODE_PRIVATE)
        prefs = p
        dark = p.getBoolean(KEY_DARK, dark)
        accent = Color(p.getInt(KEY_ACCENT, accent.toArgb()))
        bubbleStyle = p.getString(KEY_BUBBLE, bubbleStyle) ?: bubbleStyle
        bubbleRadius = p.getFloat(KEY_BUBBLE_RADIUS, presetRadius(bubbleStyle))
        // One-time migration. A stored radius that exactly equals the OLD
        // preset means the user picked that preset and never touched the
        // slider, so they should follow the preset to its new value rather than
        // be stranded on a number that no longer corresponds to anything. A
        // hand-dialled radius is left alone precisely because it will not match.
        if (LEGACY_PRESET_RADIUS[bubbleStyle]?.contains(bubbleRadius) == true) {
            bubbleRadius = presetRadius(bubbleStyle)
            p.edit().putFloat(KEY_BUBBLE_RADIUS, bubbleRadius).apply()
        }
        fontChoice = p.getString(KEY_FONT, fontChoice) ?: fontChoice
        largerEmoji = p.getBoolean(KEY_LARGER_EMOJI, largerEmoji)
        boldText = p.getBoolean(KEY_BOLD_TEXT, boldText)
        increaseContrast = p.getBoolean(KEY_INCREASE_CONTRAST, increaseContrast)
        reduceMotion = p.getBoolean(KEY_REDUCE_MOTION, reduceMotion)
    }

    fun setDarkMode(value: Boolean) {
        dark = value
        prefs?.edit()?.putBoolean(KEY_DARK, value)?.apply()
    }

    fun applyAccent(color: Color) {
        accent = color
        prefs?.edit()?.putInt(KEY_ACCENT, color.toArgb())?.apply()
    }
    fun cycleBubbleStyle() {
        val idx = (BUBBLE_STYLES.indexOf(bubbleStyle).coerceAtLeast(0) + 1) % BUBBLE_STYLES.size
        bubbleStyle = BUBBLE_STYLES[idx]
        bubbleRadius = presetRadius(bubbleStyle)
        prefs?.edit()
            ?.putString(KEY_BUBBLE, bubbleStyle)
            ?.putFloat(KEY_BUBBLE_RADIUS, bubbleRadius)
            ?.apply()
    }
    /** Pick a bubble style directly (Personalization → Bubble Style picker). */
    fun applyBubbleStyle(style: String) {
        bubbleStyle = style
        bubbleRadius = presetRadius(style)
        prefs?.edit()
            ?.putString(KEY_BUBBLE, style)
            ?.putFloat(KEY_BUBBLE_RADIUS, bubbleRadius)
            ?.apply()
    }
    /** Pick a font directly (Personalization → Font picker). */
    fun applyFont(choice: String) {
        fontChoice = choice
        prefs?.edit()?.putString(KEY_FONT, choice)?.apply()
    }
    /** Corner-radius slider. Snaps [bubbleStyle] to a matching preset name, else "Custom". */
    fun applyBubbleRadius(value: Float) {
        bubbleRadius = value
        bubbleStyle = BUBBLE_STYLES.firstOrNull { presetRadius(it) == value } ?: "Custom"
        prefs?.edit()
            ?.putFloat(KEY_BUBBLE_RADIUS, value)
            ?.putString(KEY_BUBBLE, bubbleStyle)
            ?.apply()
    }
    fun cycleFont() {
        fontChoice = FONT_CHOICES[(FONT_CHOICES.indexOf(fontChoice).coerceAtLeast(0) + 1) % FONT_CHOICES.size]
        prefs?.edit()?.putString(KEY_FONT, fontChoice)?.apply()
    }
    fun setPersonalToggle(title: String, value: Boolean) {
        when (title) {
            "Larger emoji" -> { largerEmoji = value; prefs?.edit()?.putBoolean(KEY_LARGER_EMOJI, value)?.apply() }
            "Bold text" -> { boldText = value; prefs?.edit()?.putBoolean(KEY_BOLD_TEXT, value)?.apply() }
            "Increase contrast" -> { increaseContrast = value; prefs?.edit()?.putBoolean(KEY_INCREASE_CONTRAST, value)?.apply() }
            "Reduce motion" -> { reduceMotion = value; prefs?.edit()?.putBoolean(KEY_REDUCE_MOTION, value)?.apply() }
        }
    }

    val BUBBLE_STYLES = listOf("Rounded", "Square", "Pill")
    private fun presetRadius(style: String): Float = when (style) {
        "Square" -> 6f
        "Pill" -> 26f
        else -> 20f
    }

    /**
     * What each preset used to mean, so [init] can move people off the old
     * numbers. Keyed by style; the value is the radius that style shipped with
     * before the bubbles were rounded up.
     */
    private val LEGACY_PRESET_RADIUS = mapOf(
        "Pill" to listOf(22f, 32f),
        "Rounded" to listOf(18f, 24f)
    )
    /** Corner radius for message bubbles. */
    val bubbleCorner: Dp get() = bubbleRadius.dp

    val FONT_CHOICES = listOf("System", "Rounded", "Serif", "Monospace")
    /** Chat message font family for the current [fontChoice]. */
    val chatFontFamily: FontFamily get() = when (fontChoice) {
        "Rounded" -> SFRoundedFontFamily
        "Serif" -> FontFamily.Serif
        "Monospace" -> FontFamily.Monospace
        else -> SFFontFamily
    }
    /**
     * Message text weight (bumped by "Bold text").
     *
     * Normal, not Medium. SFFontFamily ships exactly three cuts - Regular
     * (400), Bold and ExtraBold - so there is no real 500 face for Medium to
     * land on; it resolved to the 400 file anyway, but asked the platform for a
     * weight the file does not have. Naming the weight the font actually has
     * means the glyphs are drawn as designed rather than approximated.
     */
    val messageFontWeight: FontWeight get() = if (boldText) FontWeight.Bold else FontWeight.Normal

    /** Accent display name for the settings row. */
    fun accentName(): String = ACCENT_PRESETS.firstOrNull { it.second.toArgb() == accent.toArgb() }?.first ?: "Custom"

    // ── Semantic colours (read live; flip with `dark`) ──

    /** Chat page background gradient (top → bottom). True-OLED black. */
    val pageTop: Color get() = if (dark) DarkPage else Color.White
    val pageBottom: Color get() = if (dark) DarkPage else Color.White

    /** Generic screen background (inbox, settings, profile, …). OLED black. */
    val screenBg: Color get() = if (dark) DarkPage else Color(0xFFF0F0F3)

    /** Raised surface — cards, sheets, rows — slightly above pure black. */
    val card: Color get() = if (dark) Color(0xFF121214) else Color.White
    val cardAlt: Color get() = if (dark) Color(0xFF1A1A1E) else Color(0xFFF1F1F4)

    /** Hairline divider. "Increase contrast" makes it more prominent. */
    val divider: Color get() = if (dark) Color.White.copy(alpha = if (increaseContrast) 0.22f else 0.08f)
        else Color(0xFFC6C6C8).copy(alpha = if (increaseContrast) 0.9f else 0.5f)

    /** Soft edge veil at the top/bottom of the message list. */
    val edgeFade: Color get() = if (dark) DarkPage else Color.White

    /** Primary / secondary foreground text. "Increase contrast" lifts the secondary alpha. */
    val textPrimary: Color get() = if (dark) Color(0xFFF3F2F7) else Color.Black
    val textSecondary: Color get() = if (dark) Color(0xFFF3F2F7).copy(alpha = if (increaseContrast) 0.82f else 0.55f)
        else Color.Black.copy(alpha = if (increaseContrast) 0.72f else 0.45f)

    /** Text drawn on the light/neutral (incoming) bubble. */
    val textOnLightBubble: Color get() = if (dark) Color(0xFFF3F2F7) else Color.Black

    /** Incoming (non-mine) message bubble fill. */
    val incomingBubble: Color get() = if (dark) Color(0xFF3A3A3E) else Color(0xFFE9E9EB)

    /** Default icon tint on chrome. */
    val iconTint: Color get() = if (dark) Color(0xFFF3F2F7) else Color.Black

    /** Accent swatches offered in the picker (name → colour). */
    val ACCENT_PRESETS: List<Pair<String, Color>> = listOf(
        "Blue" to Color(0xFF007AFF),
        "Purple" to Color(0xFF8E54E9),
        "Pink" to Color(0xFFFF2D55),
        "Red" to Color(0xFFFF3B30),
        "Orange" to Color(0xFFFF9500),
        "Amber" to Color(0xFFFFB300),
        "Green" to Color(0xFF34C759),
        "Teal" to Color(0xFF30B0C7),
        "Indigo" to Color(0xFF5856D6),
        "Graphite" to Color(0xFF8E8E93)
    )

    private const val KEY_DARK = "dark"
    private const val KEY_ACCENT = "accent"
    private const val KEY_BUBBLE = "bubbleStyle"
    private const val KEY_BUBBLE_RADIUS = "bubbleRadius"
    private const val KEY_FONT = "fontChoice"
    private const val KEY_LARGER_EMOJI = "largerEmoji"
    private const val KEY_BOLD_TEXT = "boldText"
    private const val KEY_INCREASE_CONTRAST = "increaseContrast"
    private const val KEY_REDUCE_MOTION = "reduceMotion"
}
