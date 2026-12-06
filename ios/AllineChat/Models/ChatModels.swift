//
//  ChatModels.swift
//  AllineChat
//
//  Mirror of the Android chat / message types so JSON deserializes 1:1
//  off the same server.
//

import Foundation

// MARK: - Chat list

/// A single row in the Chats tab. Matches Android's `ChatPreview`
/// in HomeScreen.kt:1670.
struct ChatPreview: Codable, Hashable, Identifiable {
    let id: String
    let name: String
    /// The peer's editable display name, straight from the server (it falls
    /// back to the handle on its side). `name` stays the routing key — every
    /// send, lookup and story query is by username — so this is display only.
    let displayName: String?
    let lastMessage: String
    let time: String
    /// Sortable ISO-8601 timestamp of the last message ("" when none).
    /// `time` is a display string with no date, so we sort on this.
    let lastTimestamp: String
    let isVerified: Bool
    let avatar: String?
    let status: String?
    /// True when the *current user* sent the original chat request and
    /// it hasn't been accepted yet. We show "Request sent" instead of
    /// the normal last-message preview.
    let iSentRequest: Bool
    /// Group chat? When true, `name` is the group name and `participants`
    /// holds the member usernames.
    let isGroup: Bool
    let participants: [String]
    /// Public groups: "public" | "private". Invite code → join link. Both nil
    /// for 1:1 chats and legacy groups created before invite links existed.
    let visibility: String?
    let inviteCode: String?
    /// Channel = owner-broadcast group (only `creator` posts; members follow).
    let isChannel: Bool
    let creator: String?
    /// A secret chat is its OWN row sitting alongside the ordinary chat with
    /// the same person — not a mode the ordinary one switches into (see the
    /// server's `/chats/secret/request`). `secret` is the settled flag both
    /// sides share and drives the lock beside the name.
    let secret: Bool
    /// Set only while someone is waiting on an answer — whoever asked. When
    /// it's me, the row reads "Secret chat request sent"; when it's them,
    /// they're the one waiting on me.
    let secretRequestFrom: String?
    /// Per-chat disappearing-message timer in ms, 0 when off. The inbox
    /// doesn't draw it, but the chat screen wants it on open rather than
    /// after a separate round trip.
    let disappearingTtlMs: Int

    init(
        id: String,
        name: String,
        displayName: String? = nil,
        lastMessage: String,
        time: String,
        lastTimestamp: String = "",
        isVerified: Bool = false,
        avatar: String? = nil,
        status: String? = nil,
        iSentRequest: Bool = false,
        isGroup: Bool = false,
        participants: [String] = [],
        visibility: String? = nil,
        inviteCode: String? = nil,
        isChannel: Bool = false,
        creator: String? = nil,
        secret: Bool = false,
        secretRequestFrom: String? = nil,
        disappearingTtlMs: Int = 0
    ) {
        self.id = id
        self.name = name
        self.displayName = displayName
        self.lastMessage = lastMessage
        self.time = time
        self.lastTimestamp = lastTimestamp
        self.isVerified = isVerified
        self.avatar = avatar
        self.status = status
        self.iSentRequest = iSentRequest
        self.isGroup = isGroup
        self.participants = participants
        self.visibility = visibility
        self.inviteCode = inviteCode
        self.isChannel = isChannel
        self.creator = creator
        self.secret = secret
        self.secretRequestFrom = secretRequestFrom
        self.disappearingTtlMs = disappearingTtlMs
    }

    // Tolerant decoder: Kotlin (kotlinx.serialization) fills missing
    // fields from defaults, but Swift's synthesized Codable would THROW
    // on any absent non-optional key and drop the whole row. We mirror
    // Kotlin's leniency so a chat with no `isVerified`/`iSentRequest`
    // (or an integer id) still decodes.
    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        if let s = try? c.decode(String.self, forKey: .id) { id = s }
        else if let i = try? c.decode(Int.self, forKey: .id) { id = String(i) }
        else { id = UUID().uuidString }
        name = (try? c.decode(String.self, forKey: .name)) ?? ""
        displayName = (try? c.decodeIfPresent(String.self, forKey: .displayName)) ?? nil
        lastMessage = (try? c.decode(String.self, forKey: .lastMessage)) ?? ""
        time = (try? c.decode(String.self, forKey: .time)) ?? ""
        lastTimestamp = (try? c.decode(String.self, forKey: .lastTimestamp)) ?? ""
        isVerified = (try? c.decode(Bool.self, forKey: .isVerified)) ?? false
        avatar = (try? c.decodeIfPresent(String.self, forKey: .avatar)) ?? nil
        status = (try? c.decodeIfPresent(String.self, forKey: .status)) ?? nil
        iSentRequest = (try? c.decode(Bool.self, forKey: .iSentRequest)) ?? false
        isGroup = (try? c.decode(Bool.self, forKey: .isGroup)) ?? false
        participants = (try? c.decode([String].self, forKey: .participants)) ?? []
        visibility = (try? c.decodeIfPresent(String.self, forKey: .visibility)) ?? nil
        inviteCode = (try? c.decodeIfPresent(String.self, forKey: .inviteCode)) ?? nil
        isChannel = (try? c.decode(Bool.self, forKey: .isChannel)) ?? false
        creator = (try? c.decodeIfPresent(String.self, forKey: .creator)) ?? nil
        secret = (try? c.decode(Bool.self, forKey: .secret)) ?? false
        secretRequestFrom = (try? c.decodeIfPresent(String.self, forKey: .secretRequestFrom)) ?? nil
        disappearingTtlMs = (try? c.decode(Int.self, forKey: .disappearingTtlMs)) ?? 0
    }
}

