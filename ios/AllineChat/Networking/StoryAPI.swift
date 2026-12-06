//
//  StoryAPI.swift
//  AllineChat
//
//  The 24-hour story endpoints, matching Android's NetworkModule 1:1:
//
//      POST /stories                          {mediaUrl, mediaType}  → Story
//      POST /stories/feed                     {usernames[]}          → {feed, me}
//      GET  /stories/:username                                       → {username, stories}
//      POST /stories/:id/like                                        → {liked, likes}
//      POST /stories/:id/comments             {text}                 → StoryComment
//      POST /stories/:id/comments/:cid/like                          → {liked, likes}
//      POST /stories/:id/delete               (device proof)         → 200
//

import Foundation

extension NetworkAPI {

    /// Active (unexpired) stories for one author.
    func getStories(username: String, token: String) async -> [Story] {
        let encoded = username.addingPercentEncoding(withAllowedCharacters: .urlPathAllowed) ?? username
        let response: StoriesResponse? = await getOptionalJSON(
            path: "/stories/\(encoded)", query: [], token: token
        )
        return response?.stories ?? []
    }

    /// Batch "who has an active story" for a candidate set (my chats +
    /// contacts). One round-trip paints every ring in the app plus the inbox
    /// row. An empty candidate list makes the server fall back to everyone
    /// with an active story.
    func getStoriesFeed(candidates: [String], token: String) async -> StoryFeedResponse? {
        await postReturningJSON(
            path: "/stories/feed",
            body: ["usernames": candidates],
            token: token
        )
    }

    /// Publish. `mediaUrl` must already be hosted — upload through
    /// `uploadImageData` / `uploadVideoData` first.
    func addStory(mediaUrl: String, mediaType: String = "image", token: String) async -> Bool {
        await postEmpty(
            path: "/stories",
            body: ["mediaUrl": mediaUrl, "mediaType": mediaType],
            token: token
        )
    }

    /// Toggle my like. Returns the server's new truth, not an optimistic guess.
    func likeStory(id: String, token: String) async -> StoryLikeResult? {
        await postReturningJSON(path: "/stories/\(id)/like", body: [:], token: token)
    }

    func addStoryComment(storyId: String, text: String, token: String) async -> StoryComment? {
        await postReturningJSON(
            path: "/stories/\(storyId)/comments",
            body: ["text": text],
            token: token
        )
    }

    func likeStoryComment(storyId: String, commentId: String, token: String) async -> StoryLikeResult? {
        await postReturningJSON(
            path: "/stories/\(storyId)/comments/\(commentId)/like",
            body: [:],
            token: token
        )
    }

    /// Delete one of my own stories before it expires.
    func deleteStory(id: String, token: String) async -> Bool {
        await postEmpty(path: "/stories/\(id)/delete", body: [:], token: token)
    }
}
