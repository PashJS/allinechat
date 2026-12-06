package com.alline.chat

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** Moderation info pushed by the server ("banned" socket event / login 403). */
data class BanInfo(
    val type: String,        // ban | strict | delete
    val reason: String,
    val until: String?,      // ISO timestamp, or null for permanent
    val appealable: Boolean,
)

/**
 * When set, MainActivity shows [BannedScreen] over everything (like the
 * device-revoked gate). Cleared on logout.
 */
object BanState {
    var ban by mutableStateOf<BanInfo?>(null)
    fun clear() { ban = null }
}
