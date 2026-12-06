//
//  SocketClient.swift
//  AllineChat
//
//  Live messaging transport. Wraps `socket.io-client-swift` (added via
//  SwiftPM — see ios/README.md) so the rest of the app sees a plain
//  Swift async stream of typed events instead of `[Any]`.
//
//  Server contract (matches Android ChatScreen.kt):
//      emit  send_message   {sender,recipient,text[,replyToId,replyToSender,replyToText]}
//      emit  edit_message   {messageId,text}
//      emit  delete_message {messageId}
//      emit  typing         {sender,recipient}
//      emit  stop_typing    {sender,recipient}
//      emit  mark_read      {peer}
//      on    new_message     Message JSON
//      on    user_typing     {sender,text}
//      on    user_stop_typing{sender}
//      on    message_edited  {id,text}
//      on    message_deleted {id}
//      on    presence_update {username,online}
//      on    messages_read   {reader,readAt,ids:[...]}
//

import Foundation
import Observation
import SocketIO
import UIKit

/// The other party read a batch of our messages (`messages_read`).
struct ReadReceipt: Sendable { let reader: String; let readAt: String; let ids: [String] }
/// A group member read a batch of group messages (`group_messages_read`).
struct GroupReadReceipt: Sendable { let chatId: String; let reader: String; let readAt: String; let ids: [String] }
/// A peer's online/offline transition (`presence_update`).
struct PresenceUpdate: Sendable { let username: String; let online: Bool }
/// A message was edited in place (`message_edited`).
struct MessageEdit: Sendable { let id: String; let text: String }
/// A group's membership/metadata changed (`group_updated` / `group_created`).
/// Drives the live member count and "X joined/left" notices.
struct GroupUpdate: Sendable { let chatId: String; let participants: [String]; let name: String?; let avatar: String? }
/// Someone (un)reacted to a message (`message_reaction`). For channel-post
/// comments the routing is channelId+postId; for feed messages it's chatId.
struct ReactionUpdate: Sendable {
    let id: String
    let chatId: String?
    let channelId: String?
    let postId: String?
    let reactions: [String: [String]]
}
/// A poll's tallies changed (`poll_updated`).
struct PollUpdate: Sendable { let messageId: String; let chatId: String?; let poll: PollData }
/// Channel post view counts changed (`posts_viewed`): messageId → count.
struct PostViews: Sendable { let chatId: String; let counts: [String: Int] }
/// A channel post's comment footer changed (`post_meta`).
struct PostMeta: Sendable { let chatId: String; let postId: String; let commentCount: Int; let commenters: [String] }
/// A comment was deleted (`comment_deleted`).
struct CommentDelete: Sendable { let id: String; let channelId: String; let postId: String }

@MainActor
@Observable
final class SocketClient {

    enum ConnectionState: Equatable { case disconnected, connecting, connected }

    static let shared = SocketClient()

    private(set) var state: ConnectionState = .disconnected

    /// Continuations for each event stream. Subscribers get notified
    /// for the lifetime of the SocketClient (single shared instance).
    private var incomingMessages: [UUID: AsyncStream<Message>.Continuation] = [:]
    private var typingStarts:     [UUID: AsyncStream<String>.Continuation] = [:]
    private var typingStops:      [UUID: AsyncStream<String>.Continuation] = [:]
    private var readReceipts:     [UUID: AsyncStream<ReadReceipt>.Continuation] = [:]
    private var groupReadReceipts:[UUID: AsyncStream<GroupReadReceipt>.Continuation] = [:]
    private var presenceUpdates:  [UUID: AsyncStream<PresenceUpdate>.Continuation] = [:]
    private var messageEdits:     [UUID: AsyncStream<MessageEdit>.Continuation] = [:]
    private var messageDeletes:   [UUID: AsyncStream<String>.Continuation] = [:]
    private var groupUpdatesSubs:  [UUID: AsyncStream<GroupUpdate>.Continuation] = [:]
    /// Device-trust changes. Yields a peer's username when THAT peer's device
    /// set changed, or `nil` when our OWN set changed.
    private var deviceUpdates:    [UUID: AsyncStream<String?>.Continuation] = [:]
    // Channel + reaction plumbing.
    private var reactionSubs:     [UUID: AsyncStream<ReactionUpdate>.Continuation] = [:]
    private var pollSubs:         [UUID: AsyncStream<PollUpdate>.Continuation] = [:]
    private var postViewSubs:     [UUID: AsyncStream<PostViews>.Continuation] = [:]
    private var commentSubs:      [UUID: AsyncStream<Message>.Continuation] = [:]
    private var postMetaSubs:     [UUID: AsyncStream<PostMeta>.Continuation] = [:]
    private var commentDeleteSubs:[UUID: AsyncStream<CommentDelete>.Continuation] = [:]

