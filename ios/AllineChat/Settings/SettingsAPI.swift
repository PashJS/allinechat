//
//  SettingsAPI.swift
//  AllineChat
//
//  Every endpoint behind Settings that wasn't already wired: Privacy, Security
//  (max-encryption), Age assurance, Family Link + Screen Time, Secret Chat, and
//  device-linking (QR sign-in). Routes and payload shapes are taken verbatim
//  from server/src/index.ts, server/src/age.ts and server/src/family.ts — none
//  of this is guessed.
//

import Foundation

// MARK: - Privacy

/// Server-side audience prefs (GET/POST /me/privacy). Mirrors Android's
/// PrivacyAudiencePrefs exactly.
struct PrivacyAudiencePrefs: Codable, Equatable {
    var lastSeen: String = "Everyone"
    var profilePhoto: String = "Everyone"
    var about: String = "Everyone"
    var readReceipts: String = "Everyone"
    var silenceUnknown: Bool = false

    init() {}

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        lastSeen = (try? c.decode(String.self, forKey: .lastSeen)) ?? "Everyone"
        profilePhoto = (try? c.decode(String.self, forKey: .profilePhoto)) ?? "Everyone"
        about = (try? c.decode(String.self, forKey: .about)) ?? "Everyone"
        readReceipts = (try? c.decode(String.self, forKey: .readReceipts)) ?? "Everyone"
        silenceUnknown = (try? c.decode(Bool.self, forKey: .silenceUnknown)) ?? false
    }

    var json: [String: Any] {
        ["lastSeen": lastSeen, "profilePhoto": profilePhoto, "about": about,
         "readReceipts": readReceipts, "silenceUnknown": silenceUnknown]
    }
}

extension NetworkAPI {
    func getPrivacyPrefs(token: String) async -> PrivacyAudiencePrefs? {
        await getOptionalJSON(path: "/me/privacy", query: [], token: token)
    }

    func setPrivacyPrefs(_ prefs: PrivacyAudiencePrefs, token: String) async -> PrivacyAudiencePrefs? {
        var req = URLRequest(url: baseURL.appendingPathComponent("me/privacy"))
        req.httpMethod = "POST"
        req.setValue("application/json", forHTTPHeaderField: "Content-Type")
        req.setValue("Bearer \(token)", forHTTPHeaderField: "Authorization")
        req.httpBody = try? JSONSerialization.data(withJSONObject: prefs.json)
        guard let (data, resp) = try? await session.data(for: req),
              let http = resp as? HTTPURLResponse, (200...299).contains(http.statusCode)
        else { return nil }
        return try? decoder.decode(PrivacyAudiencePrefs.self, from: data)
    }
}

// MARK: - Security (max encryption)

extension NetworkAPI {
    /// POST /me/max-encryption {enabled, password}. Server-authoritative;
    /// the client mirrors the verdict rather than deciding it locally. The
    /// password is required for BOTH directions, not just turning it on —
    /// the server re-checks it server-side either way.
    func setMaxEncryption(_ enabled: Bool, password: String, token: String) async -> Bool {
        await postEmpty(
            path: "/me/max-encryption",
            body: ["enabled": enabled ? "true" : "false", "password": password],
            token: token
        )
    }
}

// MARK: - Age assurance

struct AgeRecord: Codable, Equatable {
    var verified: Bool = false
    var band: String = ""
    var method: String = ""
    var at: Double = 0

    init() {}

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        verified = (try? c.decode(Bool.self, forKey: .verified)) ?? false
        band = (try? c.decode(String.self, forKey: .band)) ?? ""
        method = (try? c.decode(String.self, forKey: .method)) ?? ""
        at = (try? c.decode(Double.self, forKey: .at)) ?? 0
    }
}

extension NetworkAPI {
    func getAgeStatus(token: String) async -> AgeRecord? {
        await getOptionalJSON(path: "/age/v1/status", query: [], token: token)
    }

    /// Tier 4 fallback (server/src/age.ts:167): the client computes the age
    /// itself and sends only that — never the date of birth.
    func declareAge(_ age: Int, token: String) async -> (AgeRecord?, String?) {
        var req = URLRequest(url: baseURL.appendingPathComponent("age/v1/declare"))
        req.httpMethod = "POST"
        req.setValue("application/json", forHTTPHeaderField: "Content-Type")
        req.setValue("Bearer \(token)", forHTTPHeaderField: "Authorization")
        req.httpBody = try? JSONSerialization.data(withJSONObject: ["age": age])
        guard let (data, resp) = try? await session.data(for: req),
              let http = resp as? HTTPURLResponse
        else { return (nil, "network") }
        let record = try? decoder.decode(AgeRecord.self, from: data)
        if (200...299).contains(http.statusCode) { return (record, nil) }
        let err = (try? JSONSerialization.jsonObject(with: data) as? [String: Any])?["error"] as? String
        return (record, err ?? "http_\(http.statusCode)")
    }

