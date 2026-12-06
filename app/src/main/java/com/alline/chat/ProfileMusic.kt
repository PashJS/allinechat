package com.alline.chat

import android.content.Context
import android.media.MediaPlayer
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File

/** One track stored in the app's own storage. */
data class ProfileTrack(
    val id: String,
    val title: String,
    val artist: String,
    /** Absolute path of the audio inside the app's music directory. */
    val path: String,
    /** Absolute path of the extracted cover art, or null if the file had none. */
    val artPath: String? = null
) {
    val sizeBytes: Long get() = runCatching { File(path).length() }.getOrDefault(0L)
    val artFile: File? get() = artPath?.let { File(it) }?.takeIf { it.exists() }
}

/** One entry inside a shared-playlist message. */
data class SharedTrack(val title: String, val artist: String)

/**
 * Wire format for a shared playlist: `[PLAYLIST]<base64 json>`.
 *
 * Base64'd JSON rather than a delimited string because track titles routinely
 * contain the characters any delimiter would use. Only names travel — sharing
 * a playlist advertises what someone is listening to, it doesn't ship them
 * dozens of audio files.
 */
object PlaylistShare {
    private const val MARK = "[PLAYLIST]"

    fun encode(owner: String, tracks: List<ProfileTrack>): String {
        val arr = org.json.JSONArray()
        tracks.forEach {
            arr.put(org.json.JSONObject().apply { put("t", it.title); put("a", it.artist) })
        }
        val json = org.json.JSONObject().apply {
            put("owner", owner)
            put("tracks", arr)
        }.toString()
        val b64 = android.util.Base64.encodeToString(
            json.toByteArray(Charsets.UTF_8), android.util.Base64.NO_WRAP
        )
        return MARK + b64
    }

    data class Info(val owner: String, val tracks: List<SharedTrack>)

    fun parse(text: String): Info? {
        if (!text.startsWith(MARK)) return null
        return runCatching {
            val json = String(
                android.util.Base64.decode(text.removePrefix(MARK), android.util.Base64.NO_WRAP),
                Charsets.UTF_8
            )
            val o = org.json.JSONObject(json)
            val arr = o.optJSONArray("tracks") ?: org.json.JSONArray()
            Info(
                owner = o.optString("owner"),
                tracks = (0 until arr.length()).map { i ->
                    val t = arr.getJSONObject(i)
                    SharedTrack(t.optString("t"), t.optString("a"))
                }
            )
        }.getOrNull()
    }
}

/**
 * Profile music, split into two levels on purpose:
 *
 *  - [library] is everything the user has imported into the app's storage —
 *    their cloud music locker.
 *  - [playlist] is the subset chosen to show on their profile.
 *
 * Keeping them separate is what lets "add to playlist" browse an existing
 * library instead of forcing a trip to the device file picker every time.
 *
 * Playback is one shared [MediaPlayer]: profile music is background music for
 * a page, so there is never more than one stream.
 */
object ProfileMusic {
    private const val DIR = "profile_music"
    private const val PREFS = "profile_music_prefs"
    private const val KEY_LIBRARY = "library"
    private const val KEY_PLAYLIST = "playlist"
    private const val KEY_SELECTED = "selected"

    /** Everything in app storage. */
    val library = mutableStateListOf<ProfileTrack>()

    /** Track ids shown on the profile, in order. */
    val playlist = mutableStateListOf<String>()

    /** Resolved playlist entries, skipping ids whose file has gone. */
    val playlistTracks: List<ProfileTrack>
        get() = playlist.mapNotNull { id -> library.firstOrNull { it.id == id } }

    var selected by mutableStateOf<ProfileTrack?>(null)
        private set

    var playing by mutableStateOf(false)
        private set

    /**
     * Whether the now-playing bar is on screen. Deliberately NOT the same as
     * [playing]: pausing should leave the bar up so you can resume from it.
     * Only the bar's own close button takes it down.
     */
    var showNowPlaying by mutableStateOf(false)
        private set

    private var player: MediaPlayer? = null
    private var appContext: Context? = null

    fun init(context: Context) {
        if (appContext != null) return
        appContext = context.applicationContext
        load()
    }

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun musicDir(ctx: Context): File =
        File(ctx.filesDir, DIR).also { if (!it.exists()) it.mkdirs() }

