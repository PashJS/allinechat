package com.alline.advice

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** One row in the inbox list — the shaped summary `/advice/staff/threads` returns. */
@Serializable
data class ThreadSummary(
    val id: String,
    val type: String,           // "support" | "appeal" | "report"
    val user: String,
    val subject: String,
    val category: String = "",
    val status: String,
    val createdAt: String,
    val updatedAt: String,
    val unreadForStaff: Boolean = false,
    val guestIp: String? = null,
    val lastFrom: String? = null,
    val lastText: String = "",
    val lastAt: String = "",
    val messageCount: Int = 0
) {
    val isGuest: Boolean get() = guestIp != null
}

@Serializable
data class Counts(val total: Int = 0, val unread: Int = 0)

@Serializable
data class ThreadListResponse(val threads: List<ThreadSummary> = emptyList(), val counts: Counts = Counts())

@Serializable
data class SupportMsg(val from: String, val author: String, val text: String, val at: String)

/** Full thread — what `/advice/staff/threads/:id` and the reply/status endpoints return. */
@Serializable
data class ThreadDetail(
    val id: String,
    val type: String,
    val user: String,
    val subject: String,
    val category: String = "",
    val status: String,
    val createdAt: String,
    val updatedAt: String,
    val unreadForStaff: Boolean = false,
    val unreadForUser: Boolean = false,
    val meta: JsonObject = JsonObject(emptyMap()),
    val messages: List<SupportMsg> = emptyList()
) {
    val guestIp: String? get() = meta["ip"]?.jsonPrimitive?.contentOrNull
    val isGuest: Boolean get() = guestIp != null
}

@Serializable
data class ThreadDetailResponse(val thread: ThreadDetail)

@Serializable
data class LoginResponse(val token: String? = null, val error: String? = null)

@Serializable
data class ErrorResponse(val error: String? = null)

val STATUS_OPTIONS = listOf("open", "pending", "resolved", "closed")
val TYPE_LABELS = mapOf("support" to "Ticket", "appeal" to "Appeal", "report" to "Report")
