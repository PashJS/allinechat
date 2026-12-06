package com.alline.chat

import android.app.Activity
import android.content.ContentValues
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.view.PixelCopy
import android.view.View
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume

/**
 * Capture the call screen — video and all — into the system gallery.
 *
 * The only reason this is not `view.draw(canvas)` is the video: WebRTC renders
 * into a SurfaceView, whose pixels live on a separate hardware layer that the
 * view hierarchy never sees. Drawing the hierarchy yields the chrome over a
 * black hole where the other person was. PixelCopy reads the composited window
 * instead, which is the only API that gets the frames.
 */
object CallScreenshot {

    /** Walks the ContextWrapper chain — a Compose context is rarely the Activity itself. */
    private fun Context.activity(): Activity? {
        var c: Context? = this
        while (c is ContextWrapper) {
            if (c is Activity) return c
            c = c.baseContext
        }
        return null
    }

    /**
     * Grabs the window and writes it to `Pictures/Alline`.
     *
     * Returns false rather than throwing: a screenshot failing is a "nothing
     * happened" for the user, never a reason to take the call down with it.
     */
    suspend fun capture(context: Context): Boolean {
        val activity = context.activity() ?: return false
        val window = activity.window ?: return false
        val decor: View = window.decorView
        if (decor.width <= 0 || decor.height <= 0) return false

        val bitmap = Bitmap.createBitmap(decor.width, decor.height, Bitmap.Config.ARGB_8888)
        val copied = suspendCancellableCoroutine { cont ->
            runCatching {
                PixelCopy.request(window, bitmap, { result ->
                    cont.resume(result == PixelCopy.SUCCESS)
                }, Handler(Looper.getMainLooper()))
            }.onFailure { cont.resume(false) }
        }
        if (!copied) { bitmap.recycle(); return false }

        return withContext(Dispatchers.IO) {
            runCatching {
                val resolver = context.contentResolver
                val collection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                } else {
                    MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                }
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, "alline_call_${System.currentTimeMillis()}.png")
                    put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/Alline")
                    }
                }
                val uri = resolver.insert(collection, values) ?: return@runCatching false
                resolver.openOutputStream(uri)?.use {
                    bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
                } ?: return@runCatching false
                true
            }.also { bitmap.recycle() }.getOrDefault(false)
        }
    }
}
