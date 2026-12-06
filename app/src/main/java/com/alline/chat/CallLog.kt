package com.alline.chat

/**
 * A call's outcome, as recorded by the SERVER on the message it writes when
 * a call terminates (`callEvent` field on the message payload).
 *
 * This is metadata, not text. The server is the only thing that can set the
 * field, so a user typing "Video call ended" into the composer cannot make
 * their message render as a genuine call record - which a magic string in
 * the message body (the old "[CALL_LOG]" prefix) could not prevent.
 */
@kotlinx.serialization.Serializable
data class CallEvent(
    val outcome: Outcome,
    val isVideo: Boolean,
    val durationSec: Int,
    /** Lowercased username of whoever placed the call. */
    val caller: String
) {
    @kotlinx.serialization.Serializable
    enum class Outcome { NO_ANSWER, DECLINED, ENDED }

    companion object {
        fun fromJson(obj: org.json.JSONObject?): CallEvent? {
            if (obj == null) return null
            val outcome = when (obj.optString("outcome")) {
                "no_answer" -> Outcome.NO_ANSWER
                "declined" -> Outcome.DECLINED
                "ended" -> Outcome.ENDED
                else -> return null
            }
            return CallEvent(
                outcome = outcome,
                isVideo = obj.optBoolean("video", true),
                durationSec = obj.optInt("duration", 0),
                caller = obj.optString("caller", "")
            )
        }
    }
}
