package com.alline.chat

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Reads a shared image or video URI, uploads the bytes via NetworkModule, and
 * returns the matching chat-payload string ready to be emitted as a
 * `send_message` text:
 *
 *   image → `[IMAGE]<url>|<w>x<h>|`
 *   video → `[VIDEO]<videoUrl>|<thumbUrl>|<w>x<h>|`  (with the thumbnail
 *           extracted from the first frame so receivers see something
 *           before the mp4 streams in)
 *
 * Returns null if the read or any of the uploads fail. Caller is responsible
 * for clearing `ShareIntentBus` and surfacing a Toast.
 */
suspend fun uploadSharedMedia(
    context: Context,
    uri: Uri,
    mimeType: String
): String? = withContext(Dispatchers.IO) {
    val cr = context.contentResolver
    runCatching {
        // ─── VIDEO ───
        if (mimeType.startsWith("video/")) {
            val videoBytes = cr.openInputStream(uri)?.use { it.readBytes() }
                ?: return@runCatching null
            if (videoBytes.size > NetworkModule.MAX_UPLOAD_BYTES) return@runCatching null

            // Pull a first-frame thumbnail. If extraction fails we still try
            // to send the video — receivers will see a placeholder.
            val retriever = MediaMetadataRetriever()
            val (thumbBytes, w, h) = try {
                retriever.setDataSource(context, uri)
                val frame = retriever.getFrameAtTime(0L) ?: return@runCatching null
                val fw = frame.width.coerceAtLeast(1)
                val fh = frame.height.coerceAtLeast(1)
                val baos = java.io.ByteArrayOutputStream()
                frame.compress(Bitmap.CompressFormat.JPEG, 85, baos)
                Triple(baos.toByteArray(), fw, fh)
            } finally {
                runCatching { retriever.release() }
            }

            val thumbUrl = NetworkModule.uploadImage(thumbBytes, "image/jpeg")
                ?: return@runCatching null
            val videoUrl = NetworkModule.uploadVideo(videoBytes, mimeType)
                ?: return@runCatching null
            return@runCatching "[VIDEO]$videoUrl|$thumbUrl|${w}x${h}|"
        }

        // ─── IMAGE ───
        val bytes = cr.openInputStream(uri)?.use { it.readBytes() }
            ?: return@runCatching null
        if (bytes.size > NetworkModule.MAX_UPLOAD_BYTES) return@runCatching null
        val (w, h) = BitmapFactory.Options().apply {
            inJustDecodeBounds = true
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, this)
        }.let { it.outWidth.coerceAtLeast(1) to it.outHeight.coerceAtLeast(1) }
        val url = NetworkModule.uploadImage(bytes, mimeType.ifBlank { "image/jpeg" })
            ?: return@runCatching null
        "[IMAGE]$url|${w}x${h}|"
    }.getOrNull()
}
