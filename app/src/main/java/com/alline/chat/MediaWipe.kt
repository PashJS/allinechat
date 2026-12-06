package com.alline.chat

import android.content.Context

/**
 * Tears local copies of chat media out of Coil's memory + disk caches when a
 * conversation is deleted. The chat itself is server-stored; this is the
 * client-side "make every pixel disappear" half of the delete flow — so even
 * if the URLs are still served somewhere, this device won't render them again
 * from a stale cache hit.
 *
 * Used by HomeScreen on local delete and by the chat_deleted socket listener
 * when the peer wipes both sides.
 */
object MediaWipe {

    /**
     * Every trace a deleted 1:1 conversation left on THIS device: the cached
     * messages (memory + disk), the media they referenced (Coil memory + disk),
     * and their decrypted text (E2E3 sealed store + E2E2 memo). After this,
     * a new message from the same person starts from nothing — exactly like
     * a first message from someone new.
     *
     * Reads the device's own copy, not the server's: by the time the peer's
     * device hears about a two-sided delete, the server has already wiped it.
     *
     * [chatId], when given, also clears a SECRET thread with that id (a secret
     * chat is cached separately from the ordinary one with the same person).
     */
    suspend fun wipeConversation(context: Context, account: String, peer: String, chatId: String? = null) {
        if (account.isBlank() || peer.isBlank()) return
        val held = ChatCache.forgetThread(context, account, ChatCache.threadKey(peer)) +
            (if (!chatId.isNullOrBlank()) ChatCache.forgetThread(context, account, ChatCache.threadKey(peer, secretChatId = chatId)) else emptyList())
        if (held.isEmpty()) return
        val texts = held.map { it.text }
        // Media URLs live inside the encrypted body: read them while the
        // decrypted text still exists, then forget the text.
        val urls = texts.flatMap { t -> urlsIn(E2E3Android.peekPlaintext(t) ?: t) }
        if (urls.isNotEmpty()) wipeUrls(context, urls)
        E2E3Android.forgetPlaintext(texts)
        E2EEncrypt.forgetPlaintext(texts)
    }

    /**
     * Parse one chat message body and return any [IMAGE]/[VIDEO]/[VOICE] URLs
     * embedded in it. Format mirrors the server-side parser in index.ts:
     *   [IMAGE]<url>|<wxh>|<caption?>
     *   [VIDEO]<videoUrl>|<thumbUrl>|<wxh>|<caption?>
     *   [VOICE]<url>|<durationMs>
     */
    fun urlsIn(text: String?): List<String> {
        if (text.isNullOrEmpty()) return emptyList()
        val parts: List<String>
        return when {
            text.startsWith("[IMAGE]") -> {
                parts = text.substring("[IMAGE]".length).split('|')
                listOfNotNull(parts.getOrNull(0)?.takeIf { it.isNotBlank() })
            }
            text.startsWith("[VIDEO]") -> {
                parts = text.substring("[VIDEO]".length).split('|')
                listOfNotNull(
                    parts.getOrNull(0)?.takeIf { it.isNotBlank() },
                    parts.getOrNull(1)?.takeIf { it.isNotBlank() }
                )
            }
            text.startsWith("[VOICE]") -> {
                parts = text.substring("[VOICE]".length).split('|')
                listOfNotNull(parts.getOrNull(0)?.takeIf { it.isNotBlank() })
            }
            else -> emptyList()
        }
    }

    /**
     * Drops every cache entry Coil holds for the given URLs — both the
     * decoded bitmap in the in-memory cache and the raw bytes on disk. Each
     * URL is invalidated under both its raw form and its absolute (server-
     * prefixed) form, since AsyncImage call sites in this codebase mix the
     * two: bubbles render from the absolute URL while uploaders sometimes
     * hand back a relative path.
     */
    fun wipeUrls(context: Context, urls: Collection<String>) {
        if (urls.isEmpty()) return
        val loader = coil.Coil.imageLoader(context)
        val memory = loader.memoryCache
        val disk = loader.diskCache
        for (raw in urls) {
            val candidates = setOf(raw, NetworkModule.absoluteUrl(raw))
            for (key in candidates) {
                if (key.isBlank()) continue
                runCatching { memory?.remove(coil.memory.MemoryCache.Key(key)) }
                runCatching { disk?.remove(key) }
            }
        }
    }
}
