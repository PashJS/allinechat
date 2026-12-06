//
//  ProfileAPI.swift
//  AllineChat
//
//  Own-profile endpoints, matching Android's NetworkModule:
//
//      GET  /me                                   → MeProfile
//      POST /me/profile   {avatar,bio,profileMusic,profilePlaylist}  (proof)
//      POST /me/name      {name}                                     (proof)
//      POST /me/phone     {phoneNumber}                              (proof)
//      POST /me/username  {username}                                 (proof)
//      GET  /posts/:username                      → {username, posts}
//      POST /posts        {text, mediaUrl, mediaType}
//      POST /posts/:id/react | /edit | /delete
//
//  The `/me/*` writes are all `requireDeviceProof` server-side: a challenge
//  nonce signed by this device's key, sent as `X-Device-Proof: <nonce>.<sig>`.
//  Without it every profile edit comes back 403, which is why none of this
//  worked from iOS before.
//

import Foundation

// MARK: - Models

struct MeProfile: Codable {
    var id: String = ""
    var username: String = ""
    var name: String = ""
    var avatar: String? = nil
    var bio: String = ""
    /// Epoch ms when the next name / username change is allowed (0 = now).
    var nameChangeAllowedAt: Double = 0
    var usernameChangeAllowedAt: Double = 0
    var email: String? = nil
    var phoneNumber: String? = nil
    var maxEncryption: Bool = false

    init() {}

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        id = (try? c.decode(String.self, forKey: .id)) ?? ""
        username = (try? c.decode(String.self, forKey: .username)) ?? ""
        name = (try? c.decode(String.self, forKey: .name)) ?? ""
        avatar = (try? c.decodeIfPresent(String.self, forKey: .avatar)) ?? nil
        bio = (try? c.decode(String.self, forKey: .bio)) ?? ""
        nameChangeAllowedAt = (try? c.decode(Double.self, forKey: .nameChangeAllowedAt)) ?? 0
        usernameChangeAllowedAt = (try? c.decode(Double.self, forKey: .usernameChangeAllowedAt)) ?? 0
        email = (try? c.decodeIfPresent(String.self, forKey: .email)) ?? nil
        phoneNumber = (try? c.decodeIfPresent(String.self, forKey: .phoneNumber)) ?? nil
        maxEncryption = (try? c.decode(Bool.self, forKey: .maxEncryption)) ?? false
    }
}

/// One published song on a profile (Android's ProfileMusicDto).
struct ProfileMusicDTO: Codable, Hashable, Identifiable {
    var title: String = ""
    var artist: String = ""
    var url: String = ""
    var artUrl: String? = nil

    var id: String { url.isEmpty ? "\(title)|\(artist)" : url }

    init(title: String = "", artist: String = "", url: String = "", artUrl: String? = nil) {
        self.title = title; self.artist = artist; self.url = url; self.artUrl = artUrl
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        title = (try? c.decode(String.self, forKey: .title)) ?? ""
        artist = (try? c.decode(String.self, forKey: .artist)) ?? ""
        url = (try? c.decode(String.self, forKey: .url)) ?? ""
        artUrl = (try? c.decodeIfPresent(String.self, forKey: .artUrl)) ?? nil
    }

    var json: [String: Any] {
        var out: [String: Any] = ["title": title, "artist": artist, "url": url]
        if let artUrl { out["artUrl"] = artUrl }
        return out
    }
}

struct Post: Codable, Hashable, Identifiable {
    let id: String
    var username: String = ""
    var text: String = ""
    var mediaUrl: String? = nil
    var mediaType: String? = nil
    var createdAt: String = ""
    var editedAt: String? = nil
    var likes: Int = 0
    var myReaction: String? = nil

    var resolvedMedia: URL? { AvatarView.resolve(mediaUrl) }
    var isVideo: Bool { mediaType == "video" }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        if let s = try? c.decode(String.self, forKey: .id) { id = s }
        else if let i = try? c.decode(Int.self, forKey: .id) { id = String(i) }
        else { id = UUID().uuidString }
        username = (try? c.decode(String.self, forKey: .username)) ?? ""
        text = (try? c.decode(String.self, forKey: .text)) ?? ""
        mediaUrl = (try? c.decodeIfPresent(String.self, forKey: .mediaUrl)) ?? nil
        mediaType = (try? c.decodeIfPresent(String.self, forKey: .mediaType)) ?? nil
        createdAt = (try? c.decode(String.self, forKey: .createdAt)) ?? ""
        editedAt = (try? c.decodeIfPresent(String.self, forKey: .editedAt)) ?? nil
        likes = (try? c.decode(Int.self, forKey: .likes)) ?? 0
        myReaction = (try? c.decodeIfPresent(String.self, forKey: .myReaction)) ?? nil
    }
}

private struct PostsResponse: Codable {
    var posts: [Post] = []
    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        posts = (try? c.decode([Post].self, forKey: .posts)) ?? []
    }
}

private struct ChallengeResponse: Codable {
    var nonce: String = ""
    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        nonce = (try? c.decode(String.self, forKey: .nonce)) ?? ""
    }
}

// MARK: - API

extension NetworkAPI {

    // ── Device proof ──────────────────────────────────────────────────────

