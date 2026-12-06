package com.alline.chat

import android.content.Context

/**
 * Last known avatar and display name for a username.
 *
 * Exists to remove a specific flicker: every screen that shows a person started
 * with `avatarUrl = null`, drew the letter fallback, then fetched the profile
 * and swapped in the photo. Correct, and visibly wrong — a face that appears a
 * frame late reads as the app not knowing who it is talking to.
 *
 * Read synchronously so a screen can seed its state at FIRST composition. That
 * is only safe because the payload is tiny — two short strings per person, held
 * in memory after one load — unlike the message cache, which is measured in
 * megabytes and must stay off the main thread.
 *
 * Not account-scoped: a person's public avatar is the same picture whichever of
 * your identities is looking at them, and it is already public to anyone who can
 * see them in a chat list. Nothing private is stored here — only a URL that
 * still requires a bearer token to actually fetch.
 */
object ProfileCache {
    private const val PREFS = "alline_profile_cache"
    private const val MAX_ENTRIES = 500

    /** [banner] is "" when they have none, null when we haven't seen their profile. */
    private data class Entry(val avatar: String?, val name: String?, val banner: String? = null)

    private val memo = HashMap<String, Entry>()
    private var prefs: android.content.SharedPreferences? = null
    private var loaded = false

    @Synchronized
    fun init(context: Context) {
        if (loaded) return
        loaded = true
        val p = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs = p
        for ((k, v) in p.all) {
            val s = v as? String ?: continue
            // "avatar\u0001name\u0001banner" — a separator no URL or display name
            // contains. Older entries have no banner part: banner unknown.
            val parts = s.split('\u0001', limit = 3)
            memo[k] = Entry(
                parts.getOrNull(0)?.takeIf { it.isNotBlank() },
                parts.getOrNull(1)?.takeIf { it.isNotBlank() },
                parts.getOrNull(2)
            )
        }
    }

    private fun key(username: String) = username.lowercase()

    /** The photo we last saw for this person, or null. Safe in composition. */
    @Synchronized
    fun avatar(username: String): String? =
        if (username.isBlank()) null else memo[key(username)]?.avatar

    @Synchronized
    fun name(username: String): String? =
        if (username.isBlank()) null else memo[key(username)]?.name

    /** Their banner as last seen; null when they had none or we never saw it. */
    @Synchronized
    fun banner(username: String): String? =
        if (username.isBlank()) null else memo[key(username)]?.banner?.takeIf { it.isNotBlank() }

    /**
     * Record their banner from a full profile fetch. Unlike [put], null here
     * means "they have none": a removed banner must not linger.
     */
    @Synchronized
    fun putBanner(username: String, banner: String?) {
        if (username.isBlank()) return
        val k = key(username)
        val old = memo[k] ?: Entry(null, null)
        val merged = old.copy(banner = banner.orEmpty())
        if (merged == old) return
        memo[k] = merged
        save(k, merged)
    }

    private fun save(k: String, e: Entry) {
        prefs?.edit()?.putString(k, "${e.avatar.orEmpty()}\u0001${e.name.orEmpty()}\u0001${e.banner.orEmpty()}")?.apply()
    }

    /**
     * Record what we just learned.
     *
     * A null argument means "unknown", never "cleared" — a screen that fetched
     * only a name must not wipe a perfectly good avatar.
     */
    @Synchronized
    fun put(username: String, avatar: String? = null, name: String? = null) {
        if (username.isBlank()) return
        val k = key(username)
        val old = memo[k]
        val merged = Entry(
            avatar?.takeIf { it.isNotBlank() } ?: old?.avatar,
            name?.takeIf { it.isNotBlank() } ?: old?.name,
            old?.banner
        )
        if (merged == old) return
        memo[k] = merged
        // Bounded: a very long-lived install should not accumulate every
        // username it has ever rendered.
        if (memo.size > MAX_ENTRIES) {
            val drop = memo.keys.take(memo.size - MAX_ENTRIES)
            drop.forEach { memo.remove(it) }
            prefs?.edit()?.apply { drop.forEach { remove(it) } }?.apply()
        }
        save(k, merged)
    }

    /** Bulk-record from a list that already carries avatars — the inbox. */
    fun putAll(entries: List<Pair<String, String?>>) {
        for ((username, avatar) in entries) put(username, avatar = avatar)
    }

    @Synchronized
    fun clear() {
        memo.clear()
        prefs?.edit()?.clear()?.apply()
    }
}
