//
//  GroupManagement.swift
//  AllineChat
//
//  iOS port of the Android group-management + link-preview + file-upload
//  endpoints (server already supports all of these):
//
//    GET  /groups/:id                         → GroupDetails
//    POST /groups/update {groupId,name?,description?,avatar?,eventBanner?}
//    POST /groups/members/add {groupId,members[]}
//    POST /groups/members/remove {groupId,member}
//    POST /groups/settings {groupId,adminOnly?,requireApproval?}
//    POST /groups/events/add {groupId,title,at}
//    POST /groups/events/remove {groupId,eventId}
//    POST /groups/leave {groupId}
//    POST /chats/mute {chatId,muted}
//    GET  /link-preview?url=                   → LinkPreview
//    POST /upload/file?ext=  (raw bytes)       → {url}
//

import Foundation
import UIKit

// MARK: - Models

struct GroupEvent: Codable, Identifiable, Hashable {
    let id: String
    var title: String = ""
    /// Epoch millis as a string (timezone-safe), matching the Android client.
    var at: String = ""
    var createdBy: String = ""

    init(id: String, title: String = "", at: String = "", createdBy: String = "") {
        self.id = id; self.title = title; self.at = at; self.createdBy = createdBy
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        id = (try? c.decode(String.self, forKey: .id)) ?? UUID().uuidString
        title = (try? c.decodeIfPresent(String.self, forKey: .title)) ?? ""
        at = (try? c.decodeIfPresent(String.self, forKey: .at)) ?? ""
        createdBy = (try? c.decodeIfPresent(String.self, forKey: .createdBy)) ?? ""
    }

    /// Target time in ms since epoch, or nil if unparseable.
    var targetMs: Double? { Double(at) }
}

struct GroupDetails: Codable, Hashable {
    let id: String
    var name: String = ""
    var avatar: String? = nil
    var description: String = ""
    var creator: String = ""
    var participants: [String] = []
    var adminOnly: Bool = false
    var requireApproval: Bool = false
    var events: [GroupEvent] = []
    var eventBanner: String? = nil
    /// Owner-broadcast space. Authoritative copy — `/chats` rows don't always
    /// carry it, so ChatView reconciles against this once the detail lands.
    var isChannel: Bool = false
    /// "public" | "private". Public spaces are plaintext.
    var visibility: String? = nil
    /// Join code for the share link, when the space has one.
    var inviteCode: String? = nil
    /// Words that block a send client-side — enforced on-device (see
    /// ChatViewModel.bannedKeywordHit), not by the server: ordinary groups
    /// are E2E-encrypted, so the server never sees the plaintext to police it.
    var bannedKeywords: [String] = []

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        id = (try? c.decode(String.self, forKey: .id)) ?? ""
        name = (try? c.decodeIfPresent(String.self, forKey: .name)) ?? ""
        avatar = (try? c.decodeIfPresent(String.self, forKey: .avatar)) ?? nil
        description = (try? c.decodeIfPresent(String.self, forKey: .description)) ?? ""
        creator = (try? c.decodeIfPresent(String.self, forKey: .creator)) ?? ""
        participants = (try? c.decodeIfPresent([String].self, forKey: .participants)) ?? []
        adminOnly = (try? c.decodeIfPresent(Bool.self, forKey: .adminOnly)) ?? false
        requireApproval = (try? c.decodeIfPresent(Bool.self, forKey: .requireApproval)) ?? false
        events = (try? c.decodeIfPresent([GroupEvent].self, forKey: .events)) ?? []
        eventBanner = (try? c.decodeIfPresent(String.self, forKey: .eventBanner)) ?? nil
        isChannel = (try? c.decode(Bool.self, forKey: .isChannel)) ?? false
        visibility = (try? c.decodeIfPresent(String.self, forKey: .visibility)) ?? nil
        inviteCode = (try? c.decodeIfPresent(String.self, forKey: .inviteCode)) ?? nil
        bannedKeywords = (try? c.decodeIfPresent([String].self, forKey: .bannedKeywords)) ?? []
    }
}

