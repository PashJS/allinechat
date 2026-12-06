package com.alline.chat

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject

/**
 * Local-only persistence for the built-in Notes "contact". Notes never leave
 * the device — they live in SharedPreferences keyed by user.id, so each
 * logged-in account gets its own private notebook.
 *
 * Each Note has an explicit title + body. The chat-style "stream of bubbles"
 * model was replaced with a real notes-app model after the user asked for a
 * proper note editor inside the Notes contact.
 */
object NotesStore {
    const val NOTES_CHAT_ID = "notes"
    const val NOTES_CHAT_NAME = "Notes"

    /**
     * What an unnamed note used to be *stored* as. It isn't a default any more:
     * an unnamed note now persists a blank title and every display site resolves
     * it through `R.string.notes_untitled`, so the placeholder follows the app
     * language instead of being frozen in English at the moment of creation.
     * Kept only to migrate notes written before that change — see [list].
     */
    private const val LEGACY_UNTITLED = "Untitled Note"

    data class Note(
        val id: String,
        val title: String,
        val body: String,
        val createdAt: Long,
        val updatedAt: Long,
        // Free-floating emoji stickers placed on top of the note body. Each
        // entry carries its own translation/scale/rotation so the user can
        // arrange them with gestures.
        val emojis: List<EmojiSticker> = emptyList()
    )

    data class EmojiSticker(
        val id: String,
        val emoji: String,
        val x: Float,
        val y: Float,
        val scale: Float,
        val rotation: Float
    )

    // Compose-observable, per-user-id list. Reads recompose on update.
    private var byUser by mutableStateOf<Map<String, List<Note>>>(emptyMap())

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(
            "alline_notes",
            Context.MODE_PRIVATE
        )

    private fun key(userId: String) = "notes_v2_$userId"

    /** Loads from disk on first access. Subsequent reads serve from memory. */
    fun list(context: Context, userId: String): List<Note> {
        byUser[userId]?.let { return it }
        val raw = prefs(context).getString(key(userId), null)
        val parsed = if (raw == null) emptyList() else runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    val emojiArr = obj.optJSONArray("emojis")
                    val emojis = buildList {
                        if (emojiArr != null) {
                            for (j in 0 until emojiArr.length()) {
                                val eo = emojiArr.getJSONObject(j)
                                add(
                                    EmojiSticker(
                                        id = eo.optString("id"),
                                        emoji = eo.optString("emoji"),
                                        x = eo.optDouble("x", 0.0).toFloat(),
                                        y = eo.optDouble("y", 0.0).toFloat(),
                                        scale = eo.optDouble("scale", 1.0).toFloat(),
                                        rotation = eo.optDouble("rotation", 0.0).toFloat()
                                    )
                                )
                            }
                        }
                    }
                    add(
                        Note(
                            id = obj.optString("id"),
                            // Blank means "unnamed" — resolved to a translated
                            // placeholder at display time. Old notes that literally
                            // stored the English placeholder are folded into that.
                            title = obj.optString("title").let { if (it == LEGACY_UNTITLED) "" else it },
                            body = obj.optString("body"),
                            createdAt = obj.optLong("createdAt", 0L),
                            updatedAt = obj.optLong("updatedAt", obj.optLong("createdAt", 0L)),
                            emojis = emojis
                        )
                    )
                }
            }
        }.getOrElse { emptyList() }
        byUser = byUser + (userId to parsed)
        return parsed
    }

    /**
     * Persist a Note. If [note.id] matches an existing entry it's updated in
     * place; otherwise it's appended. Updated entries get bumped to the top
     * via the [updatedAt] timestamp the screen sorts by.
     */
    fun save(context: Context, userId: String, note: Note): Note {
        val now = System.currentTimeMillis()
        val current = list(context, userId)
        val effective = note.copy(updatedAt = now)
        val existingIdx = current.indexOfFirst { it.id == note.id }
        val updated = if (existingIdx >= 0) {
            current.toMutableList().also { it[existingIdx] = effective }
        } else {
            current + effective.copy(createdAt = now)
        }
        byUser = byUser + (userId to updated)
        persist(context, userId, updated)
        return effective
    }

    fun delete(context: Context, userId: String, noteId: String) {
        val current = list(context, userId)
        val updated = current.filterNot { it.id == noteId }
        byUser = byUser + (userId to updated)
        persist(context, userId, updated)
    }

    fun newDraft(): Note {
        val now = System.currentTimeMillis()
        return Note(
            id = "note-${System.nanoTime()}",
            title = "",
            body = "",
            createdAt = now,
            updatedAt = now
        )
    }

    /** Preview line shown in the chats inbox row for the Notes contact. */
    fun previewForInbox(context: Context, userId: String): String {
        val all = list(context, userId).sortedByDescending { it.updatedAt }
        val n = all.firstOrNull() ?: return context.getString(R.string.notes_no_new)
        val firstLine = n.body.lineSequence().firstOrNull().orEmpty().take(64)
        return if (firstLine.isNotBlank()) firstLine
        else n.title.ifBlank { context.getString(R.string.notes_untitled) }
    }

    private fun persist(context: Context, userId: String, notes: List<Note>) {
        val arr = JSONArray()
        notes.forEach { n ->
            val emojiArr = JSONArray()
            n.emojis.forEach { e ->
                emojiArr.put(JSONObject().apply {
                    put("id", e.id)
                    put("emoji", e.emoji)
                    put("x", e.x.toDouble())
                    put("y", e.y.toDouble())
                    put("scale", e.scale.toDouble())
                    put("rotation", e.rotation.toDouble())
                })
            }
            arr.put(JSONObject().apply {
                put("id", n.id)
                put("title", n.title)
                put("body", n.body)
                put("createdAt", n.createdAt)
                put("updatedAt", n.updatedAt)
                put("emojis", emojiArr)
            })
        }
        prefs(context).edit().putString(key(userId), arr.toString()).apply()
    }
}
