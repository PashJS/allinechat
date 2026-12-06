package com.alline.chat

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * The signed-in user's own avatar, live.
 *
 * `UserInfo.avatar` is a snapshot taken at LOGIN — it never changes again for
 * the life of the session, which is why the Your Story ring, the settings card
 * and every other place reading it kept showing the previous picture after an
 * upload. Everything that draws "my photo" reads this instead, and it's updated
 * the moment a new one is set.
 */
object MyProfileState {
    /** Null until seeded; call [avatarOr] rather than reading it raw. */
    var avatar by mutableStateOf<String?>(null)
        private set

    /**
     * The editable display name. Same problem as the avatar: `UserInfo` carries
     * a username, so anything falling back to it showed the handle until /me
     * arrived — and kept showing the OLD name after a rename.
     */
    var name by mutableStateOf<String?>(null)
        private set

    /**
     * Your banner. Persisted with the session, so a cold start draws it on the
     * first frame instead of waiting for /me. [bannerKnown] separates "no banner"
     * from "not loaded yet".
     */
    var banner by mutableStateOf<String?>(null)
        private set
    var bannerKnown by mutableStateOf(false)
        private set

    /** The banner to draw now: live, else what the session remembers. */
    fun bannerOr(fallback: String?): String? = if (bannerKnown) banner else fallback

    /** A banner was set, removed, or learned from /me. */
    fun setBanner(context: Context, url: String?) {
        banner = url
        bannerKnown = true
        val user = SessionManager.getUser(context) ?: return
        if (user.banner != url) SessionManager.saveUser(context, user.copy(banner = url))
    }

    /** The current photo, falling back to whatever the session was created with. */
    fun avatarOr(fallback: String?): String? = avatar ?: fallback

    /** The display name, falling back to the username when none is set. */
    fun nameOr(fallback: String): String = name?.takeIf { it.isNotBlank() } ?: fallback

    /**
     * A new photo was set. Persists into the session too, so a cold start shows
     * the new picture instead of falling back to the login-time snapshot.
     */
    fun set(context: Context, url: String?) {
        avatar = url
        val user = SessionManager.getUser(context) ?: return
        if (user.avatar != url) SessionManager.saveUser(context, user.copy(avatar = url))
    }

    /** A new display name was set — persisted for the same reason as the photo. */
    fun setName(context: Context, value: String?) {
        name = value
        val user = SessionManager.getUser(context) ?: return
        if (user.name != value) SessionManager.saveUser(context, user.copy(name = value))
    }

    fun clear() { avatar = null; name = null; banner = null; bannerKnown = false }
}