    private var manager: SocketManager?
    // Internal (not private) so the CallSignaling extension can emit on it
    // and register the call/WebRTC event handlers.
    var socket: SocketIOClient?
    private var currentUserId: String?
    /// Distinguishes the initial `.connect` from socket.io auto-reconnects:
    /// only a reconnect can have spanned a device-change we missed offline,
    /// so only a reconnect flushes the key cache (the first connect must keep
    /// the cache `prewarm` just built on chat open).
    private var hasConnectedOnce = false

    /// Set by CallManager to receive parsed call + WebRTC signaling.
    var onCallSignal: ((CallSignal) -> Void)?

    // MARK: - Lifecycle

    func connect(userId: String, username: String, token: String) {
        if state == .connected, currentUserId == userId { return }
        disconnect()
        currentUserId = userId
        hasConnectedOnce = false

        let url = URL(string: "https://allinechat.com")!
        let manager = SocketManager(
            socketURL: url,
            config: [
                .log(false),
                .compress,
                .reconnects(true),
                .forceNew(true),
                // Android (NetworkModule.kt:310) authenticates the socket
                // with the token in the handshake query + auth payload —
                // NOT an Authorization header. Match it exactly or the
                // server connects us but never routes our send_message
                // events (the "messages don't deliver" bug). We include
                // the token in connectParams (handshake query) and headers
                // so whichever the server reads, it finds it.
                .connectParams([
                    "userId": userId,
                    "username": username,
                    "token": token,
                ]),
                .extraHeaders(["Authorization": "Bearer \(token)"]),
            ]
        )
        let socket = manager.defaultSocket
        self.manager = manager
        self.socket = socket

        socket.on(clientEvent: .connect) { [weak self] _, _ in
            Task { @MainActor in
                guard let self else { return }
                self.state = .connected
                // A RECONNECT may have spanned a device-list change whose live
                // `*:device-list-updated` event we missed while offline. Flush
                // the key cache so the next send refetches the current device
                // sets — cheap insurance against wrapping to a stale set. The
                // first connect skips this so it keeps the cache `prewarm` just
                // built on chat open.
                if self.hasConnectedOnce {
                    CryptoSession.shared.invalidateAll()
                } else {
                    self.hasConnectedOnce = true
                }
                // Tell the server whether we're on screen (drives the
                // "Displaying" status in Active Sessions) and — once per
                // launch, pref-gated — alert the user's other devices that
                // the app was opened here.
                self.pushForeground(force: true)
                self.emitDeviceOpenedIfNeeded()
            }
        }
        socket.on(clientEvent: .disconnect) { [weak self] _, _ in
            Task { @MainActor in self?.state = .disconnected }
        }
        socket.on(clientEvent: .error) { _, _ in /* surfaced via state */ }

        socket.on("new_message") { [weak self] data, _ in
            guard let dict = data.first as? [String: Any] else { return }
            guard let msg = Message.fromAny(dict) else { return }
            Task { @MainActor in self?.broadcast(message: msg) }
        }
        // Android RECEIVES typing on user_typing/user_stop_typing (the
        // server renames the emitted typing/stop_typing). Listening on the
        // raw emit names means we'd never see the peer type — match Android.
        socket.on("user_typing") { [weak self] data, _ in
            guard let dict = data.first as? [String: Any],
                  let sender = dict["sender"] as? String else { return }
            Task { @MainActor in self?.broadcastTyping(start: sender) }
        }
        socket.on("user_stop_typing") { [weak self] data, _ in
            guard let dict = data.first as? [String: Any],
                  let sender = dict["sender"] as? String else { return }
            Task { @MainActor in self?.broadcastTyping(stop: sender) }
        }
        socket.on("messages_read") { [weak self] data, _ in
            guard let dict = data.first as? [String: Any],
                  let reader = dict["reader"] as? String else { return }
            let readAt = dict["readAt"] as? String ?? ""
            let ids = (dict["ids"] as? [Any])?.compactMap { $0 as? String } ?? []
            let receipt = ReadReceipt(reader: reader, readAt: readAt, ids: ids)
            Task { @MainActor in self?.broadcastRead(receipt) }
        }
        socket.on("group_messages_read") { [weak self] data, _ in
            guard let dict = data.first as? [String: Any],
                  let chatId = dict["chatId"] as? String,
                  let reader = dict["reader"] as? String else { return }
            let readAt = dict["readAt"] as? String ?? ""
            let ids = (dict["ids"] as? [Any])?.compactMap { $0 as? String } ?? []
            let receipt = GroupReadReceipt(chatId: chatId, reader: reader, readAt: readAt, ids: ids)
            Task { @MainActor in self?.broadcastGroupRead(receipt) }
        }
        socket.on("presence_update") { [weak self] data, _ in
            guard let dict = data.first as? [String: Any],
                  let username = dict["username"] as? String else { return }
            let online = (dict["online"] as? Bool) ?? false
            let update = PresenceUpdate(username: username, online: online)
            Task { @MainActor in self?.broadcastPresence(update) }
        }
        socket.on("message_edited") { [weak self] data, _ in
            guard let dict = data.first as? [String: Any],
                  let id = dict["id"] as? String else { return }
            let text = dict["text"] as? String ?? ""
            Task { @MainActor in self?.broadcastEdit(MessageEdit(id: id, text: text)) }
        }
        socket.on("message_deleted") { [weak self] data, _ in
            guard let dict = data.first as? [String: Any],
                  let id = dict["id"] as? String else { return }
            Task { @MainActor in self?.broadcastDelete(id: id) }
        }

        // ── Reactions / polls / channel posts ──
        socket.on("message_reaction") { [weak self] data, _ in
            guard let d = data.first as? [String: Any], let id = d["id"] as? String else { return }
            var reactions: [String: [String]] = [:]
            if let raw = d["reactions"] as? [String: Any] {
                for (k, v) in raw { reactions[k] = (v as? [Any])?.compactMap { $0 as? String } ?? [] }
            }
            let u = ReactionUpdate(
                id: id,
                chatId: d["chatId"] as? String,
                channelId: d["channelId"] as? String,
                postId: d["postId"] as? String,
                reactions: reactions
            )
            Task { @MainActor in
                guard let self else { return }
                for (_, c) in self.reactionSubs { c.yield(u) }
            }
        }
        socket.on("poll_updated") { [weak self] data, _ in
            guard let d = data.first as? [String: Any],
                  let id = d["messageId"] as? String,
                  let poll = PollData.fromAny(d["poll"] as? [String: Any]) else { return }
            let u = PollUpdate(messageId: id, chatId: d["chatId"] as? String, poll: poll)
            Task { @MainActor in
                guard let self else { return }
                for (_, c) in self.pollSubs { c.yield(u) }
            }
        }
        socket.on("posts_viewed") { [weak self] data, _ in
            guard let d = data.first as? [String: Any],
                  let chatId = d["chatId"] as? String,
                  let raw = d["counts"] as? [String: Any] else { return }
            var counts: [String: Int] = [:]
            for (k, v) in raw { if let n = v as? Int { counts[k] = n } }
            let u = PostViews(chatId: chatId, counts: counts)
            Task { @MainActor in
                guard let self else { return }
                for (_, c) in self.postViewSubs { c.yield(u) }
            }
        }
        socket.on("new_comment") { [weak self] data, _ in
            guard let dict = data.first as? [String: Any],
                  let msg = Message.fromAny(dict) else { return }
            Task { @MainActor in
                guard let self else { return }
                for (_, c) in self.commentSubs { c.yield(msg) }
            }
        }
        socket.on("post_meta") { [weak self] data, _ in
            guard let d = data.first as? [String: Any],
                  let chatId = d["chatId"] as? String,
                  let postId = d["postId"] as? String else { return }
            let u = PostMeta(
                chatId: chatId, postId: postId,
                commentCount: (d["commentCount"] as? Int) ?? 0,
                commenters: (d["commenters"] as? [Any])?.compactMap { $0 as? String } ?? []
            )
            Task { @MainActor in
                guard let self else { return }
                for (_, c) in self.postMetaSubs { c.yield(u) }
            }
        }
        socket.on("comment_deleted") { [weak self] data, _ in
            guard let d = data.first as? [String: Any], let id = d["id"] as? String else { return }
            let u = CommentDelete(
                id: id,
                channelId: (d["channelId"] as? String) ?? "",
                postId: (d["postId"] as? String) ?? ""
            )
            Task { @MainActor in
                guard let self else { return }
                for (_, c) in self.commentDeleteSubs { c.yield(u) }
            }
        }

        // A PEER's trusted-device set changed (added/approved/revoked). Drop
        // that peer's cached keys so our next send re-wraps to the current
        // set. Without this listener we'd have to refetch keys on every single
        // send to stay correct — which is exactly the slow path this avoids.
        socket.on("peer:device-list-updated") { [weak self] data, _ in
            let username = (data.first as? [String: Any])?["username"] as? String
            Task { @MainActor in
                if let username { CryptoSession.shared.invalidate(username) }
                self?.broadcastDeviceUpdate(username)
            }
        }
        // OUR OWN device set changed — e.g. this device was just approved, or
        // a device was revoked. Drop the whole cache (it affects our own entry
        // and how peers wrap to us) and let observers re-check trust.
        let ownDeviceChange: (Any, Any) -> Void = { [weak self] _, _ in
            Task { @MainActor in
                CryptoSession.shared.invalidateAll()
                self?.broadcastDeviceUpdate(nil)
            }
        }
        socket.on("device:list-updated") { d, a in ownDeviceChange(d, a) }
        socket.on("device:approved")     { d, a in ownDeviceChange(d, a) }

        // Alline Plus entitlement — server-verified, pushed the instant it
        // changes on ANY platform (purchase, renewal, cancellation, refund).
        socket.on("plus:status") { data, _ in
            guard let d = data.first as? [String: Any] else { return }
            Task { @MainActor in PlusStore.shared.apply(json: d) }
        }

        // Group membership/metadata changed (someone joined via invite, left,
        // was added/removed, or the group was created). Both events carry
        // {id, name, avatar, participants}.
        let onGroupUpdate: (Any, Any) -> Void = { [weak self] data, _ in
            guard let arr = data as? [Any],
                  let dict = arr.first as? [String: Any],
                  // group_updated/created use `id`; group_left uses `chatId`.
                  let id = (dict["id"] as? String) ?? (dict["chatId"] as? String) else { return }
            let participants = (dict["participants"] as? [String]) ?? []
            let name = dict["name"] as? String
            let avatar = dict["avatar"] as? String
            Task { @MainActor in
                self?.broadcastGroupUpdate(GroupUpdate(chatId: id, participants: participants, name: name, avatar: avatar))
            }
        }
        socket.on("group_updated") { d, a in onGroupUpdate(d, a) }
        socket.on("group_created") { d, a in onGroupUpdate(d, a) }
        socket.on("group_left")    { d, a in onGroupUpdate(d, a) }

        // Admin moderation pushed from the server → RootView shows BannedView.
        socket.on("banned") { data, _ in
            guard let d = data.first as? [String: Any] else { return }
            let info: [String: Any] = [
                "type": (d["type"] as? String) ?? "ban",
                "reason": (d["reason"] as? String) ?? "",
                "until": (d["until"] as? String) ?? "",
                "appealable": (d["appealable"] as? Bool) ?? true,
            ]
            Task { @MainActor in
                NotificationCenter.default.post(name: .allineBanned, object: nil, userInfo: info)
            }
        }
        socket.on("muted") { data, _ in
            let reason = (data.first as? [String: Any])?["reason"] as? String ?? ""
            Task { @MainActor in
                NotificationCenter.default.post(name: .allineMuted, object: nil, userInfo: ["reason": reason])
            }
        }

        // This session was revoked from another device (Sessions → Sign out,
        // password change, device revoke) → RootView signs out instantly.
        socket.on("session:signed_out") { _, _ in
            Task { @MainActor in
                NotificationCenter.default.post(name: .allineSignedOut, object: nil)
            }
        }
        // Remote screen block from another of the account's devices. The
        // server re-asserts an active block on every (re)connect, so the
        // overlay survives app relaunches too.
        socket.on("device:blocked") { data, _ in
            guard let d = data.first as? [String: Any] else { return }
            let until: Double = (d["until"] as? Double)
                ?? (d["until"] as? Int).map(Double.init)
                ?? 0
            let by = (d["byLabel"] as? String) ?? "another device"
            Task { @MainActor in
                NotificationCenter.default.post(name: .allineDeviceBlocked, object: nil,
                                                userInfo: ["until": until, "byLabel": by])
            }
        }
        socket.on("device:unblocked") { _, _ in
            Task { @MainActor in
                NotificationCenter.default.post(name: .allineDeviceUnblocked, object: nil)
            }
        }

        // Secret chat lifecycle. The peer/decline/off events don't always
        // carry a username (the server keys them by chatId — see
        // server/src/index.ts's /chats/secret/* handlers), so SecretChatStore
        // treats these purely as "go re-sync from /chats" triggers rather than
        // trying to resolve a username from a partial payload; the broadcast
        // still carries whatever the event DID include for anything that can
        // use it directly (e.g. the open chat's own known peer).
        socket.on("secret_request") { data, _ in
            let d = data.first as? [String: Any]
            Task { @MainActor in
                NotificationCenter.default.post(name: .allineSecretRequest, object: nil,
                                                userInfo: ["peer": d?["from"] as? String ?? ""])
            }
        }
        socket.on("secret_request_sent") { data, _ in
            let d = data.first as? [String: Any]
            Task { @MainActor in
                NotificationCenter.default.post(name: .allineSecretRequestSent, object: nil,
                                                userInfo: ["peer": d?["to"] as? String ?? ""])
            }
        }
        socket.on("secret_approved") { data, _ in
            let d = data.first as? [String: Any]
            Task { @MainActor in
                NotificationCenter.default.post(name: .allineSecretApproved, object: nil,
                                                userInfo: ["peer": d?["peer"] as? String ?? ""])
            }
        }
        // Either side changed the per-chat disappearing timer. Broadcast so
        // the open thread's affordance and the picker reflect it without a
        // refetch — the server has already applied it either way.
        socket.on("disappearing_changed") { data, _ in
            let d = data.first as? [String: Any]
            let ttl = (d?["ttlMs"] as? Int) ?? Int((d?["ttlMs"] as? Double) ?? 0)
            Task { @MainActor in
                NotificationCenter.default.post(
                    name: .allineDisappearingChanged, object: nil,
                    userInfo: [
                        "chatId": d?["chatId"] as? String ?? "",
                        "ttlMs": ttl,
                    ]
                )
            }
        }
        socket.on("secret_declined") { _, _ in
            Task { @MainActor in
                NotificationCenter.default.post(name: .allineSecretDeclined, object: nil)
            }
        }
        socket.on("secret_off") { _, _ in
            Task { @MainActor in
                NotificationCenter.default.post(name: .allineSecretOff, object: nil)
            }
        }

        // Call + WebRTC signaling (incoming_call, call_*, webrtc_*).
        registerCallHandlers(socket)

        state = .connecting
        socket.connect()
    }

