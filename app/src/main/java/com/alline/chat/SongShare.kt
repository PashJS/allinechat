package com.alline.chat

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.alline.chat.miniapp.MiniAppMusic
import com.alline.chat.miniapp.rememberArtworkColors
import kotlinx.coroutines.delay
import org.json.JSONObject

/**
 * A song shared from Alline Music: a card in the chat — cover, title, artist,
 * a play button that plays the preview right there, and Open in Alline Music.
 *
 * Rides the tagged-text contract like [PlaylistShare] and [ContactShare]
 * (`[SONG]<base64 json>`), so it is end-to-end encrypted, forwards, replies and
 * deletes like any message, with no server change.
 *
 * The card is sent by someone else, so nothing in it is trusted: every link is
 * checked against Apple's own hosts before it is shown, played or opened.
 */
object SongShare {
    private const val MARK = "[SONG]"
    const val MUSIC_APP_ID = "com.alline.music"

    data class Song(
        val id: String,
        val title: String,
        val artist: String,
        val album: String,
        val artwork: String,
        val preview: String?,
        val url: String,
        val durationMs: Long,
        val explicit: Boolean,
    ) {
        /** The AllineSong shape the player and Alline Music take. */
        fun toJson(): JSONObject = JSONObject().apply {
            put("id", id); put("title", title); put("artist", artist); put("album", album)
            put("artwork", artwork); put("preview", preview ?: JSONObject.NULL); put("url", url)
            put("durationMs", durationMs); put("explicit", explicit); put("year", "")
        }
    }

    private fun appleImage(url: String): Boolean = runCatching {
        val u = android.net.Uri.parse(url)
        u.scheme == "https" && u.host.orEmpty().endsWith(".mzstatic.com")
    }.getOrDefault(false)

    /** From an AllineSong (a Mini App's Chat.share, or the wire), checked; null if it isn't one. */
    fun from(o: JSONObject?): Song? {
        o ?: return null
        val id = o.optString("id").trim().take(64)
        val title = o.optString("title").trim().take(200)
        if (id.isEmpty() || title.isEmpty()) return null
        val artwork = o.optString("artwork").takeIf { appleImage(it) }.orEmpty()
        val preview = o.optString("preview").takeIf { MiniAppMusic.isApplePreview(it) }
        val url = o.optString("url").takeIf { MiniAppMusic.isApplePage(it) }.orEmpty()
        return Song(
            id = id,
            title = title,
            artist = o.optString("artist").trim().take(200),
            album = o.optString("album").trim().take(200),
            artwork = artwork,
            preview = preview,
            url = url,
            durationMs = o.optLong("durationMs").coerceIn(0, 24 * 3_600_000L),
            explicit = o.optBoolean("explicit"),
        )
    }

    fun encode(song: Song): String {
        val json = song.toJson().apply { remove("year") }.toString()
        return MARK + android.util.Base64.encodeToString(json.toByteArray(Charsets.UTF_8), android.util.Base64.NO_WRAP)
    }

    fun parse(text: String): Song? {
        if (!text.startsWith(MARK)) return null
        return runCatching {
            val json = String(android.util.Base64.decode(text.removePrefix(MARK).trim(), android.util.Base64.NO_WRAP), Charsets.UTF_8)
            from(JSONObject(json))
        }.getOrNull()
    }
}

/**
 * Open a Mini App from elsewhere (a song card in a chat), optionally on a song.
 * HomeScreen owns the Mini App layer and picks the request up.
 */
object MiniAppLaunch {
    data class Request(val appId: String, val song: JSONObject?)
    var request by mutableStateOf<Request?>(null)
}

/** Play / pause a shared song's preview from its card. */
private fun toggleCard(song: SongShare.Song) {
    val st = MiniAppMusic.state
    if (st.song?.optString("id") == song.id) {
        if (st.playing) MiniAppMusic.pause() else MiniAppMusic.resume()
        return
    }
    runCatching { MiniAppMusic.play(song.toJson(), null) { } }
}

