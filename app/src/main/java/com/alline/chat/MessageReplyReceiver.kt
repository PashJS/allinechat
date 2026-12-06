package com.alline.chat

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.RemoteInput
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Reply to a message straight from the notification shade.
 *
 * The send goes through [NetworkModule.sendMessageTo] — the same choke point as
 * every other send path, so a reply typed from the lock screen is encrypted for
 * the recipient's devices exactly like one typed in the chat. There is no
 * plaintext shortcut here.
 *
 * Two things this has to get right that a naive version gets wrong:
 *
 *  1. A BroadcastReceiver is dead the moment `onReceive` returns, so the send
 *     is wrapped in `goAsync()` and given a hard timeout. Without that the
 *     process can be killed mid-encrypt and the reply vanishes with no trace.
 *  2. The notification must be updated either way. Android dismisses the inline
 *     reply UI as soon as the PendingIntent fires, so if we say nothing the
 *     user is left staring at a notification that looks like nothing happened.
 *     Success appends the reply to the thread; failure says so and keeps the
 *     text so it is not lost.
 */
class MessageReplyReceiver : BroadcastReceiver() {

    companion object {
        const val ACTION_REPLY = "com.alline.chat.ACTION_NOTIF_REPLY"
        const val ACTION_MARK_READ = "com.alline.chat.ACTION_NOTIF_MARK_READ"
        const val EXTRA_SENDER = "sender"
        const val KEY_REPLY_TEXT = "key_reply_text"

        /** How long the whole send may take before we call it failed. */
        private const val SEND_TIMEOUT_MS = 12_000L
    }

    override fun onReceive(context: Context, intent: Intent) {
        val sender = intent.getStringExtra(EXTRA_SENDER)?.takeIf { it.isNotBlank() } ?: return

        if (intent.action == ACTION_MARK_READ) {
            Notifications.clearConversation(context, sender)
            return
        }
        if (intent.action != ACTION_REPLY) return

        val text = RemoteInput.getResultsFromIntent(intent)
            ?.getCharSequence(KEY_REPLY_TEXT)?.toString()?.trim().orEmpty()
        if (text.isEmpty()) return

        // Show it immediately as pending. The send may take a second or two on a
        // cold socket, and a reply that appears only after the round trip feels
        // broken even when it works.
        Notifications.appendOutgoing(context, sender, text, pending = true)

        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            var ok = false
            try {
                ok = withTimeoutOrNull(SEND_TIMEOUT_MS) { send(context, sender, text) } == true
            } catch (e: Throwable) {
                DebugState.log("NotifReply", "send threw: ${e.message}")
            } finally {
                Notifications.settleOutgoing(context, sender, text, ok)
                pending.finish()
            }
        }
    }

    private suspend fun send(context: Context, sender: String, text: String): Boolean {
        val user = SessionManager.getUser(context)
        if (user == null) {
            DebugState.log("NotifReply", "no session — cannot send")
            return false
        }
        // The process may be cold: the token has to be back on the client before
        // any authenticated call, and the socket has to exist before a send can
        // reach it. Both are idempotent when the app is already running.
        SessionManager.getToken(context)?.let { NetworkModule.setAuthToken(it) }
        NetworkModule.getSocket(user.id, user.username)

        // getSocket() returns as soon as the socket object exists; sendMessageTo
        // needs it CONNECTED. Give it a moment rather than failing a reply just
        // because the handshake had not finished.
        // A repeat { return@repeat } CONTINUES the loop rather than leaving it,
        // so every reply would sit through the whole wait even on a live socket.
        for (i in 0 until 20) {
            if (NetworkModule.isSocketConnected()) break
            kotlinx.coroutines.delay(150)
        }

        val sent = NetworkModule.sendMessageTo(context, user.username, sender, text)
        DebugState.log("NotifReply", "to=$sender sent=$sent")
        return sent
    }
}
