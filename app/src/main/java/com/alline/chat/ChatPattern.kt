package com.alline.chat

import android.graphics.BitmapFactory
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ImageShader
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Alline's own doodle chat wallpaper (design/chat-wallpaper): one seamless 1600 px tile of
 * line art, kept as a mask and drawn in the theme's ink — white lines at 13 % on the dark
 * page, navy at 17 % on the light one.
 */
object ChatPattern {
    /** One tile across: the size it was designed at, a tile and a half to a phone's width. */
    val TILE = 600.dp

    /** The pattern's lines in the dark theme and the light one. */
    fun ink(dark: Boolean): Color =
        if (dark) Color.White.copy(alpha = 0.13f) else Color(0xFF33558A).copy(alpha = 0.17f)

    // Decoded once for the app, as alpha only: a quarter of the memory of a colour bitmap.
    private var mask by mutableStateOf<ImageBitmap?>(null)
    private var loading = false

    internal suspend fun load(context: android.content.Context) {
        if (mask != null || loading) return
        loading = true
        mask = withContext(Dispatchers.IO) {
            runCatching {
                val o = BitmapFactory.Options().apply { inPreferredConfig = android.graphics.Bitmap.Config.ALPHA_8 }
                BitmapFactory.decodeResource(context.resources, R.drawable.chat_pattern, o)?.asImageBitmap()
            }.getOrNull()
        }
        loading = false
    }

    internal val current: ImageBitmap? get() = mask

    // The pattern already in its ink, as an immutable colour bitmap. The
    // alpha-only mask drawn through a tint was re-uploaded to the GPU on EVERY
    // frame (a trace of opening a chat showed a 1600x1600 texture upload per
    // frame); an immutable bitmap is uploaded once and stays cached.
    private var inked by mutableStateOf<Pair<Boolean, ImageBitmap>?>(null)
    private var inking: Boolean? = null

    internal suspend fun loadInked(context: android.content.Context, dark: Boolean) {
        if (inked?.first == dark || inking == dark) return
        load(context)
        val src = mask ?: return
        inking = dark
        val out = withContext(Dispatchers.Default) {
            runCatching {
                val a = src.asAndroidBitmap()
                val argb = android.graphics.Bitmap.createBitmap(a.width, a.height, android.graphics.Bitmap.Config.ARGB_8888)
                // An alpha-only bitmap draws in the paint's colour: the ink.
                val paint = android.graphics.Paint().apply { color = ink(dark).toArgb(); isFilterBitmap = true }
                android.graphics.Canvas(argb).drawBitmap(a, 0f, 0f, paint)
                // An immutable full-colour bitmap: uploaded once and cached on the GPU.
                // (A HARDWARE bitmap drew NOTHING when tiled through a shader on the
                // Galaxy — the doodle vanished — so it is not used here.)
                val still = argb.copy(android.graphics.Bitmap.Config.ARGB_8888, false)
                argb.recycle()
                still.asImageBitmap()
            }.getOrNull()
        }
        if (inking == dark && out != null) inked = dark to out
        inking = null
    }

    internal fun inkedFor(dark: Boolean): ImageBitmap? = inked?.takeIf { it.first == dark }?.second
}

/** The doodle pattern over whatever is drawn under it, in the [dark] or light theme's ink. */
fun Modifier.chatPattern(dark: Boolean): Modifier = composed {
    val context = LocalContext.current
    LaunchedEffect(dark) { ChatPattern.loadInked(context, dark) }
    val inked = ChatPattern.inkedFor(dark)
    val mask = ChatPattern.current
    if (inked != null) {
        // Fast path: already in its ink, already on the GPU.
        val brush = androidx.compose.runtime.remember(inked) { ShaderBrush(ImageShader(inked, TileMode.Repeated, TileMode.Repeated)) }
        Modifier.drawBehind {
            val s = ChatPattern.TILE.toPx() / inked.width
            scale(s, s, Offset.Zero) {
                drawRect(brush, size = size.copy(width = size.width / s, height = size.height / s))
            }
        }
    } else if (mask == null) {
        Modifier
    } else {
        val brush = androidx.compose.runtime.remember(mask) { ShaderBrush(ImageShader(mask, TileMode.Repeated, TileMode.Repeated)) }
        val tint = androidx.compose.runtime.remember(dark) { ColorFilter.tint(ChatPattern.ink(dark), BlendMode.SrcIn) }
        Modifier.drawBehind {
            val s = ChatPattern.TILE.toPx() / mask.width
            scale(s, s, Offset.Zero) {
                drawRect(brush, size = size.copy(width = size.width / s, height = size.height / s), colorFilter = tint)
            }
        }
    }
}
