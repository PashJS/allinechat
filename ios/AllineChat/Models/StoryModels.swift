//
//  StoryModels.swift
//  AllineChat
//
//  1:1 mirror of the Android story types (NetworkModule.kt:510-568) so the
//  same server payloads decode identically on both platforms.
//
//  Stories are 24-hour ephemeral, PLAINTEXT media — the server expires them,
//  counts likes and fans out comments, so none of this touches the E2E path.
//  Note the server never ships the raw liker/commenter lists: `likes` is a
//  count and `myLiked` is resolved server-side for the caller.
//
//  Tolerant decoding throughout, matching ChatModels — kotlinx fills missing
//  fields from defaults and Swift's synthesized Codable would instead throw
//  and drop the whole row.
//

import Foundation

// MARK: - Story + comments

struct StoryComment: Codable, Hashable, Identifiable {
    let id: String
    var sender: String = ""
    var text: String = ""
    /// ISO-8601 creation time.
    var at: String = ""
    var likes: Int = 0
    var myLiked: Bool = false

    init(id: String, sender: String = "", text: String = "", at: String = "",
         likes: Int = 0, myLiked: Bool = false) {
        self.id = id; self.sender = sender; self.text = text
        self.at = at; self.likes = likes; self.myLiked = myLiked
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        if let s = try? c.decode(String.self, forKey: .id) { id = s }
        else if let i = try? c.decode(Int.self, forKey: .id) { id = String(i) }
        else { id = UUID().uuidString }
        sender = (try? c.decode(String.self, forKey: .sender)) ?? ""
        text = (try? c.decode(String.self, forKey: .text)) ?? ""
        at = (try? c.decode(String.self, forKey: .at)) ?? ""
        likes = (try? c.decode(Int.self, forKey: .likes)) ?? 0
        myLiked = (try? c.decode(Bool.self, forKey: .myLiked)) ?? false
    }
}

struct Story: Codable, Hashable, Identifiable {
    let id: String
    var username: String = ""
    var mediaUrl: String = ""
    /// "image" | "video".
    var mediaType: String = "image"
    var createdAt: String = ""
    var likes: Int = 0
    var myLiked: Bool = false
    var comments: [StoryComment] = []

    var isVideo: Bool { mediaType == "video" }

    /// Absolute media URL, resolved the same way avatars are.
    var resolvedURL: URL? { AvatarView.resolve(mediaUrl) }

    init(id: String, username: String = "", mediaUrl: String = "", mediaType: String = "image",
         createdAt: String = "", likes: Int = 0, myLiked: Bool = false, comments: [StoryComment] = []) {
        self.id = id; self.username = username; self.mediaUrl = mediaUrl
        self.mediaType = mediaType; self.createdAt = createdAt
        self.likes = likes; self.myLiked = myLiked; self.comments = comments
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        if let s = try? c.decode(String.self, forKey: .id) { id = s }
        else if let i = try? c.decode(Int.self, forKey: .id) { id = String(i) }
        else { id = UUID().uuidString }
        username = (try? c.decode(String.self, forKey: .username)) ?? ""
        mediaUrl = (try? c.decode(String.self, forKey: .mediaUrl)) ?? ""
        mediaType = (try? c.decode(String.self, forKey: .mediaType)) ?? "image"
        createdAt = (try? c.decode(String.self, forKey: .createdAt)) ?? ""
        likes = (try? c.decode(Int.self, forKey: .likes)) ?? 0
        myLiked = (try? c.decode(Bool.self, forKey: .myLiked)) ?? false
        comments = (try? c.decode([StoryComment].self, forKey: .comments)) ?? []
    }
}

/// GET /stories/:username
struct StoriesResponse: Codable {
    var username: String = ""
    var stories: [Story] = []

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        username = (try? c.decode(String.self, forKey: .username)) ?? ""
        stories = (try? c.decode([Story].self, forKey: .stories)) ?? []
    }
}

/// POST /stories/:id/like
struct StoryLikeResult: Codable {
    var liked: Bool = false
    var likes: Int = 0

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        liked = (try? c.decode(Bool.self, forKey: .liked)) ?? false
        likes = (try? c.decode(Int.self, forKey: .likes)) ?? 0
    }
}

// MARK: - Feed

struct StoryFeedEntry: Codable, Hashable, Identifiable {
    var username: String = ""
    var displayName: String = ""
    var avatar: String? = nil
    var count: Int = 0
    var latestAt: String = ""

    var id: String { username }

    init(username: String = "", displayName: String = "", avatar: String? = nil,
         count: Int = 0, latestAt: String = "") {
        self.username = username; self.displayName = displayName
        self.avatar = avatar; self.count = count; self.latestAt = latestAt
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        username = (try? c.decode(String.self, forKey: .username)) ?? ""
        displayName = (try? c.decode(String.self, forKey: .displayName)) ?? ""
        avatar = (try? c.decodeIfPresent(String.self, forKey: .avatar)) ?? nil
        count = (try? c.decode(Int.self, forKey: .count)) ?? 0
        latestAt = (try? c.decode(String.self, forKey: .latestAt)) ?? ""
    }
}

struct StoryFeedMe: Codable, Hashable {
    var username: String = ""
    var displayName: String = ""
    var avatar: String? = nil
    var hasStory: Bool = false
    var count: Int = 0
    var latestAt: String = ""

    init() {}

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        username = (try? c.decode(String.self, forKey: .username)) ?? ""
        displayName = (try? c.decode(String.self, forKey: .displayName)) ?? ""
        avatar = (try? c.decodeIfPresent(String.self, forKey: .avatar)) ?? nil
        hasStory = (try? c.decode(Bool.self, forKey: .hasStory)) ?? false
        count = (try? c.decode(Int.self, forKey: .count)) ?? 0
        latestAt = (try? c.decode(String.self, forKey: .latestAt)) ?? ""
    }
}

/// POST /stories/feed
struct StoryFeedResponse: Codable {
    var feed: [StoryFeedEntry] = []
    var me: StoryFeedMe = StoryFeedMe()

    init() {}

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        feed = (try? c.decode([StoryFeedEntry].self, forKey: .feed)) ?? []
        me = (try? c.decode(StoryFeedMe.self, forKey: .me)) ?? StoryFeedMe()
    }
}
