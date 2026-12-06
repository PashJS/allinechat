package com.alline.chat

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.launch
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * Which conversations the user has archived or starred, per account.
 *
 * Archiving already existed in the inbox, but only as something the app
 * decided: "Archive read chats" collapses anything with no unread badge. That
 * is a rule, not a choice — there was no way to say "put THIS one away and
 * leave the rest alone". This store is the manual half, and the two compose:
 * a chat is archived if the user archived it, or the setting swept it there.
 *
 * Account-scoped, because these are opinions about someone's own inbox and the
 * app can hold several signed-in identities at once. Keyed by chat id rather
 * than username so a group, a secret chat and an ordinary DM with the same
 * person stay independent — which is exactly how the rest of the inbox keys
 * them.
 *
 * Held in Compose state so a menu tap re-sorts the list on the next frame with
 * no reload; SharedPreferences is only the durable copy.
 */
object ChatOrganizer {
    private const val PREFS = "alline_chat_organizer"

    private var prefs: SharedPreferences? = null
    private var account: String = ""

    var archived by mutableStateOf<Set<String>>(emptySet()); private set
    var favorites by mutableStateOf<Set<String>>(emptySet()); private set
    /** The user's own folders, in the order they appear after the built-in ones. */
    var folders by mutableStateOf<List<ChatFolder>>(emptyList()); private set

    /**
     * Point the store at one account's lists. Safe to call on every
     * composition of the inbox — re-reading the same account is a no-op, and
     * switching accounts swaps both sets.
     */
    @Synchronized
    fun init(context: Context, username: String) {
        val key = username.lowercase()
        if (prefs != null && account == key) return
        account = key
        val p = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs = p
        archived = read(p, keyArchived())
        favorites = read(p, keyFavorites())
        folders = readFolders(p)
        syncFolders()
    }

    // ── Folders sync with the account (server /me/folders) ─────────────────
    // The server copy wins once it exists. The first time an account syncs
    // (updatedAt 0), folders already made on this phone are uploaded instead,
    // so nothing anyone set up before syncing existed is lost. Every edit is
    // pushed; other devices get it live through the `folders` socket event.
    private val io = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO)

    private fun syncFolders() {
        val forAccount = account
        io.launch {
            val remote = NetworkModule.getChatFolders() ?: return@launch
            if (forAccount != account) return@launch
            if (remote.optLong("updatedAt") == 0L) {
                if (folders.isNotEmpty()) NetworkModule.putChatFolders(foldersJson(folders))
            } else {
                applyRemote(remote)
            }
        }
    }

    /** A `folders` payload ({folders:[…]}) from the server or the socket. */
    fun applyRemote(o: org.json.JSONObject) {
        val a = o.optJSONArray("folders") ?: return
        val list = parseFolders(a)
        folders = list
        prefs?.edit()?.putString(keyFolders(), a.toString())?.apply()
    }

    private fun foldersJson(value: List<ChatFolder>): org.json.JSONArray {
        val a = org.json.JSONArray()
        for (f in value) a.put(org.json.JSONObject().put("id", f.id).put("name", f.name).put("members", org.json.JSONArray(f.members.toList())))
        return a
    }

    private fun keyArchived() = "$account|archived"
    private fun keyFavorites() = "$account|favorites"
    private fun keyFolders() = "$account|folders"

    private fun readFolders(p: SharedPreferences): List<ChatFolder> = runCatching {
        parseFolders(org.json.JSONArray(p.getString(keyFolders(), "[]")))
    }.getOrDefault(emptyList())

    private fun parseFolders(a: org.json.JSONArray): List<ChatFolder> = runCatching {
        (0 until a.length()).mapNotNull { i ->
            val o = a.optJSONObject(i) ?: return@mapNotNull null
            val m = o.optJSONArray("members") ?: org.json.JSONArray()
            ChatFolder(
                id = o.optString("id").ifBlank { return@mapNotNull null },
                name = o.optString("name").ifBlank { "Folder" },
                members = (0 until m.length()).map { m.optString(it).lowercase() }.filter { it.isNotBlank() }.toSet(),
            )
        }
    }.getOrDefault(emptyList())

    private fun writeFolders(value: List<ChatFolder>) {
        folders = value
        val a = foldersJson(value)
        prefs?.edit()?.putString(keyFolders(), a.toString())?.apply()
        io.launch { NetworkModule.putChatFolders(a) }
    }

    /** A new folder of these contacts (usernames). Returns its id. */
    fun createFolder(name: String, members: Set<String>): String {
        val id = "f" + System.currentTimeMillis().toString(36)
        writeFolders(folders + ChatFolder(id, name.trim().take(MAX_FOLDER_NAME).ifBlank { "Folder" }, members.map { it.lowercase() }.toSet()))
        return id
    }

    fun renameFolder(id: String, name: String) {
        val clean = name.trim().take(MAX_FOLDER_NAME).ifBlank { return }
        writeFolders(folders.map { if (it.id == id) it.copy(name = clean) else it })
    }

    fun setFolderMembers(id: String, members: Set<String>) {
        writeFolders(folders.map { if (it.id == id) it.copy(members = members.map { m -> m.lowercase() }.toSet()) else it })
    }

    fun deleteFolder(id: String) = writeFolders(folders.filterNot { it.id == id })

    const val MAX_FOLDER_NAME = 24

    // Newline-joined rather than a StringSet: SharedPreferences hands back the
    // SAME mutable set instance it holds, so storing one directly in Compose
    // state would mutate the snapshot value in place and skip recomposition.
    private fun read(p: SharedPreferences, key: String): Set<String> =
        p.getString(key, "").orEmpty()
            .split('\n')
            .filter { it.isNotBlank() }
            .toSet()

    private fun write(key: String, value: Set<String>) {
        prefs?.edit()?.putString(key, value.joinToString("\n"))?.apply()
    }

    fun isArchived(chatId: String): Boolean = chatId in archived
    fun isFavorite(chatId: String): Boolean = chatId in favorites

    fun setArchived(chatId: String, value: Boolean) {
        if (chatId.isBlank()) return
        val next = if (value) archived + chatId else archived - chatId
        if (next == archived) return
        archived = next
        write(keyArchived(), next)
    }

    fun setFavorite(chatId: String, value: Boolean) {
        if (chatId.isBlank()) return
        val next = if (value) favorites + chatId else favorites - chatId
        if (next == favorites) return
        favorites = next
        write(keyFavorites(), next)
    }

    /** Drop a chat from both lists — used when the thread itself is deleted. */
    fun forget(chatId: String) {
        setArchived(chatId, false)
        setFavorite(chatId, false)
    }
}

/** A user-made chat folder: a name and the people whose 1:1 chats it shows. */
data class ChatFolder(val id: String, val name: String, val members: Set<String>)