// MARK: - Group

/// Everything ChatView needs to run a group thread.
struct GroupInfo: Identifiable, Hashable {
    let id: String          // groupId (== chatId)
    let name: String
    let members: [String]   // member usernames
    let avatar: String?
    /// Channel = owner-broadcast (only `creator` posts; posts are plaintext,
    /// carry views/reactions/comments). Public groups are plaintext too.
    var isChannel: Bool = false
    var creator: String? = nil
    var visibility: String? = nil
    /// Join code behind the share link (`u.allinechat.com/join/<code>`).
    var inviteCode: String? = nil
}

// MARK: - Message request

/// An incoming message request (someone not in your chats messaged you).
/// Mirrors Android's `ChatRequest` (NetworkModule.kt:53).
struct ChatRequest: Codable, Hashable, Identifiable {
    let id: String
    let sender: String
    let text: String
    let timestamp: String
    let avatar: String?

    init(id: String, sender: String, text: String, timestamp: String, avatar: String? = nil) {
        self.id = id
        self.sender = sender
        self.text = text
        self.timestamp = timestamp
        self.avatar = avatar
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        if let s = try? c.decode(String.self, forKey: .id) { id = s }
        else if let i = try? c.decode(Int.self, forKey: .id) { id = String(i) }
        else { id = UUID().uuidString }
        sender = (try? c.decode(String.self, forKey: .sender)) ?? ""
        text = (try? c.decode(String.self, forKey: .text)) ?? ""
        timestamp = (try? c.decode(String.self, forKey: .timestamp)) ?? ""
        avatar = (try? c.decodeIfPresent(String.self, forKey: .avatar)) ?? nil
    }

    /// The bare chat id the accept endpoint wants (Android strips "req_").
    var rawChatId: String {
        id.hasPrefix("req_") ? String(id.dropFirst(4)) : id
    }
}

// MARK: - Presence

/// A peer's online state. Mirrors Android's `PresenceResponse`
/// (NetworkModule.kt:71). `lastSeenAt` is the Unix epoch string when the
/// peer has blocked us (a shadow-ban marker we treat as "recently").
struct PresenceResponse: Codable, Hashable {
    let username: String
    let online: Bool
    let lastSeenAt: String?

    init(username: String, online: Bool = false, lastSeenAt: String? = nil) {
        self.username = username
        self.online = online
        self.lastSeenAt = lastSeenAt
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        username = (try? c.decode(String.self, forKey: .username)) ?? ""
        online = (try? c.decode(Bool.self, forKey: .online)) ?? false
        lastSeenAt = (try? c.decodeIfPresent(String.self, forKey: .lastSeenAt)) ?? nil
    }
}

// MARK: - Messages

/// A channel/public-group poll, tallied server-side.
struct PollData: Codable, Hashable {
    struct Option: Codable, Hashable {
        let text: String
        let votes: [String]
        init(text: String, votes: [String] = []) { self.text = text; self.votes = votes }
        init(from decoder: Decoder) throws {
            let c = try decoder.container(keyedBy: CodingKeys.self)
            text = (try? c.decode(String.self, forKey: .text)) ?? ""
            votes = (try? c.decode([String].self, forKey: .votes)) ?? []
        }
    }
    let question: String
    let multiple: Bool
    let quiz: Bool
    /// Quiz mode: index of the correct option (-1 otherwise).
    let correct: Int
    let image: String?
    let options: [Option]