    func disconnect() {
        socket?.disconnect()
        socket?.removeAllHandlers()
        socket = nil
        manager = nil
        state = .disconnected
        currentUserId = nil
        lastForegroundSent = nil
    }

    // MARK: - Device presence & security

    /// Whether the app is on screen right now (RootView keeps this current
    /// from scenePhase). Reported to the server so Active Sessions shows
    /// this iPhone as Displaying / Background.
    private var isForeground = true
    private var lastForegroundSent: Bool?
    /// device:opened is a once-per-launch security alert, not a reconnect spam.
    private var openBroadcastSent = false

    func setForeground(_ fg: Bool) {
        isForeground = fg
        pushForeground()
    }

    private func pushForeground(force: Bool = false) {
        guard state == .connected, let socket else { return }
        if !force && lastForegroundSent == isForeground { return }
        lastForegroundSent = isForeground
        socket.emit(isForeground ? "app:foreground" : "app:background", [String: String]())
    }

    /// Privacy → "Notify my devices when opened": alert the user's other
    /// devices that Alline was opened here. deviceId included so another
    /// device can target THIS phone for a remote screen block.
    private func emitDeviceOpenedIfNeeded() {
        guard !openBroadcastSent, PrivacyPrefs.notifyDevicesOnOpen, let socket else { return }
        openBroadcastSent = true
        socket.emit("device:opened", [
            "platform": "iOS",
            "label": UIDevice.current.name,
            "deviceId": DeviceKeyStore.deviceId,
        ])
    }

