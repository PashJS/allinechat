//
//  UserDirectory.swift
//  AllineChat
//
//  One place that answers "what does this Alline user actually look
//  like, and what are they actually called?" — so no screen has to
//  invent a letter tile or fall back to the raw @handle when the
//  server already holds a real photo and a real name.
//
//  Two server sources, because neither alone is enough:
//
//    GET /users            → every user's id + avatar (one round trip,
//                            already filtered by each user's Privacy →
//                            "Profile Photo" audience). No `name`.
//    GET /search?username= → one user's `name` AND avatar.
//
//  So: the directory sweep paints avatars in bulk, and names are filled
//  in per-handle on demand and cached for the session. Anything already
//  known (a chat peer's `displayName`, say) can be handed straight in
//  with `note(...)` so it never costs a request at all.
//

import Foundation
import Observation

@MainActor
@Observable
final class UserDirectory {

    static let shared = UserDirectory()

    /// lowercased username → avatar path/URL as the server gave it.
    private(set) var avatars: [String: String] = [:]
    /// lowercased username → display name.
    private(set) var names: [String: String] = [:]

    /// Handles we've already asked `/search` about, successful or not, so a
    /// user with no name set doesn't get re-fetched on every list refresh.
    private var resolvedNames: Set<String> = []
    private var lastBulkRefresh: Date?

    private init() {}

    // MARK: - Lookup

    func avatar(for username: String) -> String? {
        avatars[key(username)]
    }

    /// The real name if the server has one, else nil — callers decide
    /// whether to fall back to the handle or to a locally saved label.
    func name(for username: String) -> String? {
        let n = names[key(username)]
        return (n?.isEmpty ?? true) ? nil : n
    }

    /// Record something a payload already told us (e.g. `/chats` hands over
    /// both `displayName` and `avatar` for every 1:1 peer). Free, and it
    /// keeps those handles out of the per-user `/search` queue.
    func note(username: String, name: String?, avatar: String?) {
        let k = key(username)
        guard !k.isEmpty else { return }
        if let avatar, !avatar.isEmpty { avatars[k] = avatar }
        if let name, !name.isEmpty, name.caseInsensitiveCompare(k) != .orderedSame {
            names[k] = name
            resolvedNames.insert(k)
        }
    }

    // MARK: - Fetch

    /// Bulk avatar sweep. Cheap enough to call on every screen appearance,
    /// but throttled so tab-switching doesn't hammer `/users`.
    func refreshDirectory(token: String, minInterval: TimeInterval = 120) async {
        if let last = lastBulkRefresh, Date().timeIntervalSince(last) < minInterval { return }
        lastBulkRefresh = Date()
        let users = await NetworkAPI.shared.getUsers(token: token)
        guard !users.isEmpty else { return }
        for u in users {
            let k = key(u.username)
            guard !k.isEmpty else { continue }
            if let a = u.avatar, !a.isEmpty { avatars[k] = a }
            if let n = u.name, !n.isEmpty { names[k] = n; resolvedNames.insert(k) }
        }
    }

    /// Fill in real names for handles the bulk sweep couldn't cover.
    /// Only unknown handles cost a request, and each is asked once.
    func resolveNames(for usernames: [String], token: String) async {
        let pending = Set(usernames.map(key))
            .filter { !$0.isEmpty && !resolvedNames.contains($0) }
        guard !pending.isEmpty else { return }

        // Mark up front: two lists refreshing at once shouldn't both queue
        // the same handle.
        resolvedNames.formUnion(pending)

        await withTaskGroup(of: (String, User?).self) { group in
            for handle in pending {
                group.addTask {
                    let response = await NetworkAPI.shared.searchUser(username: handle, token: token)
                    return (handle, response.user)
                }
            }
            for await (handle, user) in group {
                guard let user else { continue }
                if let n = user.name, !n.isEmpty, n.caseInsensitiveCompare(handle) != .orderedSame {
                    names[handle] = n
                }
                if let a = user.avatar, !a.isEmpty { avatars[handle] = a }
            }
        }
    }

    private func key(_ username: String) -> String {
        username
            .trimmingCharacters(in: .whitespacesAndNewlines)
            .trimmingCharacters(in: CharacterSet(charactersIn: "@"))
            .lowercased()
    }
}