struct LinkPreview: Codable, Hashable {
    var url: String = ""
    var title: String = ""
    var description: String = ""
    var image: String = ""
    var siteName: String = ""

    init(url: String = "", title: String = "", description: String = "", image: String = "", siteName: String = "") {
        self.url = url; self.title = title; self.description = description; self.image = image; self.siteName = siteName
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        url = (try? c.decodeIfPresent(String.self, forKey: .url)) ?? ""
        title = (try? c.decodeIfPresent(String.self, forKey: .title)) ?? ""
        description = (try? c.decodeIfPresent(String.self, forKey: .description)) ?? ""
        image = (try? c.decodeIfPresent(String.self, forKey: .image)) ?? ""
        siteName = (try? c.decodeIfPresent(String.self, forKey: .siteName)) ?? ""
    }
}

// MARK: - Networking

extension NetworkAPI {

    // ── Group detail / mutations (all return fresh GroupDetails) ──────────

    func getGroupDetails(groupId: String, token: String) async -> GroupDetails? {
        await getOptionalJSON(path: "/groups/\(groupId)", query: [], token: token)
    }

    func updateGroup(groupId: String,
                     name: String? = nil,
                     description: String? = nil,
                     avatar: String? = nil,
                     eventBanner: String? = nil,
                     token: String) async -> GroupDetails? {
        var body: [String: Any] = ["groupId": groupId]
        if let name { body["name"] = name }
        if let description { body["description"] = description }
        if let avatar { body["avatar"] = avatar }
        if let eventBanner { body["eventBanner"] = eventBanner }
        return await postReturningJSON(path: "/groups/update", body: body, token: token)
    }

    func addGroupMembers(groupId: String, members: [String], token: String) async -> GroupDetails? {
        await postReturningJSON(path: "/groups/members/add",
                                body: ["groupId": groupId, "members": members], token: token)
    }

    func removeGroupMember(groupId: String, member: String, token: String) async -> GroupDetails? {
        await postReturningJSON(path: "/groups/members/remove",
                                body: ["groupId": groupId, "member": member], token: token)
    }

    func setGroupSettings(
        groupId: String,
        adminOnly: Bool? = nil,
        requireApproval: Bool? = nil,
        bannedKeywords: [String]? = nil,
        token: String
    ) async -> GroupDetails? {
        var body: [String: Any] = ["groupId": groupId]
        if let adminOnly { body["adminOnly"] = adminOnly }
        if let requireApproval { body["requireApproval"] = requireApproval }
        if let bannedKeywords { body["bannedKeywords"] = bannedKeywords }
        return await postReturningJSON(path: "/groups/settings", body: body, token: token)
    }

    func addGroupEvent(groupId: String, title: String, at: String, token: String) async -> GroupDetails? {
        await postReturningJSON(path: "/groups/events/add",
                                body: ["groupId": groupId, "title": title, "at": at], token: token)
    }

    func removeGroupEvent(groupId: String, eventId: String, token: String) async -> GroupDetails? {
        await postReturningJSON(path: "/groups/events/remove",
                                body: ["groupId": groupId, "eventId": eventId], token: token)
    }

    func leaveGroup(groupId: String, token: String) async -> Bool {
        await postEmpty(path: "/groups/leave", body: ["groupId": groupId], token: token)
    }

    func setChatMuted(chatId: String, muted: Bool, token: String) async -> Bool {
        await postReturningBool(path: "/chats/mute", body: ["chatId": chatId, "muted": muted], token: token)
    }

    // ── Link preview (cached) ─────────────────────────────────────────────

    func getLinkPreview(url: String, token: String) async -> LinkPreview? {
        if let cached = await LinkPreviewCache.shared.get(url) { return cached }
        let preview: LinkPreview? = await getOptionalJSON(path: "/link-preview", query: [("url", url)], token: token)
        if let preview { await LinkPreviewCache.shared.set(url, preview) }
        return preview
    }

