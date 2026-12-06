package com.alline.chat

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** One message in the support live chat. */
@kotlinx.serialization.Serializable
data class SupportChatMsg(
    val from: String = "",       // "user" | "staff"
    val author: String = "",
    val text: String = "",
    val at: String = ""
)

/** Shape returned by the support-chat endpoints (see NetworkModule). */
@kotlinx.serialization.Serializable
data class SupportChatDto(
    val id: String? = null,
    val status: String = "open",
    val unread: Boolean = false,
    val messages: List<SupportChatMsg> = emptyList()
)

/**
 * The chat-list "Alline Advice" row — same product the public advice.allinechat.com
 * site and the staff app talk to, reached here as an ordinary contact instead of
 * a separate settings page.
 *
 * There is exactly one ongoing conversation, found server-side by username, so
 * this store never has to remember a thread id — refresh() always resolves to
 * the same conversation no matter when or how often it's called.
 */
object SupportChatState {
    var thread by mutableStateOf(SupportChatDto()); private set
    var loading by mutableStateOf(false); private set

    val unread: Boolean get() = thread.unread

    suspend fun refresh() {
        loading = true
        NetworkModule.getSupportChat()?.let { thread = it }
        loading = false
    }

    /** Returns null on success, or an error message to show. */
    suspend fun send(text: String): String? {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return null
        val result = NetworkModule.sendSupportChat(trimmed) ?: return "Couldn't send. Check your connection."
        thread = result
        return null
    }

    fun clear() { thread = SupportChatDto() }

    // ── Chat-list preview ────────────────────────────────────────────────────

    fun previewText(): String {
        val last = thread.messages.lastOrNull() ?: return "Message our support team"
        val prefix = if (last.from == "staff") "" else "You: "
        return prefix + last.text
    }

    /** "3:45 PM" for the chat-list row, matching how real chats show their last-activity time. */
    fun previewTime(): String {
        val at = thread.messages.lastOrNull()?.at ?: return ""
        return runCatching {
            val instant = java.time.Instant.parse(at)
            java.time.format.DateTimeFormatter.ofPattern("h:mm a")
                .withZone(java.time.ZoneId.systemDefault())
                .format(instant)
        }.getOrDefault("")
    }
}

const val SUPPORT_CHAT_ID = "support"
const val SUPPORT_CHAT_NAME = "Alline Advice"
