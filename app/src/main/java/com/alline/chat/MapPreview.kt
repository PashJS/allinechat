package com.alline.chat

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import kotlin.math.PI
import kotlin.math.asinh
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.tan

/**
 * A real map behind a shared location.
 *
 * ── Where the tiles come from ────────────────────────────────────────────────
 * OpenStreetMap. No API key, no billing account, no per-view charge, and no
 * third party being told which of Alline's users looked at which coordinate.
 *
 * That last point is why this is worth the work: a static-map API would mean
 * handing every shared position to a mapping company, which for an app whose
 * messages are end-to-end encrypted would be a strange place to stop caring.
 * Tiles are requested by tile index, not by "show me this person's location",
 * and only for the ones already on screen.
 *
 * OSM's tile policy expects a real User-Agent and modest, cached use — both
 * below. At serious scale this should move to a paid tile host or a self-hosted
 * renderer; the only thing that changes is TILE_URL.
 */
object MapTiles {

    private const val TILE = 256
    private const val TILE_URL = "https://tile.openstreetmap.org/%d/%d/%d.png"

    /** ~24 MB of tiles. Panning is not possible here, so this holds a lot of pins. */
    private val tileCache = object : LruCache<String, Bitmap>(24 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }

    /** Rendered previews, keyed by the request that produced them. */
    private val previewCache = object : LruCache<String, Bitmap>(16 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }

    /** Web-Mercator world pixel coordinates at this zoom. */
    private fun worldX(lon: Double, zoom: Int): Double =
        (lon + 180.0) / 360.0 * (1 shl zoom) * TILE

    private fun worldY(lat: Double, zoom: Int): Double {
        val rad = lat * PI / 180.0
        // asinh(tan(φ)) is the numerically stable form of ln(tan φ + sec φ).
        return (1.0 - asinh(tan(rad)) / PI) / 2.0 * (1 shl zoom) * TILE
    }

    private suspend fun tile(z: Int, x: Int, y: Int): Bitmap? {
        val key = "$z/$x/$y"
        tileCache.get(key)?.let { return it }
        return withContext(Dispatchers.IO) {
            runCatching {
                val req = Request.Builder()
                    .url(String.format(java.util.Locale.US, TILE_URL, z, x, y))
                    // OSM refuses generic agents, and rightly: an anonymous
                    // flood is indistinguishable from abuse.
                    .header("User-Agent", "AllineChat/1.0 (+https://allinechat.com)")
                    .build()
                NetworkModule.sharedOkHttp.newCall(req).execute().use { res ->
                    if (!res.isSuccessful) return@use null
                    val bytes = res.body?.bytes() ?: return@use null
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.also {
                        tileCache.put(key, it)
                    }
                }
            }.getOrNull()
        }
    }

    /**
     * A [widthPx] × [heightPx] image centred on the coordinate.
     *
     * Stitched from whichever tiles the crop actually covers rather than a
     * fixed grid, so a wide, short preview fetches a wide, short row instead of
     * a square of tiles it would throw most of away.
     */
    suspend fun preview(lat: Double, lon: Double, zoom: Int, widthPx: Int, heightPx: Int): Bitmap? {
        if (widthPx <= 0 || heightPx <= 0) return null
        val key = "%.5f,%.5f,%d,%d,%d".format(java.util.Locale.US, lat, lon, zoom, widthPx, heightPx)
        previewCache.get(key)?.let { return it }

        val cx = worldX(lon, zoom)
        val cy = worldY(lat, zoom)
        val left = cx - widthPx / 2.0
        val top = cy - heightPx / 2.0

        val x0 = floor(left / TILE).toInt()
        val x1 = floor((left + widthPx) / TILE).toInt()
        val y0 = floor(top / TILE).toInt()
        val y1 = floor((top + heightPx) / TILE).toInt()
        val max = (1 shl zoom) - 1

        val out = Bitmap.createBitmap(widthPx, heightPx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        var drewAnything = false

        for (ty in y0..y1) {
            if (ty < 0 || ty > max) continue
            for (tx in x0..x1) {
                // Wrap in x so a pin near the date line still renders.
                val wrapped = ((tx % (max + 1)) + (max + 1)) % (max + 1)
                val bmp = tile(zoom, wrapped, ty) ?: continue
                canvas.drawBitmap(
                    bmp,
                    (tx * TILE - left).toFloat(),
                    (ty * TILE - top).toFloat(),
                    null
                )
                drewAnything = true
            }
        }
        if (!drewAnything) return null
        previewCache.put(key, out)
        return out
    }
}

/**
 * The map itself. Renders a flat placeholder until the tiles arrive, so the
 * bubble never changes size — a card that resizes when its image loads makes
 * the whole list jump.
 */
@Composable
fun MapPreview(
    lat: Double,
    lon: Double,
    zoom: Int = 16,
    modifier: Modifier = Modifier
) {
    var bitmap by remember(lat, lon, zoom) { mutableStateOf<Bitmap?>(null) }
    var sizePx by remember { mutableStateOf(0 to 0) }

    LaunchedEffect(lat, lon, zoom, sizePx) {
        val (w, h) = sizePx
        if (w > 0 && h > 0) bitmap = MapTiles.preview(lat, lon, zoom, w, h)
    }

    Box(
        modifier = modifier
            .background(if (AppTheme.dark) Color(0xFF2A2E35) else Color(0xFFE8E6E1))
            .onSizeChanged { sizePx = it.width to it.height }
    ) {
        bitmap?.let {
            Image(
                bitmap = it.asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        }
    }
}
