package com.alline.chat

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf

/**
 * App-wide, Compose-observable index of "who has an active story" so a story
 * ring can be painted anywhere an avatar appears (chats, contacts, the inbox
 * stories row) from a single source of truth.
 *
 * Seen/unseen is tracked locally: we remember the newest story timestamp the
 * user has already viewed per author. If the server reports a newer story than
 * what we've seen, the ring shows bright; otherwise grey. Seen state is
 * persisted so it survives restarts (mirrors the web client's per-user seen map).
 */
object StoryFeedState {
    private const val PREFS = "alline_story_seen"

    // username(lowercase) -> feed entry (avatar, displayName, latestAt, count).
    private val entries = mutableStateMapOf<String, NetworkModule.StoryFeedEntry>()
    // username(lowercase) -> ISO timestamp the user has viewed up to (persisted).
    private val seenAt = mutableStateMapOf<String, String>()

    // The current user's own story status, for the "Your Story" cell.
    var myHasStory = mutableStateOf(false)
        private set
    var myLatestAt = mutableStateOf("")
        private set

    /** True while a story is uploading/publishing — the "Your Story" ring
     *  spins fast (Google-loader style) and settles when it lands. */
    val publishing = mutableStateOf(false)

    /** Screen bounds of each story circle in the inbox row (root coords),
     *  captured so the viewer can play its open/close scale animation from
     *  the exact circle that was tapped. */
    val cellBounds = mutableStateMapOf<String, androidx.compose.ui.geometry.Rect>()

    private var prefs: SharedPreferences? = null

    fun init(context: Context) {
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs = p
        seenAt.clear()
        for ((k, v) in p.all) {
            if (v is String) seenAt[k] = v
        }
    }

    private fun norm(username: String) = username.trim().lowercase()

    /** Does this user currently have an active story? */
    fun hasStory(username: String): Boolean = entries.containsKey(norm(username))

    /** True if the user has a story newer than what we've already viewed. */
    fun isUnseen(username: String): Boolean {
        val u = norm(username)
        val l = entries[u]?.latestAt ?: return false
        val s = seenAt[u] ?: return true
        return l > s
    }

    fun entryFor(username: String): NetworkModule.StoryFeedEntry? = entries[norm(username)]

    /** Mark this author's stories as seen up to their newest active story. */
    fun markSeen(username: String) {
        val l = entries[norm(username)]?.latestAt ?: return
        markSeen(username, l)
    }

    /** Mark seen up to a specific ISO timestamp (e.g. the newest story loaded). */
    fun markSeen(username: String, latestIso: String) {
        if (latestIso.isEmpty()) return
        val u = norm(username)
        val cur = seenAt[u]
        if (cur == null || latestIso > cur) {
            seenAt[u] = latestIso
            prefs?.edit()?.putString(u, latestIso)?.apply()
        }
    }

    /** Replace the feed from a server response. */
    fun apply(response: NetworkModule.StoryFeedResponse) {
        entries.clear()
        for (e in response.feed) {
            val u = norm(e.username)
            if (u.isNotEmpty() && e.latestAt.isNotEmpty()) entries[u] = e
        }
        myHasStory.value = response.me.hasStory
        myLatestAt.value = response.me.latestAt
    }

    /** Ordered authors with stories, unseen first, then most-recent first. */
    fun orderedAuthors(): List<NetworkModule.StoryFeedEntry> =
        entries.values.sortedWith(
            compareByDescending<NetworkModule.StoryFeedEntry> { isUnseen(it.username) }
                .thenByDescending { it.latestAt }
        )

    fun hasAny(): Boolean = entries.isNotEmpty()

    fun clear() {
        entries.clear()
    }
}