    /// Block another of the account's devices for `minutes` (Active Sessions →
    /// Block screen). Non-main targets need the account password; the server
    /// answers on device:block_result.
    func blockDevice(targetDeviceId: String,
                     minutes: Int,
                     password: String?,
                     byLabel: String,
                     completion: @escaping @MainActor (Bool, String?) -> Void) {
        guard let socket, state == .connected else {
            Task { @MainActor in completion(false, "Not connected") }
            return
        }
        socket.once("device:block_result") { data, _ in
            let d = data.first as? [String: Any]
            let ok = (d?["ok"] as? Bool) ?? false
            let err = d?["error"] as? String
            Task { @MainActor in completion(ok, err) }
        }
        var payload: [String: Any] = [
            "targetDeviceId": targetDeviceId,
            "minutes": minutes,
            "byLabel": byLabel,
        ]
        if let password { payload["password"] = password }
        socket.emit("device:block", payload)
    }

    /// Lift a remote block on THIS device with the account password.
    /// Success also arrives as device:unblocked (clears the overlay).
    func unblockDevice(password: String,
                       completion: @escaping @MainActor (Bool, String?) -> Void) {
        guard let socket, state == .connected else {
            Task { @MainActor in completion(false, "Not connected") }
            return
        }
        socket.once("device:unblock_result") { data, _ in
            let d = data.first as? [String: Any]
            let ok = (d?["ok"] as? Bool) ?? false
            let err = d?["error"] as? String
            Task { @MainActor in completion(ok, err) }
        }
        socket.emit("device:unblock", ["password": password])
    }

