package com.alline.chat

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.File

/**
 * On-device cache of the inbox and of each thread's history, so the app opens
 * to real content instantly and stays readable with no network at all.
 *
 * ── What is stored, and why it is safe ──────────────────────────────────────
 * Messages are cached in their WIRE form — the same `[E2E2]…` envelope the
 * server holds — and decrypted for display exactly as an online message is.
 * Nothing here writes plaintext to disk. That is deliberate: the app already
 * refuses to persist a bearer token in the clear, and caching decrypted message
 * bodies would quietly undo the guarantee the encryption exists to make. A
 * device whose files are lifted yields no more than the server already holds,
 * and without this device's private key the cache is unreadable.
 *
 * ── Layout ──────────────────────────────────────────────────────────────────
 *   filesDir/chatcache/<account>/chats.json      the inbox
 *   filesDir/chatcache/<account>/t_<key>.json    one thread's tail
 *
 * Keyed per ACCOUNT because the app supports several signed in at once —
 * a single shared cache would show one account's inbox to another, which is
 * worse than having no cache.
 *
 * Files rather than SharedPreferences: prefs load their entire map into memory
 * on first touch, which is the wrong shape for thousands of messages.
 */
object ChatCache {

    /**
     * The identity of a thread, in one place.
     *
     * ChatScreen keys its state on this and the cache files are named from it,
     * so anything that wants to pre-warm a thread has to build it the SAME
     * way. Two hand-rolled copies would differ by an empty segment and the
     * warm-up would silently miss every thread while appearing to work.
     */
    fun threadKey(
        recipient: String,
        groupId: String? = null,
        secretChatId: String? = null,
        commentId: String? = null
    ): String = listOf(recipient, groupId.orEmpty(), secretChatId.orEmpty(), commentId.orEmpty())
        .joinToString("|")


    /**
     * Per-thread cap, in messages.
     *
     * 300 was the first guess and it was wrong by an order of magnitude: an
     * E2E envelope carries a wrapped key per device, so one message is
     * kilobytes rather than bytes, and a single busy thread measured 1.8 MB.
     * A count alone is the wrong unit for a budget — hence the byte ceiling
     * below, which is what actually bounds the cache.
     */
    private const val MAX_MESSAGES_PER_THREAD = 120

    /** Threads kept before the least-recently-written are dropped. */
    private const val MAX_THREADS = 60

    /**
     * Total bytes one account's cache may occupy.
     *
     * Enforced after every write by dropping whole threads, oldest first. The
     * inbox is never evicted — it is small, and it is the one thing that has to
     * be there offline for the app to feel like it still works.
     */
    private const val MAX_CACHE_BYTES = 48L * 1024 * 1024

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    /** Serialises writes so two coroutines cannot interleave on one file. */
    private val lock = Mutex()

