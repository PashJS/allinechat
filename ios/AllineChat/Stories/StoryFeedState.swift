//
//  StoryFeedState.swift
//  AllineChat
//
//  Port of Android's StoryFeedState.kt — one observable index of "who has an
//  active story", so a ring can be painted anywhere an avatar appears (inbox
//  row, chats, contacts) from a single source of truth.
//
//  Seen/unseen is LOCAL: we remember the newest story timestamp already viewed
//  per author. If the server reports something newer, the ring shows bright;
//  otherwise grey. Persisted, so it survives relaunch — same behaviour as the
//  Android client and the web one.
//

import SwiftUI
import Observation

@MainActor
@Observable
final class StoryFeedState {
    static let shared = StoryFeedState()

    /// username(lowercased) → feed entry.
    private(set) var entries: [String: StoryFeedEntry] = [:]
    /// username(lowercased) → ISO timestamp viewed up to. Persisted.
    private var seenAt: [String: String] = [:]

    /// The signed-in user's own story status, for the "Your Story" cell.
    private(set) var myHasStory = false
    private(set) var myLatestAt = ""

    /// True while a story is uploading — the "Your Story" ring whirls and
    /// settles the moment it lands.
    var publishing = false

    /// Screen rect of each story circle, captured as the row lays out, so the
    /// viewer can play its open/close scale from the exact circle tapped.
    var cellBounds: [String: CGRect] = [:]

    func setBounds(_ rect: CGRect, for username: String) {
        cellBounds[norm(username)] = rect
    }

    func bounds(for username: String) -> CGRect? { cellBounds[norm(username)] }

    private static let seenKey = "alline_story_seen"

    private init() {
        seenAt = (UserDefaults.standard.dictionary(forKey: Self.seenKey) as? [String: String]) ?? [:]
    }

    private func norm(_ username: String) -> String {
        username.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
    }

    // MARK: - Queries

    func hasStory(_ username: String) -> Bool { entries[norm(username)] != nil }

    /// Does this author have something newer than what we've already viewed?
    func isUnseen(_ username: String) -> Bool {
        let u = norm(username)
        guard let latest = entries[u]?.latestAt else { return false }
        guard let seen = seenAt[u] else { return true }
        return latest > seen
    }

    func entry(for username: String) -> StoryFeedEntry? { entries[norm(username)] }

    var hasAny: Bool { !entries.isEmpty }

    /// Authors with stories: unseen first, then most recent first. This is also
    /// the swipe order in the viewer.
    var orderedAuthors: [StoryFeedEntry] {
        entries.values.sorted { a, b in
            let ua = isUnseen(a.username), ub = isUnseen(b.username)
            if ua != ub { return ua && !ub }
            return a.latestAt > b.latestAt
        }
    }

    // MARK: - Mutation

    /// Mark this author seen up to their newest active story.
    func markSeen(_ username: String) {
        guard let latest = entries[norm(username)]?.latestAt else { return }
        markSeen(username, upTo: latest)
    }

    func markSeen(_ username: String, upTo latestISO: String) {
        guard !latestISO.isEmpty else { return }
        let u = norm(username)
        if let current = seenAt[u], current >= latestISO { return }
        seenAt[u] = latestISO
        UserDefaults.standard.set(seenAt, forKey: Self.seenKey)
    }

    /// Replace the feed from a server response.
    func apply(_ response: StoryFeedResponse) {
        var next: [String: StoryFeedEntry] = [:]
        for entry in response.feed {
            let u = norm(entry.username)
            guard !u.isEmpty, !entry.latestAt.isEmpty else { continue }
            next[u] = entry
        }
        entries = next
        myHasStory = response.me.hasStory
        myLatestAt = response.me.latestAt
    }

    func clear() {
        entries = [:]
        myHasStory = false
        myLatestAt = ""
    }

    /// Sign-out: drop the local seen map too, so the next account doesn't
    /// inherit "already viewed" for authors it has never seen.
    func resetForSignOut() {
        clear()
        seenAt = [:]
        UserDefaults.standard.removeObject(forKey: Self.seenKey)
    }

    // MARK: - Loading

    /// Refresh from the server. `candidates` should be the people worth asking
    /// about — chat peers and saved contacts.
    func refresh(candidates: [String], appState: AppState) async {
        guard let token = appState.authToken else { return }
        guard let response = await NetworkAPI.shared.getStoriesFeed(candidates: candidates, token: token)
        else { return }   // leave the last good feed in place on failure
        apply(response)
    }
}
