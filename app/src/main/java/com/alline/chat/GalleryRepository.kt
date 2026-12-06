package com.alline.chat

import android.content.ContentResolver
import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Bare-minimum gallery reader: returns recent media (photos + videos) from the device's
 * MediaStore.
 *
 * On Android 10+ the legacy "ORDER BY … LIMIT n" SQL trick stops working — the system
 * rejects it as untrusted — so we pass the sort/limit via a Bundle. That was the silent
 * cause of the picker showing zero items even with permission granted.
 */
data class GalleryItem(
    val uri: Uri,
    val dateAddedSec: Long,
    val mimeType: String,
    val isVideo: Boolean,
    val durationMs: Long = 0L
)

object GalleryRepository {
    suspend fun recentMedia(context: Context, limit: Int = 10_000): List<GalleryItem> =
        withContext(Dispatchers.IO) {
            val out = ArrayList<GalleryItem>(limit)
            out += query(
                context.contentResolver,
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                limit,
                isVideo = false
            )
            out += query(
                context.contentResolver,
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                limit,
                isVideo = true
            )
            // Merge the two streams and keep only the newest `limit`.
            out.sortedByDescending { it.dateAddedSec }.take(limit)
        }

    private fun query(
        cr: ContentResolver,
        baseUri: Uri,
        limit: Int,
        isVideo: Boolean
    ): List<GalleryItem> {
        val projection = if (isVideo) arrayOf(
            MediaStore.Video.Media._ID,
            MediaStore.Video.Media.DATE_ADDED,
            MediaStore.Video.Media.MIME_TYPE,
            MediaStore.Video.Media.DURATION
        ) else arrayOf(
            MediaStore.Images.Media._ID,
            MediaStore.Images.Media.DATE_ADDED,
            MediaStore.Images.Media.MIME_TYPE
        )
        return try {
            val cursor = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val args = Bundle().apply {
                    putStringArray(
                        ContentResolver.QUERY_ARG_SORT_COLUMNS,
                        arrayOf(if (isVideo) MediaStore.Video.Media.DATE_ADDED else MediaStore.Images.Media.DATE_ADDED)
                    )
                    putInt(
                        ContentResolver.QUERY_ARG_SORT_DIRECTION,
                        ContentResolver.QUERY_SORT_DIRECTION_DESCENDING
                    )
                    putInt(ContentResolver.QUERY_ARG_LIMIT, limit)
                }
                cr.query(baseUri, projection, args, null)
            } else {
                cr.query(
                    baseUri,
                    projection,
                    null,
                    null,
                    "${if (isVideo) MediaStore.Video.Media.DATE_ADDED else MediaStore.Images.Media.DATE_ADDED} DESC"
                )
            } ?: return emptyList()

            cursor.use { c ->
                val idCol = c.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
                val dateCol = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_ADDED)
                val mimeCol = c.getColumnIndexOrThrow(MediaStore.MediaColumns.MIME_TYPE)
                val durationCol = if (isVideo) c.getColumnIndex(MediaStore.Video.Media.DURATION) else -1
                val items = mutableListOf<GalleryItem>()
                var rows = 0
                while (c.moveToNext() && rows < limit) {
                    val id = c.getLong(idCol)
                    items += GalleryItem(
                        uri = ContentUris.withAppendedId(baseUri, id),
                        dateAddedSec = c.getLong(dateCol),
                        mimeType = c.getString(mimeCol) ?: if (isVideo) "video/mp4" else "image/jpeg",
                        isVideo = isVideo,
                        durationMs = if (durationCol >= 0) c.getLong(durationCol) else 0L
                    )
                    rows++
                }
                items
            }
        } catch (_: Throwable) {
            emptyList()
        }
    }
}
