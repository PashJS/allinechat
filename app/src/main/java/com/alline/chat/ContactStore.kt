package com.alline.chat

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * A saved contact in the user's personal address book. Purely local (per-user
 * SharedPreferences) — a contact may point at an Alline account ([username]) so
 * it can be messaged, or just hold a [phone] number, plus an editable display
 * [name] and optional uploaded [avatar].
 */
@Serializable
data class Contact(
    val id: String,
    val name: String,
    val username: String = "",
    val phone: String = "",
    val avatar: String? = null,
    val favorite: Boolean = false
)

/**
 * Local contact book. Reactive via Compose snapshot state — mutating the list
 * recomposes the Contacts page live — and persisted per user in
 * SharedPreferences. Initialised from HomeScreen once the user is known.
 */
object ContactStore {
    private const val PREFS = "alline_contacts"
    private var prefs: SharedPreferences? = null
    private var key = "contacts"
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    /** The live contact list; observe from Compose. */
    var contacts by mutableStateOf<List<Contact>>(emptyList())
        private set

    fun init(context: Context, userId: String) {
        prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        key = "contacts_$userId"
        contacts = load()
    }

    private fun load(): List<Contact> {
        val raw = prefs?.getString(key, null) ?: return emptyList()
        return try { json.decodeFromString<List<Contact>>(raw) } catch (_: Exception) { emptyList() }
    }

    private fun persist() {
        prefs?.edit()?.putString(key, json.encodeToString(contacts))?.apply()
    }

    fun add(contact: Contact) {
        contacts = contacts + contact
        persist()
    }

    fun update(contact: Contact) {
        contacts = contacts.map { if (it.id == contact.id) contact else it }
        persist()
    }

    fun delete(id: String) {
        contacts = contacts.filterNot { it.id == id }
        persist()
    }

    fun toggleFavorite(id: String) {
        contacts = contacts.map { if (it.id == id) it.copy(favorite = !it.favorite) else it }
        persist()
    }

    fun newId(): String = "c_" + java.util.UUID.randomUUID().toString().replace("-", "").take(14)

    /**
     * The saved contact for an Alline username, or null if this person isn't in
     * the address book. Reading it from a composable subscribes to [contacts],
     * so renaming a contact relabels every chat showing them without a reload.
     */
    fun forUsername(username: String): Contact? {
        val u = username.trim().removePrefix("@").lowercase()
        if (u.isEmpty()) return null
        return contacts.firstOrNull { it.username.trim().removePrefix("@").lowercase() == u }
    }

    /**
     * What to call [username] on screen: the name from the user's own address
     * book when they've saved one, otherwise the username itself — the same
     * rule a phone applies to a caller ID.
     *
     * Display only. Chats, presence, unread counts and stories are all still
     * keyed by username, so this must never be fed back into that plumbing.
     */
    fun displayName(username: String): String =
        forUsername(username)?.name?.takeIf { it.isNotBlank() } ?: username

    /** A saved contact's photo, if we have one. Lets a screen show a face in
     *  frame one instead of waiting on a profile fetch to replace a letter. */
    fun avatarOf(username: String): String? =
        forUsername(username)?.avatar?.takeIf { it.isNotBlank() }
}
