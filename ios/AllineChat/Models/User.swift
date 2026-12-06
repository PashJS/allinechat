//
//  User.swift
//  AllineChat
//
//  Mirror of the Android `UserInfo` data class. Field names match
//  exactly so the same JSON the server returns deserializes 1:1.
//

import Foundation

struct User: Codable, Hashable, Identifiable {
    let id: String
    let username: String
    let email: String?
    let avatar: String?
    /// The user's editable display name. `GET /search` returns it (falling
    /// back to the handle server-side); `GET /users` omits it entirely, so
    /// it stays optional and callers fall back to `username` themselves.
    let name: String?

    init(id: String, username: String, email: String? = nil, avatar: String? = nil, name: String? = nil) {
        self.id = id
        self.username = username
        self.email = email
        self.avatar = avatar
        self.name = name
    }

    // Tolerant decoder, same reasoning as ChatPreview: the directory and
    // search payloads carry different subsets of these keys, and a missing
    // one must not throw away the whole record.
    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        if let s = try? c.decode(String.self, forKey: .id) { id = s }
        else if let i = try? c.decode(Int.self, forKey: .id) { id = String(i) }
        else { id = UUID().uuidString }
        username = (try? c.decode(String.self, forKey: .username)) ?? ""
        email = (try? c.decodeIfPresent(String.self, forKey: .email)) ?? nil
        avatar = (try? c.decodeIfPresent(String.self, forKey: .avatar)) ?? nil
        name = (try? c.decodeIfPresent(String.self, forKey: .name)) ?? nil
    }
}

/// Server response for /login + /register. Mirrors Android AuthResponse.
struct AuthResponse: Codable {
    let success: Bool
    let error: String?
    let user: User?
    let token: String?
}