    /**
     * Threads already read this process, newest-used last.
     *
     * The disk cache alone still costs an IO hop and a JSON parse before a
     * thread can paint, and that hop is exactly long enough to be seen. Holding
     * the decoded list in memory makes reopening a chat free, which is what
     * makes it feel instant rather than fast.
     *
     * Bounded, and holds the same encrypted wire objects as the files — this is
     * a speed layer, not a second copy of the data with different rules.
     */
    private const val MEMO_THREADS = 12
    private val memo = object : LinkedHashMap<String, List<Message>>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<Message>>?): Boolean =
            size > MEMO_THREADS
    }

    private fun memoKey(account: String, threadKey: String) = "${account.lowercase()}|${threadKey.lowercase()}"

    /**
     * The in-memory copy, or null. Safe to call from composition: it never
     * touches the disk, so it cannot stall a frame.
     */
    @Synchronized
    fun peekMessages(account: String, threadKey: String): List<Message>? =
        if (account.isBlank() || threadKey.isBlank()) null
        else memo[memoKey(account, threadKey)]

    @Synchronized
    private fun remember(account: String, threadKey: String, messages: List<Message>) {
        memo[memoKey(account, threadKey)] = messages
    }

    @Synchronized
    private fun forgetMemo(account: String, threadKey: String) {
        memo.remove(memoKey(account, threadKey))
    }

    /**
     * A conversation deleted for good: drop its cached tail from memory and
     * disk, and hand back what it held so the caller can wipe what those
     * messages left elsewhere (media, decrypted text).
     */
    suspend fun forgetThread(context: Context, account: String, threadKey: String): List<Message> = withContext(Dispatchers.IO) {
        if (account.isBlank() || threadKey.isBlank()) return@withContext emptyList()
        val f = threadFile(context.applicationContext, account, threadKey)
        val held = peekMessages(account, threadKey) ?: runCatching {
            if (f.exists()) json.decodeFromString(ListSerializer(Message.serializer()), f.readText()) else null
        }.getOrNull() ?: emptyList()
        forgetMemo(account, threadKey)
        runCatching { f.delete() }
        held
    }

    @Synchronized
    private fun forgetAccount(account: String) {
        val prefix = "${account.lowercase()}|"
        memo.keys.filter { it.startsWith(prefix) }.forEach { memo.remove(it) }
    }

    private fun root(context: Context) = File(context.filesDir, "chatcache")

    private fun accountDir(context: Context, account: String): File {
        // Usernames are user-controlled and end up in a path. Anything outside
        // this allowlist becomes '_', so no account name can ever escape the
        // cache directory with a "../".
        val safe = account.lowercase().map { if (it.isLetterOrDigit() || it == '.' || it == '-' || it == '_') it else '_' }
            .joinToString("")
            .take(64)
            .ifBlank { "anon" }
        return File(root(context), safe)
    }

    /** A stable, filesystem-safe name for a thread key. */
    private fun threadFile(context: Context, account: String, threadKey: String): File {
        val digest = java.security.MessageDigest.getInstance("SHA-256")
            .digest(threadKey.lowercase().toByteArray())
            .joinToString("") { "%02x".format(it) }
            .take(32)
        return File(accountDir(context, account), "t_$digest.json")
    }

    private fun writeAtomic(file: File, text: String) {
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, "${file.name}.tmp")
        tmp.writeText(text)
        // Rename over the target: a process killed mid-write leaves the old
        // cache intact rather than a truncated file that fails to parse.
        if (!tmp.renameTo(file)) {
            tmp.copyTo(file, overwrite = true)
            tmp.delete()
        }
    }

    // ── Inbox ───────────────────────────────────────────────────────────────

    fun saveChats(context: Context, account: String, chats: List<ChatPreview>) {
        if (account.isBlank()) return
        val app = context.applicationContext
        CoroutineScope(Dispatchers.IO).launch {
            lock.withLock {
                runCatching {
                    writeAtomic(
                        File(accountDir(app, account), "chats.json"),
                        json.encodeToString(ListSerializer(ChatPreview.serializer()), chats)
                    )
                }.onFailure { DebugState.log("Cache", "saveChats failed: ${it.message}") }
            }
        }
    }

    /**
     * The last known inbox, or null if this account has never cached one.
     *
     * suspend + Dispatchers.IO deliberately. These files reach a megabyte, and
     * reading one plus parsing its JSON on the main thread is a visible stall —
     * the UI freezes on open, which reads as "the messages disappeared" rather
     * than as loading. Making it suspend means a caller cannot accidentally do
     * that from composition.
     */
    suspend fun loadChats(context: Context, account: String): List<ChatPreview>? = withContext(Dispatchers.IO) {
        if (account.isBlank()) return@withContext null
        val f = File(accountDir(context.applicationContext, account), "chats.json")
        if (!f.exists()) return@withContext null
        runCatching {
            json.decodeFromString(ListSerializer(ChatPreview.serializer()), f.readText())
        }.onFailure {
            // A cache that will not parse is worse than none: delete it so the
            // next save starts clean instead of failing forever.
            DebugState.log("Cache", "loadChats corrupt, dropping: ${it.message}")
            runCatching { f.delete() }
        }.getOrNull()
    }

    // ── Threads ─────────────────────────────────────────────────────────────

    fun saveMessages(
        context: Context,
        account: String,
        threadKey: String,
        messages: List<Message>
    ) {
        if (account.isBlank() || threadKey.isBlank() || messages.isEmpty()) return
        val app = context.applicationContext
        // Keep the newest tail; older history is a server fetch away.
        val tail = if (messages.size > MAX_MESSAGES_PER_THREAD) {
            messages.takeLast(MAX_MESSAGES_PER_THREAD)
        } else messages
        // In memory immediately — the next open of this thread must not wait on
        // the write that is about to be queued.
        remember(account, threadKey, tail)
        CoroutineScope(Dispatchers.IO).launch {
            lock.withLock {
                runCatching {
                    writeAtomic(
                        threadFile(app, account, threadKey),
                        json.encodeToString(ListSerializer(Message.serializer()), tail)
                    )
                    evict(app, account)
                }.onFailure { DebugState.log("Cache", "saveMessages failed: ${it.message}") }
            }
        }
    }

    /** One thread's cached tail. Off the main thread, for the same reason as
     *  [loadChats] — a busy thread's file is close to a megabyte. */
    suspend fun loadMessages(context: Context, account: String, threadKey: String): List<Message>? = withContext(Dispatchers.IO) {
        if (account.isBlank() || threadKey.isBlank()) return@withContext null
        val f = threadFile(context.applicationContext, account, threadKey)
        if (!f.exists()) return@withContext null
        runCatching {
            json.decodeFromString(ListSerializer(Message.serializer()), f.readText())
        }.onFailure {
            DebugState.log("Cache", "loadMessages corrupt, dropping: ${it.message}")
            runCatching { f.delete() }
        }.getOrNull()?.also { remember(account, threadKey, it) }
    }

    /**
     * Keep the cache inside both budgets: thread count and total bytes.
     *
     * Evicts whole threads, least-recently-opened first — never a partial
     * thread, so what survives is always a complete, coherent conversation
     * rather than a gap in the middle of one.
     */
    private fun evict(context: Context, account: String) {
        val dir = accountDir(context, account)
        val files = (dir.listFiles { f -> f.name.startsWith("t_") } ?: return)
            .sortedBy { it.lastModified() }
            .toMutableList()

        while (files.size > MAX_THREADS) {
            runCatching { files.removeAt(0).delete() }
        }

        var total = files.sumOf { it.length() }
        while (total > MAX_CACHE_BYTES && files.isNotEmpty()) {
            val oldest = files.removeAt(0)
            total -= oldest.length()
            runCatching { oldest.delete() }
        }
    }

    // ── Lifecycle ───────────────────────────────────────────────────────────

    /** Sign-out. The cache belongs to the session that created it. */
    fun clearAccount(context: Context, account: String) {
        forgetAccount(account)
        runCatching { accountDir(context.applicationContext, account).deleteRecursively() }
    }

    /** Every account — a full local wipe. */
    fun clearAll(context: Context) {
        synchronized(this) { memo.clear() }
        runCatching { root(context.applicationContext).deleteRecursively() }
    }

    /**
     * Read the most recent threads into memory ahead of time.
     *
     * Called once the inbox is known, so the chats someone is most likely to
     * tap are already decoded before they tap one. Runs on IO and ignores
     * anything that is not cached yet.
     */
    fun warm(context: Context, account: String, threadKeys: List<String>) {
        if (account.isBlank() || threadKeys.isEmpty()) return
        val app = context.applicationContext
        CoroutineScope(Dispatchers.IO).launch {
            for (k in threadKeys.take(MEMO_THREADS)) {
                if (peekMessages(account, k) != null) continue
                runCatching { loadMessages(app, account, k) }
            }
        }
    }

    /** Bytes on disk, for the Storage settings page. */
    suspend fun sizeBytes(context: Context): Long = withContext(Dispatchers.IO) {
        runCatching {
            root(context.applicationContext).walkBottomUp().filter { it.isFile }.sumOf { it.length() }
        }.getOrDefault(0L)
    }
}
