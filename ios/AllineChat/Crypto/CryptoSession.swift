//
//  CryptoSession.swift
//  AllineChat
//
//  Ties the E2E pieces together for the UI:
//   • registers this device with the server (challenge → sign → register)
//   • fetches + caches peers' trusted device keys
//   • encrypt(text, to:) wraps for every trusted recipient + own device,
//     falling back to plaintext when neither side has keys (same rule as
//     Android's `encryptForSend`)
//   • decrypt(text, isFromMe:) unwraps incoming [E2E2]/[E2E]
//
//  IMPORTANT: a freshly-registered device is `pending` until an existing
//  trusted device approves it (Android: Settings ▸ Devices, compare the
//  6-digit code). Until then it won't appear in peers' trusted lists, so
//  incoming messages can't be decrypted (shown as "[unable to decrypt]")
//  and outgoing falls back to plaintext.
//

import Foundation
import Security
import UIKit

// MARK: - Device API

extension NetworkAPI {

    struct DeviceChallengeResponse: Decodable { let nonce: String }
    struct TrustedDeviceDTO: Decodable {
        let deviceId: String
        let publicKey: String
        /// 3 once the device has published E2E3 keys. Chats use E2E3 only
        /// when EVERY device on both sides is at 3.
        let e2e: Int?
        let ikDh: String?
        let ikSign: String?
        /// Publishes ML-KEM prekeys (and the key log says so).
        let pq: Bool?
    }
    struct TrustedDevicesResponse: Decodable { let username: String; let devices: [TrustedDeviceDTO] }

    /// Two-step proof-of-possession registration (matches Android
    /// NetworkModule.registerDevice).
    func registerDevice(deviceId: String, publicKey: String, label: String, token: String) async -> Bool {
        guard let nonce = await deviceChallenge(token: token),
              let signature = DeviceKeyStore.signChallenge(nonce)
        else { return false }
        return await postEmpty(
            path: "/devices/register",
            body: [
                "deviceId": deviceId,
                "publicKey": publicKey,
                "label": label,
                "nonce": nonce,
                "signature": signature,
            ],
            token: token
        )
    }

    private func deviceChallenge(token: String) async -> String? {
        var req = URLRequest(url: baseURL.appendingPathComponent("/devices/challenge"))
        req.httpMethod = "POST"
        req.setValue("Bearer \(token)", forHTTPHeaderField: "Authorization")
        req.setValue("application/json", forHTTPHeaderField: "Content-Type")
        do {
            let (data, _) = try await session.data(for: req)
            return (try? decoder.decode(DeviceChallengeResponse.self, from: data))?.nonce
        } catch {
            return nil
        }
    }

    /// A peer's TRUSTED devices (pending/revoked excluded server-side).
    func trustedDevices(username: String, token: String) async -> [TrustedDeviceDTO] {
        let resp = await getJSON(
            path: "/devices/\(username)",
            query: [],
            token: token,
            defaultValue: TrustedDevicesResponse(username: "", devices: [])
        )
        // Every fetched list feeds E2E3's device registry (owner, protocol,
        // identity) — decrypt runs synchronously and can't fetch.
        if !resp.devices.isEmpty { E2E3Session.shared.noteDevices(owner: username, resp.devices) }
        return resp.devices
    }
}

// MARK: - Session

@MainActor
final class CryptoSession {
    static let shared = CryptoSession()

    private(set) var registered = false

    /// A cached trusted-device list plus when it was fetched. Reusing this
    /// across sends is what makes messaging fast: without it every send paid
    /// a network round-trip per participant just to look up keys (the
    /// iOS→Android send lag). Freshness comes from the live
    /// `peer:device-list-updated` / `device:list-updated` socket events, which
    /// call `invalidate(_:)` / `invalidateAll()`; the TTL is only a backstop
    /// in case a socket frame is ever missed.
    private struct CachedDevices {
        let devices: [(deviceId: String, publicKey: SecKey)]
        let at: Date
    }
    private var trustedCache: [String: CachedDevices] = [:]
    /// Backstop expiry — real invalidation is event-driven (see above).
    private let cacheTTL: TimeInterval = 600