    // MARK: - Emit

    func send(
        sender: String,
        recipient: String,
        text: String,
        replyToId: String? = nil,
        replyToSender: String? = nil,
        replyToText: String? = nil
    ) {
        var payload: [String: Any] = [
            "sender": sender,
            "recipient": recipient,
            "text": text,
        ]
        if let replyToId { payload["replyToId"] = replyToId }
        if let replyToSender { payload["replyToSender"] = replyToSender }
        if let replyToText { payload["replyToText"] = replyToText }
        socket?.emit("send_message", payload)
    }

    /// Group send — addressed by chatId (the server fans out to all members).
    /// `mentions` is the client-detected "@username" tokens (lowercased,
    /// matched against real members) — cleartext metadata sent alongside a
    /// possibly-encrypted `text`, since the server can't parse E2E bodies
    /// itself to find who was tagged.
    func sendToGroup(
        sender: String,
        chatId: String,
        text: String,
        replyToId: String? = nil,
        replyToSender: String? = nil,
        replyToText: String? = nil,
        mentions: [String] = []
    ) {
        var payload: [String: Any] = [
            "sender": sender,
            "chatId": chatId,
            "text": text,
        ]
        if let replyToId { payload["replyToId"] = replyToId }
        if let replyToSender { payload["replyToSender"] = replyToSender }
        if let replyToText { payload["replyToText"] = replyToText }
        if !mentions.isEmpty { payload["mentions"] = mentions }
        socket?.emit("send_message", payload)
    }