    init(question: String, multiple: Bool = false, quiz: Bool = false,
         correct: Int = -1, image: String? = nil, options: [Option] = []) {
        self.question = question; self.multiple = multiple; self.quiz = quiz
        self.correct = correct; self.image = image; self.options = options
    }
    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        question = (try? c.decode(String.self, forKey: .question)) ?? ""
        multiple = (try? c.decode(Bool.self, forKey: .multiple)) ?? false
        quiz = (try? c.decode(Bool.self, forKey: .quiz)) ?? false
        correct = (try? c.decode(Int.self, forKey: .correct)) ?? -1
        image = (try? c.decodeIfPresent(String.self, forKey: .image)) ?? nil
        options = (try? c.decode([Option].self, forKey: .options)) ?? []
    }

    var totalVotes: Int { options.reduce(0) { $0 + $1.votes.count } }
    func myVotes(_ me: String) -> Set<Int> {
        let lc = me.lowercased()
        var out = Set<Int>()
        for (i, o) in options.enumerated() where o.votes.contains(where: { $0.lowercased() == lc }) {
            out.insert(i)
        }
        return out
    }

    /// Parse from a loosely-typed socket payload dictionary.
    static func fromAny(_ dict: [String: Any]?) -> PollData? {
        guard let dict, let q = dict["question"] as? String else { return nil }
        let rawOpts = (dict["options"] as? [[String: Any]]) ?? []
        let opts = rawOpts.map { o in
            Option(text: (o["text"] as? String) ?? "",
                   votes: (o["votes"] as? [Any])?.compactMap { $0 as? String } ?? [])
        }
        return PollData(
            question: q,
            multiple: (dict["multiple"] as? Bool) ?? false,
            quiz: (dict["quiz"] as? Bool) ?? false,
            correct: (dict["correct"] as? Int) ?? -1,
            image: dict["image"] as? String,
            options: opts
        )
    }
}

/// One message in a thread. Same field set as Android's `Message`
/// data class (NetworkModule.kt:37). `chatId` / `replyTo*` are
/// optional because the server only includes them when relevant.
/// Channel posts additionally carry reactions / poll / views / comment
/// metadata; channel-post comments carry channelId + postId instead of
/// a chatId.
struct Message: Codable, Hashable, Identifiable {
    let id: String
    let sender: String
    let recipient: String
    let text: String
    let timestamp: String
    let chatId: String?
    let replyToId: String?
    let replyToSender: String?
    let replyToText: String?
    let isEdited: Bool
    let isDeleted: Bool
    let readAt: String?
    /// Group messages only: usernames (lowercased) who have read this message.
    let readBy: [String]
    /// emoji → usernames who reacted with it (any chat type).
    let reactions: [String: [String]]
    let poll: PollData?
    /// Channel posts: unique-viewer count (server never exposes WHO).
    let views: Int
    let commentCount: Int
    /// Channel posts: the last few unique commenters (footer avatars).
    let commenters: [String]
    /// Channel-post comment routing (comments live outside the chat feed).
    let isComment: Bool
    let channelId: String?
    let postId: String?

    init(
        id: String,
        sender: String,
        recipient: String,
        text: String,
        timestamp: String,
        chatId: String? = nil,
        replyToId: String? = nil,
        replyToSender: String? = nil,
        replyToText: String? = nil,
        isEdited: Bool = false,
        isDeleted: Bool = false,
        readAt: String? = nil,
        readBy: [String] = [],
        reactions: [String: [String]] = [:],
        poll: PollData? = nil,
        views: Int = 0,
        commentCount: Int = 0,
        commenters: [String] = [],
        isComment: Bool = false,
        channelId: String? = nil,
        postId: String? = nil
    ) {
        self.id = id
        self.sender = sender
        self.recipient = recipient
        self.text = text
        self.timestamp = timestamp
        self.chatId = chatId
        self.replyToId = replyToId
        self.replyToSender = replyToSender
        self.replyToText = replyToText
        self.isEdited = isEdited
        self.isDeleted = isDeleted
        self.readAt = readAt
        self.readBy = readBy
        self.reactions = reactions
        self.poll = poll
        self.views = views
        self.commentCount = commentCount
        self.commenters = commenters
        self.isComment = isComment
        self.channelId = channelId
        self.postId = postId
    }

