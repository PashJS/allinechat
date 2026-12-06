package com.alline.chat

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.palette.graphics.Palette
import coil.ImageLoader
import coil.request.ImageRequest

/**
 * When true, glass-tinted UI sitting above a bright backdrop should render its text and
 * icons in dark. CallScreen flips this on when the recipient's avatar dominant color is
 * pale enough that the default white would wash out against it.
 *
 * Threshold: relative luminance ≥ 0.65 (matches Material's "use dark content on light
 * surface" guidance loosely). Components read this via `LocalCallContentDark.current`.
 */
val LocalCallContentDark = staticCompositionLocalOf { false }

/** True when the given color is bright enough that dark foreground content reads better. */
fun Color.shouldUseDarkContent(threshold: Float = 0.65f): Boolean = luminance() >= threshold

/**
 * Resolve a backdrop tint for a user — used when the camera is off and we need to fill
 * the video tile with something other than blank white.
 *
 * Tries hardest → softest match:
 *   1. Dominant swatch from the avatar PNG (Palette).
 *   2. Vibrant / muted swatch as fallbacks.
 *   3. Deterministic palette color seeded by the username (matches LiquidAvatar's circle).
 *
 * Result is cached per (name, url) via `remember` keys so we don't refetch on every recompose.
 */
@Composable
fun rememberAvatarBackdropColor(name: String, avatarUrl: String?): Color {
    val context = LocalContext.current
    val fallback = remember(name) {
        val palette = listOf(
            Color(0xFFFF2D55), Color(0xFF5856D6), Color(0xFF4CD964),
            Color(0xFFFF9500), Color(0xFF8E8E93), Color(0xFFFFCC00),
            Color(0xFF007AFF), Color(0xFF5AC8FA), Color(0xFFAF52DE)
        )
        palette[kotlin.math.abs(name.hashCode()) % palette.size]
    }
    var color by remember(name, avatarUrl) { mutableStateOf(fallback) }
    LaunchedEffect(name, avatarUrl) {
        if (avatarUrl.isNullOrBlank()) return@LaunchedEffect
        try {
            val url = NetworkModule.absoluteUrl(avatarUrl)
            val request = ImageRequest.Builder(context)
                .data(url)
                .allowHardware(false) // Palette needs CPU-accessible bitmap
                .build()
            // Use the shared Coil loader (configured in MainActivity to
            // route through NetworkModule.sharedOkHttp + pinned DNS).
            // A fresh `ImageLoader(context)` here would build a default
            // OkHttp client that bypasses the pin and fails during DNS
            // propagation.
            val drawable = coil.Coil.imageLoader(context).execute(request).drawable
            val bitmap = (drawable as? android.graphics.drawable.BitmapDrawable)?.bitmap
            if (bitmap != null) {
                val palette = Palette.from(bitmap).generate()
                val swatch = palette.dominantSwatch
                    ?: palette.vibrantSwatch
                    ?: palette.mutedSwatch
                    ?: palette.darkVibrantSwatch
                if (swatch != null) {
                    color = Color(swatch.rgb)
                }
            }
        } catch (_: Throwable) {
            // Stay with the fallback color.
        }
    }
    return color
}
