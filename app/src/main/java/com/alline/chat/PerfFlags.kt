package com.alline.chat

import com.alline.liquidglass.GlassDebug
import com.alline.liquidglass.GlassPath

/**
 * Rendering switches for performance work, read once from the device property
 * `debug.alline.perf` (a comma list), so a build can be measured with one
 * effect turned off at a time instead of rebuilding for every experiment:
 *
 *   adb shell setprop debug.alline.perf noglass,noaura   (then restart the app)
 *
 *   noglass    glass draws as plain translucent shapes (no backdrop, no blur)
 *   bluronly   glass blurs its backdrop but skips the refraction shaders
 *   noaura     chats and profiles get a flat average colour, nothing drifting
 *   noseethru  message bubbles are solid again
 *   halfbars   glass bars (header, tab bar, composer) at half resolution
 *   auraalways the aura keeps drifting while a chat opens and scrolls
 *
 * Unset on every phone that isn't being measured, so it costs nothing there.
 */
object PerfFlags {
    private val raw: String by lazy {
        runCatching {
            val sp = Class.forName("android.os.SystemProperties")
            sp.getMethod("get", String::class.java).invoke(null, "debug.alline.perf") as String
        }.getOrDefault("").lowercase()
    }

    val noGlass: Boolean get() = "noglass" in raw
    val blurOnly: Boolean get() = "bluronly" in raw
    val noAura: Boolean get() = "noaura" in raw
    val noSeeThrough: Boolean get() = "noseethru" in raw
    val halfBars: Boolean get() = "halfbars" in raw
    val auraAlways: Boolean get() = "auraalways" in raw

    /** Once, at start-up: the glass library keeps its own switch. */
    fun apply() {
        GlassDebug.halfResBars = halfBars
        GlassDebug.path = when {
            noGlass -> GlassPath.Plain
            blurOnly -> GlassPath.BlurOnly
            else -> GlassPath.Auto
        }
    }
}
