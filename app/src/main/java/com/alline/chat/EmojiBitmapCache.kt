package com.alline.chat

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.text.TextPaint
import androidx.collection.LruCache
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield

/**
 * Process-wide cache of pre-rendered emoji bitmaps.
 *
 * Why this exists
 * ----------------
 * Drawing emojis through Compose's `Text` composable goes through
 * Compose's text-layout + EmojiCompat-fallback pipeline. On the
 * picker that's hundreds of draws per second during a fling, and on
 * low-end devices it dropped frames hard enough to crash. Rendering
 * each emoji into a Bitmap **once** via `Canvas.drawText` and then
 * drawing that bitmap into the cell via `drawImage` reduces the
 * per-frame cost to a single GPU blit — same path the system
 * emoji-picker uses internally.
 *
 * Cache key includes the pixel size so a screen-density change (or
 * rendering the same emoji at multiple sizes) doesn't collide. We
 * bound the cache to ~1000 entries — at ~14 KB per entry that caps
 * memory at well under 20 MB even worst case.
 */
object EmojiBitmapCache {

    private const val MAX_ENTRIES = 1024

    private val cache = LruCache<String, Bitmap>(MAX_ENTRIES)

    // One shared TextPaint — configured once, mutated for each render
    // (textSize differs by request). Allocating a fresh Paint per
    // emoji shows up in flamegraphs on slow devices.
    private val textPaint: TextPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        isAntiAlias = true
        isSubpixelText = true
        // Default typeface ships with the system emoji font on
        // minSdk 24+. EmojiCompat is also auto-initialised via App
        // Startup so the latest glyphs are available too.
        typeface = Typeface.DEFAULT
    }

    private val warmupScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    @Volatile private var warmJob: Job? = null

    // MARK: - Public

    /**
     * Look up a cached bitmap, or render it synchronously and cache
     * the result. Safe to call from the composition thread — a
     * single text-draw into a small bitmap takes ~1 ms on a low-end
     * ARM v7, well under a frame budget. Subsequent calls for the
     * same `(char, sizePx)` are an O(1) map lookup.
     */
    fun getOrRender(char: String, sizePx: Int): Bitmap {
        val key = keyFor(char, sizePx)
        cache[key]?.let { return it }
        val rendered = render(char, sizePx)
        cache.put(key, rendered)
        return rendered
    }

    /**
     * Render every entry in `chars` into the cache, in the
     * background, at the given pixel size. Cancels any previously
     * scheduled warm-up so we never have two warmers racing each
     * other. Cheap to call repeatedly — already-cached entries
     * short-circuit the inner render.
     *
     * The picker calls this in a `LaunchedEffect` on first compose
     * so that by the time the user finishes flicking through the
     * first viewport, the rest of the dataset is already drawn.
     */
    fun warm(chars: List<String>, sizePx: Int) {
        warmJob?.cancel()
        warmJob = warmupScope.launch {
            for (c in chars) {
                yield() // allow cancellation between items
                val key = keyFor(c, sizePx)
                if (cache[key] == null) {
                    cache.put(key, render(c, sizePx))
                }
            }
        }
    }

    // MARK: - Internal

    private fun keyFor(char: String, sizePx: Int): String = "$char@$sizePx"

    private fun render(char: String, sizePx: Int): Bitmap {
        val bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        textPaint.textSize = sizePx * 0.85f
        // Vertical-centre the glyph against the Paint's font
        // metrics — `drawText` uses the baseline as its y anchor.
        val fm = textPaint.fontMetrics
        val baseline = (sizePx - fm.descent - fm.ascent) / 2f
        canvas.drawText(char, sizePx / 2f, baseline, textPaint)
        return bitmap
    }
}