@Composable
fun SongMessageBubble(song: SongShare.Song, isFromMe: Boolean) {
    val colors = rememberArtworkColors(song.artwork.ifBlank { null })
    val base = Color(0xFF2C2C2E)
    val c0 by animateColorAsState(colors?.getOrNull(0) ?: base, tween(500), label = "song0")
    val c1 by animateColorAsState(colors?.getOrNull(1) ?: base, tween(500), label = "song1")
    val c2 by animateColorAsState(colors?.getOrNull(2) ?: base, tween(500), label = "song2")

    val st = MiniAppMusic.state
    val current = st.song?.optString("id") == song.id
    val playing = current && st.playing
    var progress by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(current, st.playing) {
        if (!current) { progress = 0f; return@LaunchedEffect }
        while (true) { progress = MiniAppMusic.progress(); delay(200) }
    }
    val smooth by animateFloatAsState(progress, tween(200), label = "songProgress")

    Column(
        modifier = Modifier
            .width(264.dp)
            .clip(RoundedCornerShape(22.dp))
            .background(Brush.linearGradient(listOf(c0, c1, c2)))
    ) {
        Row(
            modifier = Modifier.padding(start = 10.dp, end = 12.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            AsyncImage(
                model = song.artwork.ifBlank { null },
                contentDescription = null,
                modifier = Modifier.size(64.dp).clip(RoundedCornerShape(12.dp)).background(Color.White.copy(alpha = 0.12f))
            )
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    song.title, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
                    fontFamily = SFFontFamily, maxLines = 2, overflow = TextOverflow.Ellipsis, lineHeight = 19.sp
                )
                Text(
                    song.artist, color = Color.White.copy(alpha = 0.7f), fontSize = 13.sp,
                    fontFamily = SFFontFamily, maxLines = 1, overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(Modifier.width(8.dp))
            CardPlayButton(playing = playing, enabled = song.preview != null) { toggleCard(song) }
        }
        // The preview's progress, while this one plays.
        AnimatedVisibility(visible = current, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
            Box(
                Modifier
                    .padding(horizontal = 12.dp)
                    .padding(bottom = 10.dp)
                    .fillMaxWidth()
                    .height(3.dp)
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.22f))
            ) {
                Box(Modifier.fillMaxWidth(smooth).fillMaxHeight().background(Color.White))
            }
        }
        Box(Modifier.fillMaxWidth().height(0.5.dp).background(Color.White.copy(alpha = 0.16f)))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable {
                    MiniAppLaunch.request = MiniAppLaunch.Request(SongShare.MUSIC_APP_ID, song.toJson())
                }
                .padding(horizontal = 12.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            AsyncImage(
                model = "file:///android_asset/miniapps/media/music.png",
                contentDescription = null,
                modifier = Modifier.size(18.dp).clip(RoundedCornerShape(5.dp))
            )
            Spacer(Modifier.width(7.dp))
            Text("Alline Music", color = Color.White.copy(alpha = 0.75f), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, fontFamily = SFFontFamily)
            Spacer(Modifier.weight(1f))
            Text("Open", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold, fontFamily = SFFontFamily)
            Icon(SFIcons.ChevronRight, null, tint = Color.White, modifier = Modifier.padding(start = 2.dp).size(12.dp))
        }
    }
}

/** A white disc with the play / pause glyph, springing when pressed. */
@Composable
private fun CardPlayButton(playing: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val press = remember { MutableInteractionSource() }
    val pressed by press.collectIsPressedAsState()
    val scale by animateFloatAsState(
        if (pressed) 0.84f else 1f,
        spring(dampingRatio = 0.45f, stiffness = Spring.StiffnessMedium),
        label = "cardPlayPress"
    )
    Box(
        modifier = Modifier
            .size(42.dp)
            .graphicsLayer { scaleX = scale; scaleY = scale; alpha = if (enabled) 1f else 0.4f }
            .clip(CircleShape)
            .background(Color.White)
            .clickable(interactionSource = press, indication = null, enabled = enabled, onClick = onClick)
            .semantics { contentDescription = if (playing) "Pause" else "Play" },
        contentAlignment = Alignment.Center
    ) {
        AnimatedContent(
            targetState = playing,
            transitionSpec = {
                (scaleIn(spring(dampingRatio = 0.5f), initialScale = 0.4f) + fadeIn(tween(120))) togetherWith
                    (scaleOut(tween(120), targetScale = 0.4f) + fadeOut(tween(100)))
            },
            label = "cardPlayIcon"
        ) { on ->
            Icon(
                if (on) SFIcons.PauseFill else SFIcons.PlayFill, null,
                tint = Color(0xFF1C1C1E),
                modifier = Modifier.size(20.dp).padding(start = if (on) 0.dp else 2.dp)
            )
        }
    }
}
