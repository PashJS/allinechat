package com.alline.chat

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import org.json.JSONObject

/**
 * Receives Accept / Decline / Hang-up taps coming from the call notification actions.
 * Notification actions need to fire even when the activity isn't running (e.g. the phone
 * is locked), so the work has to happen here in a BroadcastReceiver. We bounce into
 * MainActivity for Accept (it needs UI), but Decline and HangUp can be handled headless.
 */
class CallActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val peer = intent.getStringExtra(EXTRA_PEER) ?: ""
        val kind = intent.getStringExtra(EXTRA_KIND) ?: "video"
        when (intent.action) {
            ACTION_ACCEPT -> {
                Notifications.cancelCall(context)
                val open = Intent(context, MainActivity::class.java).apply {
                    putExtra(EXTRA_CALL_ACTION, ACTION_ACCEPT)
                    putExtra(EXTRA_PEER, peer)
                    putExtra(EXTRA_KIND, kind)
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                            Intent.FLAG_ACTIVITY_CLEAR_TOP or
                            Intent.FLAG_ACTIVITY_SINGLE_TOP
                }
                context.startActivity(open)
            }
            ACTION_DECLINE -> {
                Notifications.cancelCall(context)
                // Only fire reject_call if the call is *actually* still in the INCOMING
                // state. Otherwise the notification was stale (e.g. the user already
                // accepted via the in-app button) and tapping Decline shouldn't tear down
                // a live call.
                if (CallStateHolder.hasIncomingCall) {
                    emitToSocket(context, "reject_call", peer)
                }
            }
            ACTION_GROUP_DECLINE -> {
                Notifications.cancelCall(context)
                val chatId = intent.getStringExtra(EXTRA_CHAT_ID).orEmpty()
                android.os.Handler(android.os.Looper.getMainLooper()).post {
                    if (GroupCalls.incoming?.chatId == chatId) GroupCalls.incoming = null
                }
                if (chatId.isNotBlank()) runCatching {
                    NetworkModule.activeSocket()?.emit("sfu_call_decline", JSONObject().apply { put("chatId", chatId) })
                }
            }
            ACTION_PIP_MUTE -> {
                android.os.Handler(android.os.Looper.getMainLooper()).post { CallStateHolder.toggleMic?.invoke() }
            }
            ACTION_HANGUP -> {
                Notifications.cancelOngoingCall(context)
                CallForegroundService.stop(context)
                // The same notification covers a group call: leave that if it is the one running.
                if (GroupCalls.busy) { GroupCalls.end(context); return }
                emitToSocket(context, "end_call", peer)
                // Also surface the hangup back to the activity so it can run cleanup.
                val open = Intent(context, MainActivity::class.java).apply {
                    putExtra(EXTRA_CALL_ACTION, ACTION_HANGUP)
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                            Intent.FLAG_ACTIVITY_CLEAR_TOP or
                            Intent.FLAG_ACTIVITY_SINGLE_TOP
                }
                context.startActivity(open)
            }
        }
    }

    private fun emitToSocket(context: Context, event: String, peer: String) {
        if (peer.isBlank()) return
        val socket = NetworkModule.activeSocket() ?: return
        val me = NetworkModule.activeUsername() ?: return
        try {
            socket.emit(event, JSONObject().apply {
                put("sender", me)
                put("recipient", peer)
            })
        } catch (_: Throwable) {}
    }

    companion object {
        /**
      * Open the ringing screen WITHOUT answering.
      *
      * This exists because a full-screen intent is fired by the system with no
      * user interaction when the device is locked — that is precisely what makes
      * a call notification appear over the lock screen. Any intent used there
      * must therefore be safe to trigger on its own. ACTION_ACCEPT is not: it
      * answers the call, which on a locked phone means the microphone opens
      * while the owner is not even looking at it.
      */
     const val ACTION_SHOW_INCOMING = "com.alline.chat.CALL_SHOW_INCOMING"
        const val ACTION_ACCEPT = "com.alline.chat.CALL_ACCEPT"
        const val ACTION_DECLINE = "com.alline.chat.CALL_DECLINE"
        const val ACTION_HANGUP = "com.alline.chat.CALL_HANGUP"
        /** The caller gave up (or another of my devices took it): stop ringing. */
        const val ACTION_REMOTE_CANCEL = "com.alline.chat.CALL_REMOTE_CANCEL"
        /** A group call is ringing: show it (safe unattended, like SHOW_INCOMING). */
        const val ACTION_SHOW_GROUP_INCOMING = "com.alline.chat.CALL_SHOW_GROUP_INCOMING"
        /** Join the ringing group call. Only from the Join button. */
        const val ACTION_GROUP_JOIN = "com.alline.chat.CALL_GROUP_JOIN"
        /** Decline the ringing group call. */
        const val ACTION_GROUP_DECLINE = "com.alline.chat.CALL_GROUP_DECLINE"
        const val EXTRA_CHAT_ID = "call_chat_id"
        const val EXTRA_TITLE = "call_title"
        const val ACTION_PIP_MUTE = "com.alline.chat.CALL_PIP_MUTE"
        const val EXTRA_PEER = "call_peer"
        const val EXTRA_CALL_ACTION = "call_action"
        const val EXTRA_KIND = "call_kind"
    }
}
