package com.alline.chat

/**
 * Human-readable summaries of a message's raw text for places where a single line of
 * preview text needs to stand in for the rich content — chat list lastMessage, push and
 * local notifications, reply previews, etc.
 *
 * Encoded messages we recognize:
 *   - `[VOICE]<url>|<durationMs>|<waveform>` → "Voice message (m:ss)"
 *   - `[LOCATION]<lat>|<lon>|<label>` → "📍 Location"
 *   - `[CONTACT]<name>|<phone>|<username>` → "👤 Name"
 *
 * Call records are NOT handled here — the server writes them with readable
 * text ("Video call ended") plus a structured `callEvent` field, so a
 * preview of one already reads correctly as-is.
 */
object MessageDisplay {
    fun preview(raw: String): String {
        val text = RichText.plain(raw)
        // Safety net for any callsite that forgot to decrypt before us — we
        // never want a [E2E]<base64> blob to leak into a notification body
        // or inbox row. Real callers decrypt with the local private key and
        // pass the plaintext through; this only fires when decryption
        // wasn't possible (e.g. legacy code path or missing private key).
        if (text.startsWith("[E2E]")) return "Encrypted message"
        if (text.startsWith("[VOICE]")) {
            // url | durationMs | waveform. Splitting on the FIRST pipe and
            // parsing the rest as a number worked only while the payload had
            // two fields — the waveform made "1234|0357…" unparseable, so every
            // preview and reply quote printed 0:00.
            val parts = text.removePrefix("[VOICE]").split('|')
            val durationMs = parts.getOrNull(1)?.toLongOrNull() ?: 0L
            return "Voice message (${formatPreviewTime(durationMs)})"
        }
        // A group event's marker: "[EVENT]<id>|<title>".
        if (text.startsWith("[EVENT]")) return "📅 " + eventTitleOf(text)
        if (text.startsWith("[IMAGE]")) {
            val parts = text.removePrefix("[IMAGE]").split('|', limit = 3)
            val caption = parts.getOrNull(2)?.trim().orEmpty()
            return if (caption.isNotEmpty()) "📷 $caption" else "📷 Photo"
        }
        if (text.startsWith("[VIDEO]")) {
            val parts = text.removePrefix("[VIDEO]").split('|', limit = 4)
            val caption = parts.getOrNull(3)?.trim().orEmpty()
            return if (caption.isNotEmpty()) "🎬 $caption" else "🎬 Video"
        }
        SongShare.parse(text)?.let { song ->
            return "🎵 " + song.title + (if (song.artist.isNotBlank()) " · ${song.artist}" else "")
        }
        PlaylistShare.parse(text)?.let { info ->
            return "🎵 Playlist · ${info.tracks.size} song${if (info.tracks.size == 1) "" else "s"}"
        }
        LiveLocation.parse(text)?.let { info ->
            return if (info.label.isNotEmpty()) "📍 Live · ${info.label}" else "📍 Live location"
        }
        LocationShare.parse(text)?.let { info ->
            return if (info.label.isNotEmpty()) "📍 ${info.label}" else "📍 Location"
        }
        ContactShare.parse(text)?.let { info ->
            return "👤 ${info.name.ifBlank { info.phone }}"
        }
        if (text.startsWith("[FILE]")) {
            val parts = text.removePrefix("[FILE]").split('|', limit = 5)
            val name = parts.getOrNull(1)?.trim().orEmpty()
            val caption = parts.getOrNull(4)?.trim().orEmpty()
            val label = if (name.isNotEmpty()) "📄 $name" else "📄 File"
            return if (caption.isNotEmpty()) "$label — $caption" else label
        }
        return text
    }

    private fun formatPreviewTime(millis: Long): String {
        val totalSec = (millis / 1000).toInt()
        val mins = totalSec / 60
        val secs = totalSec % 60
        return "%d:%02d".format(mins, secs)
    }
}