    // ── Generic file upload ───────────────────────────────────────────────

    func uploadFile(data: Data, ext: String, token: String) async -> String? {
        guard !data.isEmpty, data.count <= maxUploadBytes else { return nil }
        let cleanExt = ext.lowercased().filter { $0.isLetter || $0.isNumber }.prefix(8)
        var comps = URLComponents(url: baseURL.appendingPathComponent("upload/file"), resolvingAgainstBaseURL: false)!
        comps.queryItems = [URLQueryItem(name: "ext", value: String(cleanExt))]
        var req = URLRequest(url: comps.url!)
        req.httpMethod = "POST"
        req.setValue("application/octet-stream", forHTTPHeaderField: "Content-Type")
        req.setValue("Bearer \(token)", forHTTPHeaderField: "Authorization")
        req.httpBody = data
        do {
            let (respData, resp) = try await session.data(for: req)
            guard let http = resp as? HTTPURLResponse, (200...299).contains(http.statusCode) else { return nil }
            guard let json = try? JSONSerialization.jsonObject(with: respData) as? [String: Any],
                  let raw = json["url"] as? String, !raw.isEmpty else { return nil }
            if raw.hasPrefix("http") { return raw }
            return baseURL.appendingPathComponent(raw.hasPrefix("/") ? String(raw.dropFirst()) : raw).absoluteString
        } catch {
            return nil
        }
    }

    // ── Helpers ─────────────────────────────────────────────────────────

    func getOptionalJSON<T: Decodable>(path: String, query: [(String, String)], token: String?) async -> T? {
        var comps = URLComponents(url: baseURL.appendingPathComponent(path), resolvingAgainstBaseURL: false)!
        if !query.isEmpty { comps.queryItems = query.map { URLQueryItem(name: $0.0, value: $0.1) } }
        var req = URLRequest(url: comps.url!)
        req.httpMethod = "GET"
        req.setValue("application/json", forHTTPHeaderField: "Accept")
        if let token { req.setValue("Bearer \(token)", forHTTPHeaderField: "Authorization") }
        do {
            let (data, resp) = try await session.data(for: req)
            guard let http = resp as? HTTPURLResponse, (200...299).contains(http.statusCode) else { return nil }
            return try? decoder.decode(T.self, from: data)
        } catch {
            return nil
        }
    }

    func postReturningJSON<T: Decodable>(path: String, body: [String: Any], token: String?) async -> T? {
        var req = URLRequest(url: baseURL.appendingPathComponent(path))
        req.httpMethod = "POST"
        req.setValue("application/json", forHTTPHeaderField: "Content-Type")
        if let token { req.setValue("Bearer \(token)", forHTTPHeaderField: "Authorization") }
        req.httpBody = try? JSONSerialization.data(withJSONObject: body)
        do {
            let (data, resp) = try await session.data(for: req)
            guard let http = resp as? HTTPURLResponse, (200...299).contains(http.statusCode) else { return nil }
            return try? decoder.decode(T.self, from: data)
        } catch {
            return nil
        }
    }

    func postReturningBool(path: String, body: [String: Any], token: String?) async -> Bool {
        var req = URLRequest(url: baseURL.appendingPathComponent(path))
        req.httpMethod = "POST"
        req.setValue("application/json", forHTTPHeaderField: "Content-Type")
        if let token { req.setValue("Bearer \(token)", forHTTPHeaderField: "Authorization") }
        req.httpBody = try? JSONSerialization.data(withJSONObject: body)
        do {
            let (_, resp) = try await session.data(for: req)
            return (resp as? HTTPURLResponse).map { (200...299).contains($0.statusCode) } ?? false
        } catch {
            return false
        }
    }
}

// MARK: - Link preview cache

actor LinkPreviewCache {
    static let shared = LinkPreviewCache()
    private var cache: [String: LinkPreview] = [:]
    func get(_ url: String) -> LinkPreview? { cache[url] }
    func set(_ url: String, _ p: LinkPreview) { cache[url] = p }
}
