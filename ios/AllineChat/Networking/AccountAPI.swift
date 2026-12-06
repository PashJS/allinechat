//
//  AccountAPI.swift
//  AllineChat
//
//  Account/device/discovery endpoints, mirroring what Android + Windows use:
//
//      GET  /discover                          → { spaces: [DiscoverSpace] }
//      GET  /sessions                          → { sessions: [SessionInfo] }
//      POST /sessions/:tokenId/revoke          → { success }
//      POST /sessions/revoke-all {password}    → { success, revoked }
//      GET  /blocked                           → { blocked: [String] }
//      POST /block | /unblock {targetUsername} → { success }
//      POST /me/password {currentPassword,newPassword} → { success } | { error }
//      GET  /devices/me                        → { username, devices: [MyDevice] }
//      POST /devices/:id/approve|revoke {password} → { success, status }
//

import Foundation
import CryptoKit

// MARK: - Models (tolerant decoding, like ChatModels)

/// One public space from GET /discover — a channel or public group anyone can join.
struct DiscoverSpace: Codable, Identifiable, Hashable {
    let id: String
    let name: String
    let avatar: String?
    let description: String
    let isChannel: Bool
    let memberCount: Int
    let inviteCode: String?
    var joined: Bool

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        if let s = try? c.decode(String.self, forKey: .id) { id = s }
        else if let i = try? c.decode(Int.self, forKey: .id) { id = String(i) }
        else { id = UUID().uuidString }
        name = (try? c.decode(String.self, forKey: .name)) ?? ""
        avatar = (try? c.decodeIfPresent(String.self, forKey: .avatar)) ?? nil
        description = (try? c.decode(String.self, forKey: .description)) ?? ""
        isChannel = (try? c.decode(Bool.self, forKey: .isChannel)) ?? false
        memberCount = (try? c.decode(Int.self, forKey: .memberCount)) ?? 0
        inviteCode = (try? c.decodeIfPresent(String.self, forKey: .inviteCode)) ?? nil
        joined = (try? c.decode(Bool.self, forKey: .joined)) ?? false
    }
}

struct DiscoverResponse: Codable {
    let spaces: [DiscoverSpace]
    init(spaces: [DiscoverSpace]) { self.spaces = spaces }
    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        spaces = (try? c.decode([DiscoverSpace].self, forKey: .spaces)) ?? []
    }
}

/// One signed-in session from GET /sessions. Timestamps are ms-epoch.
struct SessionInfo: Codable, Identifiable, Hashable {
    var id: String { tokenId }
    let tokenId: String
    let deviceId: String
    let deviceLabel: String
    let isMain: Bool
    /// "displaying" | "background" | "offline" — live socket state.
    let status: String
    let location: String
    let createdAt: Double
    let lastSeenAt: Double
    let current: Bool

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        tokenId = (try? c.decode(String.self, forKey: .tokenId)) ?? UUID().uuidString
        deviceId = (try? c.decode(String.self, forKey: .deviceId)) ?? ""
        deviceLabel = (try? c.decode(String.self, forKey: .deviceLabel)) ?? "Device"
        isMain = (try? c.decode(Bool.self, forKey: .isMain)) ?? false
        status = (try? c.decode(String.self, forKey: .status)) ?? "offline"
        location = (try? c.decode(String.self, forKey: .location)) ?? ""
        createdAt = (try? c.decode(Double.self, forKey: .createdAt)) ?? 0
        lastSeenAt = (try? c.decode(Double.self, forKey: .lastSeenAt)) ?? 0
        current = (try? c.decode(Bool.self, forKey: .current)) ?? false
    }
}

struct SessionsResponse: Codable {
    let sessions: [SessionInfo]
    init(sessions: [SessionInfo]) { self.sessions = sessions }
    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        sessions = (try? c.decode([SessionInfo].self, forKey: .sessions)) ?? []
    }
}

struct BlockedResponse: Codable {
    let blocked: [String]
    init(blocked: [String]) { self.blocked = blocked }
    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        blocked = (try? c.decode([String].self, forKey: .blocked)) ?? []
    }
}

/// One of the account's E2E devices from GET /devices/me.
struct MyDevice: Codable, Identifiable, Hashable {
    var id: String { deviceId }
    let deviceId: String
    let label: String
    /// "trusted" | "pending" | "revoked"
    let status: String
    let addedAt: Double
    let fingerprint: String
    let isThisDevice: Bool
    /// Key transparency: an approver signs this device's keys, so it needs them.
    let publicKey: String
    let ikSign: String?
    let ikDh: String?
    let pq: Bool

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        deviceId = (try? c.decode(String.self, forKey: .deviceId)) ?? UUID().uuidString
        label = (try? c.decode(String.self, forKey: .label)) ?? "Device"
        status = (try? c.decode(String.self, forKey: .status)) ?? "pending"
        addedAt = (try? c.decode(Double.self, forKey: .addedAt)) ?? 0
        fingerprint = (try? c.decode(String.self, forKey: .fingerprint)) ?? ""
        isThisDevice = (try? c.decode(Bool.self, forKey: .isThisDevice)) ?? false
        publicKey = (try? c.decode(String.self, forKey: .publicKey)) ?? ""
        ikSign = try? c.decode(String.self, forKey: .ikSign)
        ikDh = try? c.decode(String.self, forKey: .ikDh)
        pq = (try? c.decode(Bool.self, forKey: .pq)) ?? false
    }
}

