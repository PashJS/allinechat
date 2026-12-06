package com.alline.chat

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** One guardian relationship, as the server reports it. */
@kotlinx.serialization.Serializable
data class FamilyMember(
    val parent: String = "",
    val child: String = "",
    val status: String = "",
    val requestedAt: Long = 0L,
    val acceptedAt: Long = 0L,
    val childName: String = "",
    val parentName: String = ""
)

/** Everything the signed-in account is party to, in both directions. */
@kotlinx.serialization.Serializable
data class FamilySummary(
    val children: List<FamilyMember> = emptyList(),
    val guardians: List<FamilyMember> = emptyList(),
    val pendingOutgoing: List<FamilyMember> = emptyList(),
    val pendingIncoming: List<FamilyMember> = emptyList()
)

/**
 * Client mirror of the parental-control links (Settings → Age Restrictions →
 * PARENTAL CONTROLS).
 *
 * Purely a cache of the server's answer — the server is the only authority on
 * who supervises whom. Held in Compose state so both the parent's list and the
 * child's pending-request prompt update the moment a socket event lands.
 */
object FamilyState {
    var summary by mutableStateOf(FamilySummary()); private set
    var loading by mutableStateOf(false); private set

    /** A request waiting on THIS account's accept, if any. */
    val incomingRequest: FamilyMember?
        get() = summary.pendingIncoming.firstOrNull()

    /** This account is supervised by someone. */
    val isSupervised: Boolean get() = summary.guardians.isNotEmpty()

    suspend fun refresh() {
        loading = true
        try {
            NetworkModule.familyLinks()?.let { summary = it }
        } finally {
            loading = false
        }
    }

    fun clear() { summary = FamilySummary() }
}