    func editMessage(messageId: String, text: String) {
        socket?.emit("edit_message", ["messageId": messageId, "text": text])
    }

    func deleteMessage(messageId: String) {
        socket?.emit("delete_message", ["messageId": messageId])
    }

    func setTyping(sender: String, recipient: String, isTyping: Bool) {
        guard ChatPrefs.typingIndicators else { return }   // Chat Settings → Typing indicators
        socket?.emit(isTyping ? "typing" : "stop_typing", [
            "sender": sender,
            "recipient": recipient,
        ])
    }

    func markRead(peer: String) {
        guard ChatPrefs.readReceipts else { return }       // Chat Settings → Read receipts
        socket?.emit("mark_read", ["peer": peer])
    }

    /// Group read: mark every group message I didn't send as read by me. The
    /// server records me in each message's `readBy` and fans out
    /// `group_messages_read` to the whole group.
    func markReadGroup(chatId: String) {
        guard ChatPrefs.readReceipts else { return }
        socket?.emit("mark_read", ["chatId": chatId])
    }

    // MARK: - Reactions / polls / channels

    /// Set (or clear, with "") my one reaction on a message. The server
    /// answers with `message_reaction` to everyone in the conversation.
    func react(messageId: String, emoji: String) {
        socket?.emit("react_message", ["messageId": messageId, "emoji": emoji])
    }

    func createPoll(chatId: String, question: String, options: [String],
                    multiple: Bool, quiz: Bool, correct: Int) {
        var payload: [String: Any] = [
            "chatId": chatId,
            "question": question,
            "options": options,
            "multiple": multiple,
        ]
        if quiz {
            payload["quiz"] = true
            payload["correct"] = correct
        }
        socket?.emit("create_poll", payload)
    }

    func votePoll(messageId: String, optionIndex: Int) {
        socket?.emit("vote_poll", ["messageId": messageId, "optionIndex": optionIndex])
    }

    /// Report channel posts as seen by me (server broadcasts unique counts).
    func viewPosts(chatId: String, messageIds: [String]) {
        guard !messageIds.isEmpty else { return }
        socket?.emit("view_posts", ["chatId": chatId, "messageIds": messageIds] as [String: Any])
    }

    func addComment(channelId: String, postId: String, text: String,
                    replyToId: String? = nil, replyToSender: String? = nil, replyToText: String? = nil) {
        var payload: [String: Any] = ["channelId": channelId, "postId": postId, "text": text]
        if let replyToId { payload["replyToId"] = replyToId }
        if let replyToSender { payload["replyToSender"] = replyToSender }
        if let replyToText { payload["replyToText"] = replyToText }
        socket?.emit("add_comment", payload)
    }

    func deleteComment(id: String) {
        socket?.emit("delete_comment", ["id": id])
    }

    // MARK: - Subscribe