    /// Register this install once after sign-in. Idempotent server-side.
    func registerDevice(appState: AppState) async {
        guard !registered, let token = appState.authToken else { return }
        let label = UIDevice.current.name
        // RSA-2048 generation (first launch) is expensive — generate/load
        // the key OFF the main actor so it can't stall the UI right as Home
        // appears (which can show as a white/blank screen on launch).
        let spki = await Task.detached(priority: .userInitiated) {
            DeviceKeyStore.publicKeySPKIBase64()
        }.value
        guard let spki else { return }
        registered = await NetworkAPI.shared.registerDevice(
            deviceId: DeviceKeyStore.deviceId, publicKey: spki, label: label, token: token
        )
        if registered { await startE2E3(appState: appState) }
    }

    /// Bring up E2E3 once this device is trusted (publishing its keys needs the
    /// device proof). Cheap no-op once running; any failure leaves E2E2 in use.
    func startE2E3(appState: AppState) async {
        guard !E2E3Session.shared.ready, let token = appState.authToken,
              let me = appState.currentUser?.username,
              await isOwnDeviceTrusted(appState: appState) else { return }
        await E2E3Session.shared.start(username: me, deviceId: DeviceKeyStore.deviceId, token: token)
    }

    /// Is THIS install trusted on the server yet? (Its deviceId appears in the
    /// account's own trusted-device list.) Until it is, peers won't wrap to us
    /// and we can't read their E2E messages — the UI surfaces an approve hint.
    func isOwnDeviceTrusted(appState: AppState) async -> Bool {
        guard let token = appState.authToken, let me = appState.currentUser?.username else { return false }
        let own = await trusted(me, token: token, useCache: false)
        return own.contains { $0.deviceId == DeviceKeyStore.deviceId }
    }

    /// This device's 6-digit verification code ("123 456"), shown so the user
    /// can match it when approving from their main device.
    nonisolated var ownDeviceCode: String? {
        guard let raw = DeviceKeyStore.ownFingerprint() else { return nil }
        let s = raw.count == 6 ? raw : String((raw + "000000").prefix(6))
        return "\(s.prefix(3)) \(s.suffix(3))"
    }

    /// Decrypt an inbound message body for display. Plaintext passes
    /// through; failures return nil (caller shows a placeholder).
    nonisolated func decrypt(_ text: String, isFromMe: Bool) -> String? {
        guard E2ECrypto.isEncrypted(text) else { return text }
        // E2E3: the ratchet keeps its own keys; sender is found from the envelope.
        if E2E3P.isRatchetEnvelope(text) { return E2E3Session.shared.decrypt(text) }
        guard let priv = DeviceKeyStore.privateKey() else { return nil }
        return E2ECrypto.decrypt(
            text, ownDeviceId: DeviceKeyStore.deviceId, ownPrivateKey: priv, isFromMe: isFromMe
        )
    }

    /// Encrypt an outbound body for the peer's + our own trusted devices.
    /// Returns nil when it can't be sent securely — this device isn't approved
    /// yet, no keys are known, or sealing failed. It used to fall back to
    /// PLAINTEXT in every one of those cases, which let a missing device list
    /// turn a message into cleartext without a word. A send that fails loudly is
    /// recoverable; one that goes out readable is not.
    func encrypt(_ plaintext: String, to peer: String, myUsername: String, appState: AppState) async -> String? {
        if plaintext.isEmpty { return plaintext }
        guard let token = appState.authToken else { return nil }
        // Look up our own + the peer's device sets from the cache (the common
        // case — prewarmed on chat open and kept correct by the device-list
        // socket events). This replaces the old two-network-round-trips-per-
        // send path that made iOS→Android messaging feel laggy: a warm cache
        // means the send fires immediately. A stale cache can't strand the
        // recipient — the server pushes `peer:device-list-updated` the moment
        // a peer's set changes, and a failed inbound decrypt drops the entry.
        let ownDevices = await trusted(myUsername, token: token, useCache: true)
        // Only encrypt once THIS device is approved (present in our own
        // trusted set) — otherwise we'd wrap to everyone but ourselves and
        // couldn't read our own message, so fall back to plaintext (Android
        // renders plaintext fine) until approval.
        guard ownDevices.contains(where: { $0.deviceId == DeviceKeyStore.deviceId }) else {
            return nil
        }
        let peerDevices = await trusted(peer, token: token, useCache: true)
        // When every device holds E2E3 identity keys (which the key log commits
        // to), it is E2E3 or nothing — sessions are set up right here, so "not
        // ready yet" is never a reason to use E2E2. E2E2 is only for reaching a
        // device that genuinely can't take E2E3.
        let ids = (peerDevices + ownDevices).map { $0.deviceId }
        if E2E3Session.shared.allCapable(ids) {
            await startE2E3(appState: appState)
            await E2E3Session.shared.prepare(
                devices: peerDevices.map { (username: peer, deviceId: $0.deviceId) }
                    + ownDevices.map { (username: myUsername, deviceId: $0.deviceId) },
                token: token
            )
            return E2E3Session.shared.tryEncrypt(deviceIds: ids, plaintext: plaintext)   // nil = refused
        }
        return E2ECrypto.encryptForDevices(
            plaintext: plaintext, recipientDevices: peerDevices, ownDevices: ownDevices
        )
    }

