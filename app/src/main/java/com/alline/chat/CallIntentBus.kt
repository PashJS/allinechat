package com.alline.chat

import kotlinx.coroutines.flow.MutableSharedFlow

/**
 * Tiny global bus for call-related intents flowing in from outside the activity (e.g.
 * notification taps, foreground-service actions).
 *
 * MainActivity emits when its intent carries an EXTRA_CALL_ACTION; MainApp collects and
 * applies the action to the call state. Using a SharedFlow instead of a plain state means
 * repeated Accept taps still fire — important if the user taps Accept twice quickly.
 */
object CallIntentBus {
    data class Event(
        val action: String,
        val peer: String,
        val kind: String = "video",
        /** Group calls: the group's chat id and name. */
        val chatId: String = "",
        val title: String = "",
    )
    val events = MutableSharedFlow<Event>(extraBufferCapacity = 4)
}