    /// Async stream of messages received from the server. The caller
    /// is responsible for filtering down to the current conversation.
    func messages() -> AsyncStream<Message> {
        AsyncStream { continuation in
            let id = UUID()
            incomingMessages[id] = continuation
            continuation.onTermination = { @Sendable [weak self] _ in
                Task { @MainActor in self?.incomingMessages.removeValue(forKey: id) }
            }
        }
    }

    func typingStartStream() -> AsyncStream<String> {
        AsyncStream { continuation in
            let id = UUID()
            typingStarts[id] = continuation
            continuation.onTermination = { @Sendable [weak self] _ in
                Task { @MainActor in self?.typingStarts.removeValue(forKey: id) }
            }
        }
    }

    func typingStopStream() -> AsyncStream<String> {
        AsyncStream { continuation in
            let id = UUID()
            typingStops[id] = continuation
            continuation.onTermination = { @Sendable [weak self] _ in
                Task { @MainActor in self?.typingStops.removeValue(forKey: id) }
            }
        }
    }

    func readReceiptStream() -> AsyncStream<ReadReceipt> {
        AsyncStream { continuation in
            let id = UUID()
            readReceipts[id] = continuation
            continuation.onTermination = { @Sendable [weak self] _ in
                Task { @MainActor in self?.readReceipts.removeValue(forKey: id) }
            }
        }
    }

    func groupReadReceiptStream() -> AsyncStream<GroupReadReceipt> {
        AsyncStream { continuation in
            let id = UUID()
            groupReadReceipts[id] = continuation
            continuation.onTermination = { @Sendable [weak self] _ in
                Task { @MainActor in self?.groupReadReceipts.removeValue(forKey: id) }
            }
        }
    }

    func presenceStream() -> AsyncStream<PresenceUpdate> {
        AsyncStream { continuation in
            let id = UUID()
            presenceUpdates[id] = continuation
            continuation.onTermination = { @Sendable [weak self] _ in
                Task { @MainActor in self?.presenceUpdates.removeValue(forKey: id) }
            }
        }
    }

    func messageEditStream() -> AsyncStream<MessageEdit> {
        AsyncStream { continuation in
            let id = UUID()
            messageEdits[id] = continuation
            continuation.onTermination = { @Sendable [weak self] _ in
                Task { @MainActor in self?.messageEdits.removeValue(forKey: id) }
            }
        }
    }

    func messageDeleteStream() -> AsyncStream<String> {
        AsyncStream { continuation in
            let id = UUID()
            messageDeletes[id] = continuation
            continuation.onTermination = { @Sendable [weak self] _ in
                Task { @MainActor in self?.messageDeletes.removeValue(forKey: id) }
            }
        }
    }

    /// Live group membership/metadata changes. Callers filter to their chatId.
    func groupUpdateStream() -> AsyncStream<GroupUpdate> {
        AsyncStream { continuation in
            let id = UUID()
            groupUpdatesSubs[id] = continuation
            continuation.onTermination = { @Sendable [weak self] _ in
                Task { @MainActor in self?.groupUpdatesSubs.removeValue(forKey: id) }
            }
        }
    }

    /// Device-trust changes pushed by the server: a peer's username when THAT
    /// peer's devices changed, or `nil` when our OWN device set changed (e.g.
    /// this device was just approved). The key cache is already invalidated by
    /// the time this yields; observers use it to refresh trust state / retry
    /// previously-undecryptable messages.
    func deviceListUpdateStream() -> AsyncStream<String?> {
        AsyncStream { continuation in
            let id = UUID()
            deviceUpdates[id] = continuation
            continuation.onTermination = { @Sendable [weak self] _ in
                Task { @MainActor in self?.deviceUpdates.removeValue(forKey: id) }
            }
        }
    }

    func reactionStream() -> AsyncStream<ReactionUpdate> {
        AsyncStream { continuation in
            let id = UUID()
            reactionSubs[id] = continuation
            continuation.onTermination = { @Sendable [weak self] _ in
                Task { @MainActor in self?.reactionSubs.removeValue(forKey: id) }
            }
        }
    }

    func pollUpdateStream() -> AsyncStream<PollUpdate> {
        AsyncStream { continuation in
            let id = UUID()
            pollSubs[id] = continuation
            continuation.onTermination = { @Sendable [weak self] _ in
                Task { @MainActor in self?.pollSubs.removeValue(forKey: id) }
            }
        }
    }

    func postViewsStream() -> AsyncStream<PostViews> {
        AsyncStream { continuation in
            let id = UUID()
            postViewSubs[id] = continuation
            continuation.onTermination = { @Sendable [weak self] _ in
                Task { @MainActor in self?.postViewSubs.removeValue(forKey: id) }
            }
        }
    }