    // Tolerant decoder — see ChatPreview above. This is the fix for
    // "messages don't load": the server omits `isEdited`/`isDeleted` on
    // most rows, and Swift's synthesized Codable threw on the missing
    // non-optional Bools, so `getMessages` decoded to an empty array.
    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        if let s = try? c.decode(String.self, forKey: .id) { id = s }
        else if let i = try? c.decode(Int.self, forKey: .id) { id = String(i) }
        else { id = UUID().uuidString }
        sender = (try? c.decode(String.self, forKey: .sender)) ?? ""
        recipient = (try? c.decode(String.self, forKey: .recipient)) ?? ""
        text = (try? c.decode(String.self, forKey: .text)) ?? ""
        timestamp = (try? c.decode(String.self, forKey: .timestamp)) ?? ""
        chatId = (try? c.decodeIfPresent(String.self, forKey: .chatId)) ?? nil
        replyToId = (try? c.decodeIfPresent(String.self, forKey: .replyToId)) ?? nil
        replyToSender = (try? c.decodeIfPresent(String.self, forKey: .replyToSender)) ?? nil
        replyToText = (try? c.decodeIfPresent(String.self, forKey: .replyToText)) ?? nil
        isEdited = (try? c.decode(Bool.self, forKey: .isEdited)) ?? false
        isDeleted = (try? c.decode(Bool.self, forKey: .isDeleted)) ?? false
        readAt = (try? c.decodeIfPresent(String.self, forKey: .readAt)) ?? nil
        readBy = (try? c.decodeIfPresent([String].self, forKey: .readBy)) ?? []
        reactions = (try? c.decode([String: [String]].self, forKey: .reactions)) ?? [:]
        poll = (try? c.decodeIfPresent(PollData.self, forKey: .poll)) ?? nil
        views = (try? c.decode(Int.self, forKey: .views)) ?? 0
        commentCount = (try? c.decode(Int.self, forKey: .commentCount)) ?? 0
        commenters = (try? c.decode([String].self, forKey: .commenters)) ?? []
        isComment = (try? c.decode(Bool.self, forKey: .isComment)) ?? false
        channelId = (try? c.decodeIfPresent(String.self, forKey: .channelId)) ?? nil
        postId = (try? c.decodeIfPresent(String.self, forKey: .postId)) ?? nil
    }

    /// Convenience for "did *I* send this" (used to switch bubble
    /// alignment + colour). Caller passes the current user's username.
    func isFromMe(currentUsername: String) -> Bool {
        sender.caseInsensitiveCompare(currentUsername) == .orderedSame
    }

    /// Struct-friendly mutation: returns a copy with selected fields
    /// replaced (the stored properties are `let`, so we rebuild). Used by
    /// read-receipt / edit / delete / reaction / poll socket handlers.
    func copy(
        text: String? = nil,
        readAt: String? = nil,
        isEdited: Bool? = nil,
        isDeleted: Bool? = nil,
        readBy: [String]? = nil,
        reactions: [String: [String]]? = nil,
        poll: PollData? = nil,
        views: Int? = nil,
        commentCount: Int? = nil,
        commenters: [String]? = nil
    ) -> Message {
        Message(
            id: id, sender: sender, recipient: recipient,
            text: text ?? self.text, timestamp: timestamp, chatId: chatId,
            replyToId: replyToId, replyToSender: replyToSender, replyToText: replyToText,
            isEdited: isEdited ?? self.isEdited, isDeleted: isDeleted ?? self.isDeleted,
            readAt: readAt ?? self.readAt, readBy: readBy ?? self.readBy,
            reactions: reactions ?? self.reactions,
            poll: poll ?? self.poll,
            views: views ?? self.views,
            commentCount: commentCount ?? self.commentCount,
            commenters: commenters ?? self.commenters,
            isComment: isComment, channelId: channelId, postId: postId
        )
    }
}

// MARK: - Saved contact

/// A locally-saved contact — Alline username + display name + optional
/// phone. We keep these in UserDefaults so they survive launches and
/// can be promoted to iOS Contacts via `ContactsService`.
struct SavedContact: Codable, Hashable, Identifiable {
    var id: String { username.lowercased() }
    var username: String
    var displayName: String
    var phone: String?
    /// Custom-uploaded avatar (server URL/path), independent of any Alline
    /// account picture — mirrors Android's `Contact.avatar`.
    var avatar: String?
    var favorite: Bool
    var savedAt: Date

    /// The label only if the user actually chose one. Saving someone from a
    /// chat defaults `displayName` to their handle, and that default must NOT
    /// outrank the real profile name the server holds — otherwise saving
    /// "pash" as a contact permanently hides "Pavel Melkonyan".
    var userChosenLabel: String? {
        let label = displayName.trimmingCharacters(in: .whitespaces)
        guard !label.isEmpty,
              label.caseInsensitiveCompare(username) != .orderedSame
        else { return nil }
        return label
    }

    init(
        username: String,
        displayName: String,
        phone: String? = nil,
        avatar: String? = nil,
        favorite: Bool = false,
        savedAt: Date = Date()
    ) {
        self.username = username
        self.displayName = displayName
        self.phone = phone
        self.avatar = avatar
        self.favorite = favorite
        self.savedAt = savedAt
    }
}