    private fun load() {
        val ctx = appContext ?: return
        library.clear(); playlist.clear()
        runCatching {
            val arr = org.json.JSONArray(prefs(ctx).getString(KEY_LIBRARY, "[]"))
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val t = ProfileTrack(
                    id = o.optString("id"),
                    title = o.optString("title"),
                    artist = o.optString("artist"),
                    path = o.optString("path"),
                    artPath = o.optString("artPath").takeIf { it.isNotBlank() }
                )
                // Drop entries whose audio vanished (app data cleared, etc.)
                // rather than listing rows that can't play.
                if (File(t.path).exists()) library.add(t)
            }
        }
        runCatching {
            val arr = org.json.JSONArray(prefs(ctx).getString(KEY_PLAYLIST, "[]"))
            for (i in 0 until arr.length()) {
                val id = arr.optString(i)
                if (library.any { it.id == id }) playlist.add(id)
            }
        }
        val selId = prefs(ctx).getString(KEY_SELECTED, null)
        selected = library.firstOrNull { it.id == selId }
    }

    private fun persist() {
        val ctx = appContext ?: return
        val lib = org.json.JSONArray()
        library.forEach {
            lib.put(
                org.json.JSONObject().apply {
                    put("id", it.id); put("title", it.title)
                    put("artist", it.artist); put("path", it.path)
                    put("artPath", it.artPath ?: "")
                }
            )
        }
        val pl = org.json.JSONArray()
        playlist.forEach { pl.put(it) }
        prefs(ctx).edit()
            .putString(KEY_LIBRARY, lib.toString())
            .putString(KEY_PLAYLIST, pl.toString())
            .putString(KEY_SELECTED, selected?.id)
            .apply()
    }

    /**
     * Copies picked audio into app storage and adds it to the library.
     *
     * The copy is deliberate: a content:// URI from the system picker is only
     * valid for this process and can be revoked, so keeping the reference
     * alone would give a library that silently stops working later.
     */
    fun importFromDevice(context: Context, uri: Uri): ProfileTrack? {
        val ctx = appContext ?: context.applicationContext
        return runCatching {
            val id = java.util.UUID.randomUUID().toString()
            val dest = File(musicDir(ctx), "$id.audio")
            ctx.contentResolver.openInputStream(uri)?.use { input ->
                dest.outputStream().use { output -> input.copyTo(output) }
            } ?: return null

            val retriever = android.media.MediaMetadataRetriever()
            var title: String? = null
            var artist: String? = null
            var artPath: String? = null
            runCatching {
                retriever.setDataSource(dest.absolutePath)
                title = retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_TITLE)
                artist = retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_ARTIST)
                retriever.embeddedPicture?.let { bytes ->
                    val artFile = File(musicDir(ctx), "$id.art")
                    artFile.writeBytes(bytes)
                    artPath = artFile.absolutePath
                }
            }
            runCatching { retriever.release() }

            val track = ProfileTrack(
                id = id,
                title = title?.takeIf { it.isNotBlank() } ?: displayName(ctx, uri),
                artist = artist?.takeIf { it.isNotBlank() } ?: "Unknown artist",
                path = dest.absolutePath,
                artPath = artPath
            )
            library.add(track)
            persist()
            track
        }.getOrNull()
    }

    private fun displayName(ctx: Context, uri: Uri): String = runCatching {
        ctx.contentResolver.query(uri, null, null, null, null)?.use { c ->
            val idx = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
            if (idx >= 0 && c.moveToFirst()) c.getString(idx).substringBeforeLast('.') else null
        }
    }.getOrNull() ?: "Audio track"

    fun addToPlaylist(track: ProfileTrack) {
        if (playlist.none { it == track.id }) playlist.add(track.id)
        // Only auto-select when nothing is chosen yet — adding a second song
        // shouldn't silently change which one the profile shows.
        if (selected == null) selected = track
        persist()
    }

    fun removeFromPlaylist(track: ProfileTrack) {
        playlist.removeAll { it == track.id }
        if (selected?.id == track.id) {
            stop()
            selected = playlistTracks.firstOrNull()
        }
        persist()
    }

    /** Removes it from the library entirely, deleting the stored files. */
    fun deleteFromLibrary(track: ProfileTrack) {
        removeFromPlaylist(track)
        library.removeAll { it.id == track.id }
        runCatching { File(track.path).delete() }
        runCatching { track.artPath?.let { File(it).delete() } }
        persist()
    }

    fun select(track: ProfileTrack) {
        selected = track
        persist()
    }

    /** Remote URLs for tracks already published, so re-selecting doesn't re-upload. */
    private val publishedUrls = mutableMapOf<String, Pair<String, String?>>()

    /**
     * Uploads one track and returns it as the DTO viewers get, or null if the
     * upload failed. Cached by track id, so re-publishing an unchanged playlist
     * costs nothing.
     */
    private suspend fun publish(track: ProfileTrack): ProfileMusicDto? {
        val (url, artUrl) = publishedUrls[track.id] ?: run {
            val audio = runCatching { File(track.path).readBytes() }.getOrNull() ?: return null
            val u = NetworkModule.uploadFile(audio, "mp3") ?: return null
            val a = track.artFile?.let { art ->
                runCatching { NetworkModule.uploadImage(art.readBytes(), "image/jpeg") }.getOrNull()
            }
            publishedUrls[track.id] = u to a
            u to a
        }
        return ProfileMusicDto(track.title, track.artist, url, artUrl)
    }

    /**
     * Uploads the playlist and publishes it on the profile, so visitors see the
     * same list you do — plus whichever song is selected, which is the one their
     * profile pill shows. Best-effort: a failed upload leaves the music working
     * locally, it just isn't shown to anyone else.
     */
    suspend fun publishSelected(context: Context) {
        val tracks = playlistTracks
        val songs = tracks.mapNotNull { publish(it) }
        val current = selected?.let { sel -> publish(sel) }
        NetworkModule.updateProfile(
            profileMusic = current,
            profilePlaylist = songs
        )
    }

    /** Removes the music from the profile others see. */
    suspend fun unpublish() {
        NetworkModule.updateProfile(clearProfileMusic = true, profilePlaylist = emptyList())
    }

    fun play(track: ProfileTrack) {
        stop()
        selected = track
        persist()
        runCatching {
            player = MediaPlayer().apply {
                setDataSource(track.path)
                setOnCompletionListener {
                    this@ProfileMusic.playing = false
                    syncNotification()
                }
                prepare()
                start()
            }
            playing = true
            showNowPlaying = true
        }.onFailure { playing = false }
        syncNotification()
    }

    /** The now-playing bar's X: stops playback and takes the bar down, but
     *  leaves the track selected so it still shows as the profile song. */
    fun closeNowPlaying() {
        stop()
        showNowPlaying = false
        appContext?.let { ProfileMusicService.stop(it) }
    }

    /**
     * Mirrors the current state into the OS media notification. Called after
     * anything that changes what's playing, so the shade, the lock screen and
     * the in-app controls can't drift apart.
     */
    private fun syncNotification() {
        val ctx = appContext ?: return
        if (showNowPlaying && selected != null) ProfileMusicService.sync(ctx)
        else ProfileMusicService.stop(ctx)
    }

    fun togglePlayPause() {
        val p = player
        val sel = selected ?: return
        if (p == null) { play(sel); return }
        runCatching {
            if (p.isPlaying) { p.pause(); playing = false }
            else { p.start(); playing = true }
        }
        syncNotification()
    }

    fun stop() {
        runCatching { player?.stop() }
        runCatching { player?.release() }
        player = null
        playing = false
    }

    /** Playhead in ms, or 0 when nothing is loaded. Polled by the scrubber. */
    val positionMs: Int get() = runCatching { player?.currentPosition ?: 0 }.getOrDefault(0)

    /** Track length in ms, or 0 when nothing is loaded. */
    val durationMs: Int get() = runCatching { player?.duration ?: 0 }.getOrDefault(0)

    fun seekTo(ms: Int) {
        val p = player ?: return
        runCatching { p.seekTo(ms.coerceIn(0, p.duration)) }
        syncNotification()
    }

    /** Seek by [deltaMs], clamped to the track. Used by the ±10s buttons. */
    fun seekBy(deltaMs: Int) {
        val p = player ?: return
        runCatching {
            p.seekTo((p.currentPosition + deltaMs).coerceIn(0, p.duration))
        }
    }

    /** Step to the neighbouring playlist track, wrapping around. */
    fun step(forward: Boolean) {
        val list = playlistTracks
        if (list.isEmpty()) return
        val i = list.indexOfFirst { it.id == selected?.id }
        val next = when {
            i < 0 -> 0
            forward -> (i + 1) % list.size
            else -> (i - 1 + list.size) % list.size
        }
        play(list[next])
    }
}