    func resetAge(token: String) async -> AgeRecord? {
        var req = URLRequest(url: baseURL.appendingPathComponent("age/v1/reset"))
        req.httpMethod = "POST"
        req.setValue("application/json", forHTTPHeaderField: "Content-Type")
        req.setValue("Bearer \(token)", forHTTPHeaderField: "Authorization")
        req.httpBody = try? JSONSerialization.data(withJSONObject: [:])
        guard let (data, resp) = try? await session.data(for: req),
              let http = resp as? HTTPURLResponse, (200...299).contains(http.statusCode)
        else { return nil }
        return try? decoder.decode(AgeRecord.self, from: data)
    }
}

// MARK: - Family Link + Screen Time

struct FamilyLinkEntry: Codable, Hashable, Identifiable {
    var parent: String = ""
    var child: String = ""
    var status: String = ""
    var requestedAt: Double = 0
    var acceptedAt: Double = 0
    var childName: String = ""
    var parentName: String = ""
    var id: String { "\(parent)-\(child)" }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        parent = (try? c.decode(String.self, forKey: .parent)) ?? ""
        child = (try? c.decode(String.self, forKey: .child)) ?? ""
        status = (try? c.decode(String.self, forKey: .status)) ?? ""
        requestedAt = (try? c.decode(Double.self, forKey: .requestedAt)) ?? 0
        acceptedAt = (try? c.decode(Double.self, forKey: .acceptedAt)) ?? 0
        childName = (try? c.decode(String.self, forKey: .childName)) ?? ""
        parentName = (try? c.decode(String.self, forKey: .parentName)) ?? ""
    }
}

struct FamilySummary: Codable {
    var children: [FamilyLinkEntry] = []
    var guardians: [FamilyLinkEntry] = []
    var pendingOutgoing: [FamilyLinkEntry] = []
    var pendingIncoming: [FamilyLinkEntry] = []

    init() {}

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        children = (try? c.decode([FamilyLinkEntry].self, forKey: .children)) ?? []
        guardians = (try? c.decode([FamilyLinkEntry].self, forKey: .guardians)) ?? []
        pendingOutgoing = (try? c.decode([FamilyLinkEntry].self, forKey: .pendingOutgoing)) ?? []
        pendingIncoming = (try? c.decode([FamilyLinkEntry].self, forKey: .pendingIncoming)) ?? []
    }
}

struct ScreenTimeRule: Codable, Hashable, Identifiable {
    var id: String = ""
    var kind: String = "schedule"   // "schedule" | "manual"
    var startMin: Int = 0
    var endMin: Int = 0
    var durationMin: Int = 0
    var createdAt: Double = 0
    var createdBy: String = ""
    var active: Bool = true

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        id = (try? c.decode(String.self, forKey: .id)) ?? UUID().uuidString
        kind = (try? c.decode(String.self, forKey: .kind)) ?? "schedule"
        startMin = (try? c.decode(Int.self, forKey: .startMin)) ?? 0
        endMin = (try? c.decode(Int.self, forKey: .endMin)) ?? 0
        durationMin = (try? c.decode(Int.self, forKey: .durationMin)) ?? 0
        createdAt = (try? c.decode(Double.self, forKey: .createdAt)) ?? 0
        createdBy = (try? c.decode(String.self, forKey: .createdBy)) ?? ""
        active = (try? c.decode(Bool.self, forKey: .active)) ?? true
    }
}

struct ScreenTimePolicy: Codable {
    var target: String = ""
    var rules: [ScreenTimeRule] = []
    var history: [ScreenTimeRule] = []
    var editable: Bool = false

    init() {}

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        target = (try? c.decode(String.self, forKey: .target)) ?? ""
        rules = (try? c.decode([ScreenTimeRule].self, forKey: .rules)) ?? []
        history = (try? c.decode([ScreenTimeRule].self, forKey: .history)) ?? []
        editable = (try? c.decode(Bool.self, forKey: .editable)) ?? false
    }
}

extension NetworkAPI {
    func getFamilyLinks(token: String) async -> FamilySummary? {
        await getOptionalJSON(path: "/family/v1/links", query: [], token: token)
    }

    /// Parent → send a link request to an existing account. The child must
    /// accept it on their own device.
    func requestFamilyLink(username: String, email: String, password: String, token: String) async -> (FamilySummary?, String?) {
        await postJSONExpectingObject(
            path: "/family/v1/link/request",
            body: ["username": username, "email": email, "password": password],
            token: token
        )
    }

    /// Child → accept, re-proving their own password.
    func acceptFamilyLink(parent: String, password: String, token: String) async -> (FamilySummary?, String?) {
        await postJSONExpectingObject(
            path: "/family/v1/link/accept",
            body: ["parent": parent, "password": password],
            token: token
        )
    }

    func declineFamilyLink(parent: String, token: String) async -> Bool {
        await postEmpty(path: "/family/v1/link/decline", body: ["parent": parent], token: token)
    }