    /// Encrypt an outbound body for EVERY member of a group (+ our own
    /// devices). Same per-device wrapping as 1:1 — just the union of all
    /// members' device keys. nil = can't be sent securely (never plaintext).
    func encryptForGroup(_ plaintext: String, members: [String], myUsername: String, appState: AppState) async -> String? {
        if plaintext.isEmpty { return plaintext }
        guard let token = appState.authToken else { return nil }
        let ownDevices = await trusted(myUsername, token: token, useCache: true)
        guard ownDevices.contains(where: { $0.deviceId == DeviceKeyStore.deviceId }) else {
            return nil
        }
        // Union every member's device set — cache-served when warm (prewarmed
        // on chat open), so this is just dictionary lookups in the hot path
        // rather than a network round-trip per member.
        var recipients: [(deviceId: String, publicKey: SecKey)] = []
        var seen = Set(ownDevices.map { $0.deviceId })
        for member in members where member.caseInsensitiveCompare(myUsername) != .orderedSame {
            for dev in await trusted(member, token: token, useCache: true) where seen.insert(dev.deviceId).inserted {
                recipients.append(dev)
            }
        }
        return E2ECrypto.encryptForDevices(
            plaintext: plaintext, recipientDevices: recipients, ownDevices: ownDevices
        )
    }

    /// Warm the device-key cache for a 1:1 peer (and our own devices) so the
    /// FIRST message of a conversation doesn't pay the key-fetch round-trips
    /// inline. Fire-and-forget from chat open.
    func prewarm(peer: String, myUsername: String, appState: AppState) async {
        guard let token = appState.authToken else { return }
        let own = await trusted(myUsername, token: token, useCache: true)
        let theirs = await trusted(peer, token: token, useCache: true)
        // E2E3 sessions with every device in this 1:1, so the send path can use
        // them without a network round-trip.
        await startE2E3(appState: appState)
        await E2E3Session.shared.prepare(
            devices: theirs.map { (username: peer, deviceId: $0.deviceId) }
                + own.map { (username: myUsername, deviceId: $0.deviceId) },
            token: token
        )
    }

    /// Warm the cache for every member of a group (and our own devices).
    func prewarmGroup(members: [String], myUsername: String, appState: AppState) async {
        guard let token = appState.authToken else { return }
        await withTaskGroup(of: Void.self) { group in
            group.addTask { _ = await self.trusted(myUsername, token: token, useCache: true) }
            for member in members where member.caseInsensitiveCompare(myUsername) != .orderedSame {
                group.addTask { _ = await self.trusted(member, token: token, useCache: true) }
            }
        }
    }

    /// Drop one peer's cached device list (`peer:device-list-updated`, or a
    /// failed inbound decrypt that hints the set went stale).
    func invalidate(_ username: String) { trustedCache[username.lowercased()] = nil }

    /// Drop every cached device list — used when OUR OWN device set changes
    /// (`device:list-updated` / `device:approved`), which can affect both our
    /// own entry and how peers wrap to us.
    func invalidateAll() { trustedCache.removeAll() }

    private func trusted(_ username: String, token: String, useCache: Bool) async -> [(deviceId: String, publicKey: SecKey)] {
        let key = username.lowercased()
        if useCache, let cached = trustedCache[key], Date().timeIntervalSince(cached.at) < cacheTTL {
            return cached.devices
        }
        let dtos = await NetworkAPI.shared.trustedDevices(username: username, token: token)
        let list: [(deviceId: String, publicKey: SecKey)] = dtos.compactMap { dto in
            guard let pub = E2ECrypto.publicKey(fromSPKIBase64: dto.publicKey) else { return nil }
            return (deviceId: dto.deviceId, publicKey: pub)
        }
        // Never cache an empty result — a transient fetch failure (or a peer
        // with no keys yet) must not pin us to plaintext until the TTL lapses.
        if !list.isEmpty { trustedCache[key] = CachedDevices(devices: list, at: Date()) }
        return list
    }
}
