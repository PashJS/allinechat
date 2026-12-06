package com.alline.chat

import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Receives data-only FCM pushes from the Alline server and turns them into notifications.
 *
 * Why data-only? On Android, "notification" payloads are auto-displayed by the system
 * with the app's default channel — bypassing our channel/sound config. By sending data
 * messages we keep full control: pick the right channel, sound, vibration pattern, and
 * (for incoming calls) the full-screen intent.
 *
 * Server payloads we expect:
 *   { "type": "message", "sender": "alice", "text": "hi" }
 *   { "type": "incoming_call", "sender": "alice" }
 */
class AllineMessagingService : FirebaseMessagingService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        Notifications.ensureChannels(this)
    }

    /**
     * Called by the Firebase SDK when the token is rotated (which happens automatically
     * after install, app data clear, etc.). Push it to our server immediately.
     */
    override fun onNewToken(token: String) {
        DebugState.log("FCM", "onNewToken=${token.take(16)}…")
        scope.launch {
            try { NetworkModule.registerFcmToken(token) } catch (e: Exception) {
                DebugState.log("FCM", "onNewToken register failed: ${e.message}")
            }
        }
    }

    override fun onMessageReceived(remote: RemoteMessage) {
        val data = remote.data
        when (data["type"]) {
            "message" -> {
                val sender = data["sender"] ?: return
                val text = data["text"] ?: return
                // The server only sees ciphertext, so the push body arrives
                // as the raw [E2E]/[E2E2] wire form. Decrypt here on the
                // receiving device — we hold the matching private key + our
                // own deviceId — so the user sees the actual message in the
                // notification instead of base64 noise. The push is by
                // definition incoming, so isFromMe=false for legacy [E2E].
                val display = if (E2EEncrypt.isEncrypted(text)) {
                    val pk = CryptoKeyStore.ownPrivateKey(this)
                    val dId = CryptoKeyStore.ownDeviceId(this)
                    E2EEncrypt.decrypt(text, dId, pk, isFromMe = false) ?: "Encrypted message"
                } else text
                // Group pushes carry the group's id, so its own Notifications
                // page (mute, quiet hours, @mention alerts, previews) decides.
                val groupId = data["chatId"]
                if (groupId != null) {
                    if (!GroupNotify.shouldAlert(this, groupId, mentioned = data["mention"] == "true")) return
                    val body = if (GroupNotify.previews(this, groupId)) MessageDisplay.preview(display)
                    else getString(R.string.notif_new_message)
                    Notifications.postMessage(this, sender, body)
                    return
                }
                Notifications.postMessage(this, sender, MessageDisplay.preview(display))
            }
            "incoming_call" -> {
                val sender = data["sender"] ?: return
                // A push that arrives after the ring is over would start a
                // ring for a call nobody is making any more.
                val at = data["at"]?.toLongOrNull()
                if (at != null && System.currentTimeMillis() - at > Notifications.RING_TIMEOUT_MS) return
                val groupId = data["chatId"]
                if (!groupId.isNullOrBlank()) {
                    Notifications.postIncomingGroupCall(this, groupId, data["groupName"] ?: "Group", sender, data["kind"] ?: "video")
                    return
                }
                Notifications.postIncomingCall(this, sender, data["kind"] ?: "video")
            }
            "call_cancelled" -> {
                // The caller hung up before anyone answered, or another of my
                // devices answered / declined. A phone woken by the ring push
                // may have no socket to hear call_ended on, so this is what
                // stops the ringing screen and the notification.
                val sender = data["sender"] ?: return
                Notifications.cancelCall(this)
                CallIntentBus.events.tryEmit(
                    CallIntentBus.Event(CallActionReceiver.ACTION_REMOTE_CANCEL, sender)
                )
                if (data["reason"] == "missed") Notifications.postMissedCall(this, sender)
            }
            "watch_invite" -> {
                // In the foreground the socket already rang (wt_incoming); this
                // is for a phone that is asleep, locked or killed.
                val id = data["watchId"] ?: return
                val from = data["sender"] ?: return
                com.alline.chat.watch.WatchManager.init(this)
                if (com.alline.chat.watch.WatchManager.phase.value !is com.alline.chat.watch.WatchManager.Phase.Idle) return
                if (Notifications.isAppInForeground(this)) return
                com.alline.chat.watch.WatchNotifications.postInvite(this, id, from, data["text"].orEmpty())
            }
            "device_opened" -> {
                // Another of this account's devices opened the app. Suppress the
                // alert if WE are the source, and honor the Privacy gating.
                val src = data["deviceId"] ?: ""
                if (src.isNotEmpty() && src == CryptoKeyStore.ownDeviceId(this)) return
                if (!DeviceAlerts.shouldNotify(this)) return
                Notifications.postDeviceOpened(
                    this,
                    data["label"] ?: "",
                    data["platform"] ?: "",
                    deviceId = src,
                    location = data["location"] ?: "",
                    isMain = (data["isMain"] == "true")
                )
            }
            "event" -> {
                when (data["kind"]) {
                    // Person-to-person notices ride the same push type but are
                    // not group events: sender = who (or which group), text =
                    // what happened, shown as-is.
                    // Someone reacted to my message in a group — the group's
                    // "Reaction alerts" switch, mute and quiet hours decide.
                    "reaction" -> {
                        val text = data["text"] ?: return
                        val groupId = data["chatId"]
                        if (groupId != null && (!GroupNotify.reactionAlerts(this, groupId) ||
                                !GroupNotify.shouldAlert(this, groupId, mentioned = false))) return
                        Notifications.postNotice(this, data["sender"] ?: "Alline", text)
                    }
                    // "security": an AIS alert to the server's owner — shown
                    // as-is, never muted by a group setting.
                    "join_request", "join_approved", "secret_request", "secret_approved", "disappearing", "security" -> {
                        val text = data["text"] ?: return
                        Notifications.postNotice(this, data["sender"] ?: "Alline", text)
                    }
                    // Silent: an event holding one of MY alarms moved or was
                    // cancelled (or I changed an alarm on another device).
                    // Re-arm from the account's list. FCM gives us ~10 s here.
                    "alarm_sync" -> {
                        runCatching {
                            kotlinx.coroutines.runBlocking {
                                kotlinx.coroutines.withTimeoutOrNull(8_000L) { EventAlarms.sync(applicationContext) }
                            }
                        }
                    }
                    // Group events: sender = group, text = the full line
                    // ("Rooftop dinner starts in 1 hour"), with ids to open it.
                    "created", "updated", "cancelled", "reminder" -> {
                        val text = data["text"] ?: return
                        val groupId = data["chatId"] ?: ""
                        if (groupId.isNotBlank() && !GroupNotify.shouldAlert(this, groupId, mentioned = false)) return
                        Notifications.postEventNotice(
                            this, data["sender"] ?: "", text, groupId, data["eventId"] ?: "",
                            data["kind"] ?: "", data["offset"]
                        )
                    }
                    else -> {
                        // Older server format: sender = group name, text = event title.
                        val eventTitle = data["text"] ?: return
                        val group = data["sender"] ?: ""
                        Notifications.postEvent(this, eventTitle, group)
                    }
                }
            }
            else -> {
                DebugState.log("FCM", "unhandled push type=${data["type"]}")
            }
        }
    }
}