    /// Parent → create a brand-new child account, linked immediately.
    func createChildAccount(username: String, email: String, password: String, token: String) async -> (String?, String?) {
        var req = URLRequest(url: baseURL.appendingPathComponent("family/v1/child/create"))
        req.httpMethod = "POST"
        req.setValue("application/json", forHTTPHeaderField: "Content-Type")
        req.setValue("Bearer \(token)", forHTTPHeaderField: "Authorization")
        req.httpBody = try? JSONSerialization.data(withJSONObject: ["username": username, "email": email, "password": password])
        guard let (data, resp) = try? await session.data(for: req),
              let http = resp as? HTTPURLResponse
        else { return (nil, "network") }
        let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any]
        if (200...299).contains(http.statusCode) { return (obj?["created"] as? String, nil) }
        return (nil, obj?["error"] as? String ?? "http_\(http.statusCode)")
    }

    func unlinkFamily(username: String, token: String) async -> Bool {
        await postEmpty(path: "/family/v1/unlink", body: ["username": username], token: token)
    }

    func getScreenTime(for user: String? = nil, token: String) async -> ScreenTimePolicy? {
        var query: [(String, String)] = []
        if let user { query.append(("user", user)) }
        return await getOptionalJSON(path: "/family/v1/screentime", query: query, token: token)
    }

    func setScreenTimeSchedule(target: String, startMin: Int, endMin: Int, token: String) async -> ScreenTimePolicy? {
        await postReturningJSON(
            path: "/family/v1/screentime",
            body: ["target": target, "kind": "schedule", "startMin": startMin, "endMin": endMin],
            token: token
        )
    }

    func setScreenTimeBudget(target: String, durationMin: Int, token: String) async -> ScreenTimePolicy? {
        await postReturningJSON(
            path: "/family/v1/screentime",
            body: ["target": target, "kind": "manual", "durationMin": durationMin],
            token: token
        )
    }

    func removeScreenTimeRule(target: String, id: String, token: String) async -> ScreenTimePolicy? {
        await postReturningJSON(
            path: "/family/v1/screentime/remove",
            body: ["target": target, "id": id],
            token: token
        )
    }

    /// POST that may 4xx with a JSON `{error}` body — the auth-limited family
    /// endpoints answer this way rather than a bare failure.
    private func postJSONExpectingObject<T: Decodable>(
        path: String, body: [String: Any], token: String
    ) async -> (T?, String?) {
        var req = URLRequest(url: baseURL.appendingPathComponent(path))
        req.httpMethod = "POST"
        req.setValue("application/json", forHTTPHeaderField: "Content-Type")
        req.setValue("Bearer \(token)", forHTTPHeaderField: "Authorization")
        req.httpBody = try? JSONSerialization.data(withJSONObject: body)
        guard let (data, resp) = try? await session.data(for: req),
              let http = resp as? HTTPURLResponse
        else { return (nil, "network") }
        if (200...299).contains(http.statusCode) {
            return (try? decoder.decode(T.self, from: data), nil)
        }
        let err = (try? JSONSerialization.jsonObject(with: data) as? [String: Any])?["error"] as? String
        return (nil, err ?? "http_\(http.statusCode)")
    }
}

// MARK: - Secret chats

extension NetworkAPI {
    func requestSecretChat(peer: String, token: String) async -> Bool {
        await postEmpty(path: "/chats/secret/request", body: ["peer": peer], token: token)
    }

    func approveSecretChat(peer: String, token: String) async -> Bool {
        await postEmpty(path: "/chats/secret/approve", body: ["peer": peer], token: token)
    }

    func declineSecretChat(peer: String, token: String) async -> Bool {
        await postEmpty(path: "/chats/secret/decline", body: ["peer": peer], token: token)
    }

    func endSecretChat(peer: String, token: String) async -> Bool {
        await postEmpty(path: "/chats/secret/off", body: ["peer": peer], token: token)
    }
}

// MARK: - QR sign-in (device-linking)

extension NetworkAPI {
    /// This device is already signed in and scanned a nonce shown by another
    /// browser/app. Authorises that nonce to sign in as this account.
    func claimLinkNonce(_ nonce: String, token: String) async -> (Bool, String?) {
        var req = URLRequest(url: baseURL.appendingPathComponent("link/claim"))
        req.httpMethod = "POST"
        req.setValue("application/json", forHTTPHeaderField: "Content-Type")
        req.setValue("Bearer \(token)", forHTTPHeaderField: "Authorization")
        req.httpBody = try? JSONSerialization.data(withJSONObject: ["nonce": nonce])
        guard let (data, resp) = try? await session.data(for: req),
              let http = resp as? HTTPURLResponse
        else { return (false, "network") }
        if (200...299).contains(http.statusCode) { return (true, nil) }
        let err = (try? JSONSerialization.jsonObject(with: data) as? [String: Any])?["error"] as? String
        return (false, err ?? "http_\(http.statusCode)")
    }
}
