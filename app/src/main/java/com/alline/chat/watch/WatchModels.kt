package com.alline.chat.watch

import org.json.JSONArray
import org.json.JSONObject

/*
 * WatchTogether wire models. Mirrors server/src/watch.ts — the server is the
 * single source of truth for what is playing and where the host is in it.
 */

/** What is being watched. `src` is a media URL (native) or an 11-char id (youtube). */
data class WatchMedia(
    val type: String,
    val src: String,
    val title: String,
    val poster: String? = null,
    val page: String? = null,
    val duration: Double? = null,
) {
    val isYouTube get() = type == "youtube"

    fun toJson(): JSONObject = JSONObject().apply {
        put("type", type); put("src", src); put("title", title)
        poster?.let { put("poster", it) }
        page?.let { put("page", it) }
        duration?.let { put("duration", it) }
    }

    companion object {
        fun from(o: JSONObject?): WatchMedia? {
            if (o == null) return null
            val type = o.optString("type").takeIf { it == "native" || it == "youtube" } ?: return null
            val src = o.optString("src").takeIf { it.isNotBlank() } ?: return null
            return WatchMedia(
                type = type,
                src = src,
                title = o.optString("title").ifBlank { "Video" },
                poster = o.optString("poster").takeIf { it.startsWith("http") },
                page = o.optString("page").takeIf { it.startsWith("http") },
                duration = o.optDouble("duration").takeIf { !it.isNaN() && it > 0 },
            )
        }
    }
}

/**
 * The host's playback record: `pos` seconds was true at server time `at`.
 * Where the host is NOW is computed, never sent — see [positionAt].
 */
data class Playback(val playing: Boolean, val pos: Double, val at: Long, val rate: Double = 1.0) {
    fun positionAt(serverNow: Long, duration: Double? = null): Double {
        var p = pos + if (playing) maxOf(0L, serverNow - at) / 1000.0 * rate else 0.0
        if (p < 0) p = 0.0
        if (duration != null && duration > 0 && p > duration) p = duration
        return p
    }

    companion object {
        fun from(o: JSONObject?): Playback? {
            if (o == null) return null
            return Playback(
                playing = o.optBoolean("playing", false),
                pos = o.optDouble("pos", 0.0).let { if (it.isNaN()) 0.0 else it },
                at = o.optLong("at", 0L),
                rate = o.optDouble("rate", 1.0).let { if (it.isNaN() || it <= 0) 1.0 else it },
            )
        }
    }
}

data class WatchMember(val user: String, val role: String, val online: Boolean, val hostMuted: Boolean) {
    val isHost get() = role == "host"
}

data class WatchInvite(val user: String, val state: String)

data class VoiceCreds(val url: String, val token: String)

/** Everything a member needs to (re)build their view of a session. */
data class SessionSnapshot(
    val id: String,
    val host: String,
    val media: WatchMedia,
    val playback: Playback,
    val members: List<WatchMember>,
    val invites: List<WatchInvite>,
    val serverNow: Long,
    /** What plays after [media], in order. */
    val queue: List<WatchMedia> = emptyList(),
    /** False while everyone is in the lobby; the host's Start flips it. */
    val started: Boolean = true,
) {
    companion object {
        fun from(o: JSONObject?): SessionSnapshot? {
            if (o == null) return null
            val media = WatchMedia.from(o.optJSONObject("media")) ?: return null
            val playback = Playback.from(o.optJSONObject("playback")) ?: return null
            return SessionSnapshot(
                id = o.optString("id").ifBlank { return null },
                host = o.optString("host").lowercase(),
                media = media,
                playback = playback,
                members = membersFrom(o.optJSONArray("members")),
                invites = invitesFrom(o.optJSONArray("invites")),
                serverNow = o.optLong("serverNow", System.currentTimeMillis()),
                queue = queueFrom(o.optJSONArray("queue")),
                // Servers without a lobby never send it: those sessions are already playing.
                started = o.optBoolean("started", true),
            )
        }

        fun queueFrom(a: JSONArray?): List<WatchMedia> = buildList {
            if (a == null) return@buildList
            for (i in 0 until a.length()) WatchMedia.from(a.optJSONObject(i))?.let { add(it) }
        }

        fun membersFrom(a: JSONArray?): List<WatchMember> = buildList {
            if (a == null) return@buildList
            for (i in 0 until a.length()) {
                val m = a.optJSONObject(i) ?: continue
                val user = m.optString("user").lowercase().ifBlank { continue }
                add(WatchMember(user, m.optString("role", "guest"), m.optBoolean("online", true), m.optBoolean("hostMuted", false)))
            }
        }

        fun invitesFrom(a: JSONArray?): List<WatchInvite> = buildList {
            if (a == null) return@buildList
            for (i in 0 until a.length()) {
                val m = a.optJSONObject(i) ?: continue
                val user = m.optString("user").lowercase().ifBlank { continue }
                add(WatchInvite(user, m.optString("state")))
            }
        }
    }
}

fun voiceFrom(o: JSONObject?): VoiceCreds? {
    if (o == null) return null
    val url = o.optString("url"); val token = o.optString("token")
    return if (url.startsWith("ws") && token.isNotBlank()) VoiceCreds(url, token) else null
}

/** "1:05" / "1:02:05". */
fun formatClock(seconds: Double): String {
    val t = if (seconds.isNaN() || seconds < 0) 0L else seconds.toLong()
    val h = t / 3600; val m = (t % 3600) / 60; val s = t % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}