    /// `<nonce>.<signature>` for the `X-Device-Proof` header. Nil when this
    /// device has no key yet — the caller then gets a 403 rather than silently
    /// writing without proof.
    func deviceProof(token: String) async -> String? {
        var req = URLRequest(url: baseURL.appendingPathComponent("devices/challenge"))
        req.httpMethod = "POST"
        req.setValue("application/json", forHTTPHeaderField: "Content-Type")
        req.setValue("Bearer \(token)", forHTTPHeaderField: "Authorization")
        req.httpBody = try? JSONSerialization.data(withJSONObject: [:])
        guard let (data, resp) = try? await session.data(for: req),
              let http = resp as? HTTPURLResponse, (200...299).contains(http.statusCode),
              let challenge = try? decoder.decode(ChallengeResponse.self, from: data),
              !challenge.nonce.isEmpty,
              let signature = DeviceKeyStore.signChallenge(challenge.nonce)
        else { return nil }
        return "\(challenge.nonce).\(signature)"
    }

    /// POST with the device-proof header attached.
    func postProven(path: String, body: [String: Any], token: String) async -> Bool {
        var req = URLRequest(url: baseURL.appendingPathComponent(path))
        req.httpMethod = "POST"
        req.setValue("application/json", forHTTPHeaderField: "Content-Type")
        req.setValue("Bearer \(token)", forHTTPHeaderField: "Authorization")
        if let proof = await deviceProof(token: token) {
            req.setValue(proof, forHTTPHeaderField: "X-Device-Proof")
        }
        req.httpBody = try? JSONSerialization.data(withJSONObject: body)
        guard let (_, resp) = try? await session.data(for: req) else { return false }
        return (resp as? HTTPURLResponse).map { (200...299).contains($0.statusCode) } ?? false
    }

    // ── Profile ───────────────────────────────────────────────────────────

    func getMe(token: String) async -> MeProfile? {
        await getOptionalJSON(path: "/me", query: [], token: token)
    }

    /// Any subset. `clearMusic` / an empty `playlist` are distinct from nil —
    /// nil leaves the field alone, the others clear it.
    func updateProfile(
        avatar: String? = nil,
        bio: String? = nil,
        music: ProfileMusicDTO? = nil,
        clearMusic: Bool = false,
        playlist: [ProfileMusicDTO]? = nil,
        token: String
    ) async -> Bool {
        var body: [String: Any] = [:]
        if let avatar { body["avatar"] = avatar }
        if let bio { body["bio"] = bio }
        if clearMusic { body["profileMusic"] = NSNull() }
        else if let music { body["profileMusic"] = music.json }
        if let playlist { body["profilePlaylist"] = playlist.map(\.json) }
        guard !body.isEmpty else { return true }
        return await postProven(path: "/me/profile", body: body, token: token)
    }

    func updateDisplayName(_ name: String, token: String) async -> Bool {
        await postProven(path: "/me/name", body: ["name": name], token: token)
    }

    func updateUsername(_ username: String, token: String) async -> Bool {
        await postProven(path: "/me/username", body: ["username": username], token: token)
    }

    func updatePhone(_ phone: String, token: String) async -> Bool {
        await postProven(path: "/me/phone", body: ["phoneNumber": phone], token: token)
    }

    // ── Posts ─────────────────────────────────────────────────────────────

    func getPosts(username: String, token: String) async -> [Post] {
        let encoded = username.addingPercentEncoding(withAllowedCharacters: .urlPathAllowed) ?? username
        let response: PostsResponse? = await getOptionalJSON(path: "/posts/\(encoded)", query: [], token: token)
        return response?.posts ?? []
    }

    func createPost(text: String, mediaUrl: String?, mediaType: String?, token: String) async -> Bool {
        var body: [String: String] = ["text": text]
        if let mediaUrl { body["mediaUrl"] = mediaUrl }
        if let mediaType { body["mediaType"] = mediaType }
        return await postEmpty(path: "/posts", body: body, token: token)
    }

    func reactToPost(id: String, reaction: String?, token: String) async -> Bool {
        await postEmpty(path: "/posts/\(id)/react",
                        body: ["reaction": reaction ?? ""], token: token)
    }

    func deletePost(id: String, token: String) async -> Bool {
        await postProven(path: "/posts/\(id)/delete", body: [:], token: token)
    }
}

// MARK: - Birthday (local only)

/// Port of Android's BirthdayStore. The server has no birthday field, so this
/// is device-local on both platforms — same semantics, not an omission.
enum BirthdayStore {
    private static let key = "alline_birthday_dob"

    /// "yyyy-MM-dd", or nil when never set.
    static var dob: String? {
        get { UserDefaults.standard.string(forKey: key) }
        set {
            if let newValue { UserDefaults.standard.set(newValue, forKey: key) }
            else { UserDefaults.standard.removeObject(forKey: key) }
        }
    }

    static var date: Date? {
        guard let dob else { return nil }
        let f = DateFormatter()
        f.dateFormat = "yyyy-MM-dd"
        f.timeZone = TimeZone(identifier: "UTC")
        return f.date(from: dob)
    }

    static func set(_ date: Date) {
        let f = DateFormatter()
        f.dateFormat = "yyyy-MM-dd"
        f.timeZone = TimeZone(identifier: "UTC")
        dob = f.string(from: date)
    }

    /// Display form, e.g. "12 March 1998".
    static var display: String? {
        guard let date else { return nil }
        return date.formatted(.dateTime.day().month(.wide).year())
    }
}