struct MyDevicesResponse: Codable {
    let devices: [MyDevice]
    let username: String?
    init(devices: [MyDevice]) { self.devices = devices; self.username = nil }
    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        devices = (try? c.decode([MyDevice].self, forKey: .devices)) ?? []
        username = try? c.decode(String.self, forKey: .username)
    }
}

// MARK: - Endpoints

extension NetworkAPI {

    // MARK: Discover

    func getDiscover(token: String) async -> [DiscoverSpace] {
        let r: DiscoverResponse = await getJSON(path: "/discover", query: [], token: token,
                                                defaultValue: DiscoverResponse(spaces: []))
        return r.spaces
    }

    // MARK: Sessions

    func getSessions(token: String) async -> [SessionInfo] {
        let r: SessionsResponse = await getJSON(path: "/sessions", query: [], token: token,
                                                defaultValue: SessionsResponse(sessions: []))
        return r.sessions
    }

    func revokeSession(tokenId: String, token: String) async -> Bool {
        await postEmpty(path: "/sessions/\(tokenId)/revoke", body: [:], token: token)
    }

    /// "Sign out everywhere" — password-gated; keeps the current session.
    func revokeAllSessions(password: String, token: String) async -> Bool {
        await postEmpty(path: "/sessions/revoke-all", body: ["password": password], token: token)
    }

    // MARK: Blocked contacts

    func getBlockedUsers(token: String) async -> [String] {
        let r: BlockedResponse = await getJSON(path: "/blocked", query: [], token: token,
                                               defaultValue: BlockedResponse(blocked: []))
        return r.blocked
    }

    func setUserBlocked(_ username: String, blocked: Bool, token: String) async -> Bool {
        await postEmpty(path: blocked ? "/block" : "/unblock",
                        body: ["targetUsername": username], token: token)
    }

    // MARK: Change password

    /// Returns nil on success, or a user-presentable error message. A success
    /// also signs out every OTHER session server-side.
    func changePassword(current: String, new: String, token: String) async -> String? {
        var req = URLRequest(url: baseURL.appendingPathComponent("/me/password"))
        req.httpMethod = "POST"
        req.setValue("application/json", forHTTPHeaderField: "Content-Type")
        req.setValue("Bearer \(token)", forHTTPHeaderField: "Authorization")
        req.httpBody = try? JSONSerialization.data(withJSONObject: [
            "currentPassword": current, "newPassword": new,
        ])
        do {
            let (data, resp) = try await session.data(for: req)
            let http = resp as? HTTPURLResponse
            if let http, (200...299).contains(http.statusCode) { return nil }
            let body = (try? JSONSerialization.jsonObject(with: data)) as? [String: Any]
            return (body?["error"] as? String) ?? "Couldn't change the password (\(http?.statusCode ?? -1))"
        } catch {
            return "Network error: \(error.localizedDescription)"
        }
    }

    // MARK: Devices

    func getMyDevices(token: String) async -> [MyDevice] {
        let r: MyDevicesResponse = await getJSON(path: "/devices/me", query: [], token: token,
                                                 defaultValue: MyDevicesResponse(devices: []))
        return r.devices
    }

    /// Approve or revoke one of the account's devices (password-gated).
    /// Returns nil on success, or an error message.
    func deviceAction(deviceId: String, approve: Bool, password: String, token: String) async -> String? {
        let path = "/devices/\(deviceId)/\(approve ? "approve" : "revoke")"
        var req = URLRequest(url: baseURL.appendingPathComponent(path))
        req.httpMethod = "POST"
        req.setValue("application/json", forHTTPHeaderField: "Content-Type")
        req.setValue("Bearer \(token)", forHTTPHeaderField: "Authorization")
        var body: [String: String] = ["password": password]
        // Key transparency: sign WHAT is being approved — this device id and its
        // keys. The public log records it; the account's other devices check it.
        if approve {
            let me: MyDevicesResponse = await getJSON(path: "/devices/me", query: [], token: token,
                                                      defaultValue: MyDevicesResponse(devices: []))
            if let user = me.username, let d = me.devices.first(where: { $0.deviceId == deviceId }), !d.publicKey.isEmpty {
                let hash = SHA256.hash(data: Data((d.publicKey + "|" + (d.ikSign ?? "") + "|" + (d.ikDh ?? "") + (d.pq ? "|pq" : "")).utf8))
                    .map { String(format: "%02x", $0) }.joined()
                let msg = "AllineKT v1 add|" + user.lowercased() + "|" + deviceId + "|" + hash
                if let sig = DeviceKeyStore.signChallenge(Data(msg.utf8).base64EncodedString()) { body["ktSig"] = sig }
            }
        }
        req.httpBody = try? JSONSerialization.data(withJSONObject: body)
        do {
            let (data, resp) = try await session.data(for: req)
            let http = resp as? HTTPURLResponse
            if let http, (200...299).contains(http.statusCode) { return nil }
            let body = (try? JSONSerialization.jsonObject(with: data)) as? [String: Any]
            return (body?["error"] as? String) ?? "Action failed (\(http?.statusCode ?? -1))"
        } catch {
            return "Network error: \(error.localizedDescription)"
        }
    }
}