    /// Live channel-post comments (`new_comment`), across all channels —
    /// subscribers filter by channelId/postId.
    func commentStream() -> AsyncStream<Message> {
        AsyncStream { continuation in
            let id = UUID()
            commentSubs[id] = continuation
            continuation.onTermination = { @Sendable [weak self] _ in
                Task { @MainActor in self?.commentSubs.removeValue(forKey: id) }
            }
        }
    }

    func postMetaStream() -> AsyncStream<PostMeta> {
        AsyncStream { continuation in
            let id = UUID()
            postMetaSubs[id] = continuation
            continuation.onTermination = { @Sendable [weak self] _ in
                Task { @MainActor in self?.postMetaSubs.removeValue(forKey: id) }
            }
        }
    }

    func commentDeleteStream() -> AsyncStream<CommentDelete> {
        AsyncStream { continuation in
            let id = UUID()
            commentDeleteSubs[id] = continuation
            continuation.onTermination = { @Sendable [weak self] _ in
                Task { @MainActor in self?.commentDeleteSubs.removeValue(forKey: id) }
            }
        }
    }

    // MARK: - Broadcast helpers

    private func broadcast(message: Message) {
        for (_, c) in incomingMessages { c.yield(message) }
    }
    private func broadcastTyping(start: String) {
        for (_, c) in typingStarts { c.yield(start) }
    }
    private func broadcastTyping(stop: String) {
        for (_, c) in typingStops { c.yield(stop) }
    }
    private func broadcastRead(_ receipt: ReadReceipt) {
        for (_, c) in readReceipts { c.yield(receipt) }
    }
    private func broadcastGroupRead(_ receipt: GroupReadReceipt) {
        for (_, c) in groupReadReceipts { c.yield(receipt) }
    }
    private func broadcastPresence(_ update: PresenceUpdate) {
        for (_, c) in presenceUpdates { c.yield(update) }
    }
    private func broadcastGroupUpdate(_ update: GroupUpdate) {
        for (_, c) in groupUpdatesSubs { c.yield(update) }
    }
    private func broadcastEdit(_ edit: MessageEdit) {
        for (_, c) in messageEdits { c.yield(edit) }
    }
    private func broadcastDelete(id: String) {
        for (_, c) in messageDeletes { c.yield(id) }
    }
    private func broadcastDeviceUpdate(_ username: String?) {
        for (_, c) in deviceUpdates { c.yield(username) }
    }
}

// MARK: - Lossy JSON → Message

private extension Message {
    /// Server occasionally sends fields the client doesn't know about;
    /// keep this tolerant so a single missing optional doesn't drop
    /// the whole message.
    static func fromAny(_ dict: [String: Any]) -> Message? {
        guard
            let id = dict["id"] as? String,
            let sender = dict["sender"] as? String,
            let text = dict["text"] as? String,
            let timestamp = dict["timestamp"] as? String
        else { return nil }
        // Group messages are fanned out by the server WITHOUT a `recipient`
        // (they're addressed by `chatId`). Requiring it here silently dropped
        // every group message off the socket, so groups only ever updated via
        // the 4-second poll — the "awkwardly slow" group messaging. Default it
        // to "" exactly like Message's Decodable init does for the HTTP path.
        var reactions: [String: [String]] = [:]
        if let raw = dict["reactions"] as? [String: Any] {
            for (k, v) in raw { reactions[k] = (v as? [Any])?.compactMap { $0 as? String } ?? [] }
        }
        return Message(
            id: id,
            sender: sender,
            recipient: dict["recipient"] as? String ?? "",
            text: text,
            timestamp: timestamp,
            chatId: dict["chatId"] as? String,
            replyToId: dict["replyToId"] as? String,
            replyToSender: dict["replyToSender"] as? String,
            replyToText: dict["replyToText"] as? String,
            isEdited: (dict["isEdited"] as? Bool) ?? false,
            isDeleted: (dict["isDeleted"] as? Bool) ?? false,
            readAt: dict["readAt"] as? String,
            readBy: (dict["readBy"] as? [Any])?.compactMap { $0 as? String } ?? [],
            reactions: reactions,
            poll: PollData.fromAny(dict["poll"] as? [String: Any]),
            views: (dict["views"] as? Int) ?? (dict["viewedBy"] as? [Any])?.count ?? 0,
            commentCount: (dict["commentCount"] as? Int) ?? 0,
            commenters: (dict["commenters"] as? [Any])?.compactMap { $0 as? String } ?? [],
            isComment: (dict["isComment"] as? Bool) ?? false,
            channelId: dict["channelId"] as? String,
            postId: dict["postId"] as? String
        )
    }
}
