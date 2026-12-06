//
//  E2E3Session.swift
//  AllineChat
//
//  E2E3 on iOS: this device's keys, their publication, and the two entry
//  points the rest of the app uses — `tryEncrypt` (from CryptoSession.encrypt)
//  and `decrypt` (from CryptoSession.decrypt). The protocol is
//  E2E3Protocol.swift, checked against the web reference's vectors.
//
//  Where the keys live:
//   • The IDENTITY keys (signing + key agreement) are created inside the
//     Secure Enclave when the device has one. They can be used, never read:
//     not by an attacker with a full filesystem dump, not by this app.
//     Keychain holds only the enclave's opaque handle to them.
//   • Signed/one-time prekeys and ratchet state are software keys in files
//     under Application Support, each AES-GCM sealed under a random data key
//     that lives in the Keychain (this device only, after first unlock),
//     excluded from backup — a restored ratchet is a stale ratchet.
//
//  `decrypt` is synchronous because CryptoSession.decrypt is: a ratchet step is
//  a few ECDH/HMAC operations and each message is decrypted once — after that
//  the sealed plaintext cache answers (a message key is single-use, so without
//  it history would be unreadable the second time it's drawn).
//
//  Nothing here can break messaging: any failure leaves the app on E2E2.
//

import Foundation
import CryptoKit
import Security

final class E2E3Session: E2E3Store, @unchecked Sendable {
    static let shared = E2E3Session()

    private static let opkBatch = 100
    // Post-quantum (ML-KEM-768) prekeys: 1.2 KB each, so fewer of them.
    private static let pqBatch = 50
    private static let pqLow = 10
    private static let opkLow = 20
    private static let spkMaxAge: TimeInterval = 7 * 24 * 60 * 60
    private static let keychainService = "com.alline.chat.e2e3"
    private static let registryKey = "alline.e2e3.registry"

    private let lock = NSLock()
    private var isReady = false
    private var dir: URL?
    private var dataKey: SymmetricKey?
    private var username = ""
    private var deviceId = ""
    private var ident: E2E3P.Identity?
    private var identityPub: (sign: String, dh: String)?
    private var sessionMem: [String: [E2E3P.SessionState]] = [:]
    private var ptMem: [String: String] = [:]
    private var registry: [String: DeviceInfo] = [:]

    var ready: Bool { lock.withLock { isReady } }

    // MARK: - Device registry (deviceId → owner, protocol, identity)

    struct DeviceInfo {
        let username: String
        let e2e: Int
        let ikDh: String?
        let ikSign: String?
        var pq: Bool = false
    }

    /// Called with every fetched trusted-device list. Public data only.
    func noteDevices(owner: String, _ devices: [NetworkAPI.TrustedDeviceDTO]) {
        let u = owner.lowercased()
        lock.withLock {
            var stored = UserDefaults.standard.dictionary(forKey: Self.registryKey) as? [String: String] ?? [:]
            for d in devices {
                registry[d.deviceId] = DeviceInfo(username: u, e2e: d.e2e ?? 2, ikDh: d.ikDh, ikSign: d.ikSign, pq: d.pq ?? false)
                var o: [(String, E2E3JSON)] = [("u", .string(u)), ("e", .int(Int64(d.e2e ?? 2))), ("q", .bool(d.pq ?? false))]
                if let x = d.ikDh { o.append(("d", .string(x))) }
                if let x = d.ikSign { o.append(("s", .string(x))) }
                stored[d.deviceId] = E2E3JSON.object(o).stringify()
            }
            UserDefaults.standard.set(stored, forKey: Self.registryKey)
        }
    }

    /// Lock must be held.
    private func device(_ id: String) -> DeviceInfo? {
        if let d = registry[id] { return d }
        guard let raw = (UserDefaults.standard.dictionary(forKey: Self.registryKey) as? [String: String])?[id],
              let o = try? E2E3JSON.parse(raw), let u = o["u"]?.string else { return nil }
        var pq = false
        if case .bool(let b)? = o["q"] { pq = b }
        let d = DeviceInfo(username: u, e2e: o["e"]?.int ?? 2, ikDh: o["d"]?.string, ikSign: o["s"]?.string, pq: pq)
        registry[id] = d
        return d
    }

    // MARK: - Keychain

    private static func keychainGet(_ account: String) -> Data? {
        let q: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: keychainService,
            kSecAttrAccount as String: account,
            kSecReturnData as String: true,
        ]
        var item: CFTypeRef?
        guard SecItemCopyMatching(q as CFDictionary, &item) == errSecSuccess else { return nil }
        return item as? Data
    }

    @discardableResult
    private static func keychainSet(_ account: String, _ data: Data) -> Bool {
        let base: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: keychainService,
            kSecAttrAccount as String: account,
        ]
        SecItemDelete(base as CFDictionary)
        var add = base
        add[kSecValueData as String] = data
        // This device only, and readable after first unlock so a message that
        // arrives while the phone is locked can still be decrypted.
        add[kSecAttrAccessible as String] = kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly
        return SecItemAdd(add as CFDictionary, nil) == errSecSuccess
    }

    // MARK: - Identity (Secure Enclave when available)

    private static func enclaveAccess() -> SecAccessControl? {
        SecAccessControlCreateWithFlags(nil, kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly, .privateKeyUsage, nil)
    }

    /// Stored form: "se:" + enclave handle, or "sw:" + raw software key.
    private static func loadOrCreateDH(_ account: String) throws -> any E2E3DHKey {
        if let d = keychainGet(account), let s = String(data: d, encoding: .utf8) {
            if s.hasPrefix("se:"), let blob = Data(base64Encoded: String(s.dropFirst(3))) {
                return EnclaveDHKey(key: try SecureEnclave.P256.KeyAgreement.PrivateKey(dataRepresentation: blob))
            }
            if s.hasPrefix("sw:"), let raw = Data(base64Encoded: String(s.dropFirst(3))) {
                return SoftDHKey(key: try P256.KeyAgreement.PrivateKey(rawRepresentation: raw))
            }
        }
        if SecureEnclave.isAvailable, let ac = enclaveAccess() {
            let k = try SecureEnclave.P256.KeyAgreement.PrivateKey(accessControl: ac)
            keychainSet(account, Data(("se:" + k.dataRepresentation.base64EncodedString()).utf8))
            return EnclaveDHKey(key: k)
        }
        let k = P256.KeyAgreement.PrivateKey()
        keychainSet(account, Data(("sw:" + k.rawRepresentation.base64EncodedString()).utf8))
        return SoftDHKey(key: k)
    }

    private static func loadOrCreateSign(_ account: String) throws -> any E2E3SignKey {
        if let d = keychainGet(account), let s = String(data: d, encoding: .utf8) {
            if s.hasPrefix("se:"), let blob = Data(base64Encoded: String(s.dropFirst(3))) {
                return EnclaveSignKey(key: try SecureEnclave.P256.Signing.PrivateKey(dataRepresentation: blob))
            }
            if s.hasPrefix("sw:"), let raw = Data(base64Encoded: String(s.dropFirst(3))) {
                return SoftSignKey(key: try P256.Signing.PrivateKey(rawRepresentation: raw))
            }
        }
        if SecureEnclave.isAvailable, let ac = enclaveAccess() {
            let k = try SecureEnclave.P256.Signing.PrivateKey(accessControl: ac)
            keychainSet(account, Data(("se:" + k.dataRepresentation.base64EncodedString()).utf8))
            return EnclaveSignKey(key: k)
        }
        let k = P256.Signing.PrivateKey()
        keychainSet(account, Data(("sw:" + k.rawRepresentation.base64EncodedString()).utf8))
        return SoftSignKey(key: k)
    }

    // MARK: - Sealed files

    private func fileURL(_ name: String) -> URL? { dir?.appendingPathComponent(name) }

    private func put(_ name: String, _ data: Data) {
        guard let url = fileURL(name), let key = dataKey,
              let sealed = try? AES.GCM.seal(data, using: key, authenticating: Data(name.utf8)).combined else { return }
        try? sealed.write(to: url, options: [.atomic, .completeFileProtectionUntilFirstUserAuthentication])
    }

    private func get(_ name: String) -> Data? {
        guard let url = fileURL(name), let key = dataKey,
              let blob = try? Data(contentsOf: url),
              let box = try? AES.GCM.SealedBox(combined: blob) else { return nil }
        return try? AES.GCM.open(box, using: key, authenticating: Data(name.utf8))
    }

    private func putJSON(_ name: String, _ v: E2E3JSON) { put(name, Data(v.stringify().utf8)) }
    private func getJSON(_ name: String) -> E2E3JSON? {
        guard let d = get(name), let s = String(data: d, encoding: .utf8) else { return nil }
        return try? E2E3JSON.parse(s)
    }

    private static func sha(_ s: String) -> String {
        SHA256.hash(data: Data(s.utf8)).map { String(format: "%02x", $0) }.joined()
    }

    // MARK: - E2E3Store (lock held by the caller)

    func identity() throws -> E2E3P.Identity {
        guard let ident else { throw E2E3Error.noIdentity }
        return ident
    }

    func signedPreKeys() -> [P256.KeyAgreement.PrivateKey] {
        (getJSON("spks")?.array ?? []).compactMap { e in
            e["priv"]?.string.flatMap { Data(base64Encoded: $0) }.flatMap { try? P256.KeyAgreement.PrivateKey(rawRepresentation: $0) }
        }
    }

    func oneTimePreKey(_ id: String) -> P256.KeyAgreement.PrivateKey? {
        guard let raw = getJSON("opks")?[id]?.string, let d = Data(base64Encoded: raw) else { return nil }
        return try? P256.KeyAgreement.PrivateKey(rawRepresentation: d)
    }

    func deleteOneTimePreKey(_ id: String) {
        guard let kv = getJSON("opks")?.object else { return }
        putJSON("opks", .object(kv.filter { $0.0 != id }))
    }

    func load(_ peer: String) -> [E2E3P.SessionState] {
        if let m = sessionMem[peer] { return m }
        guard let d = get("s_" + Self.sha(peer)), let s = String(data: d, encoding: .utf8),
              let states = E2E3P.statesFromJSON(s) else { return [] }
        sessionMem[peer] = states
        return states
    }

    func save(_ peer: String, _ states: [E2E3P.SessionState]) {
        put("s_" + Self.sha(peer), Data(E2E3P.statesToJSON(states).utf8))
        sessionMem[peer] = states
    }

    func selfKey() -> SymmetricKey? { get("self").map { SymmetricKey(data: $0) } }

    // ML-KEM prekeys, kept as their 64-byte seed.
    func pqPreKey(_ id: String) -> Data? {
        getJSON("pq")?[id]?.string.flatMap { Data(base64Encoded: $0) }
    }
    func deletePqPreKey(_ id: String) {
        if pqLastIds().contains(id) { return }   // last-resort keys stay
        guard let kv = getJSON("pq")?.object else { return }
        putJSON("pq", .object(kv.filter { $0.0 != id }))
    }
    private func pqLastIds() -> [String] { (getJSON("pqLastIds")?.array ?? []).compactMap { $0.string } }

    /// A new signed ML-KEM last-resort key; the previous one is kept for late senders. Lock held.
    private func newPqLast() throws -> E2E3JSON {
        guard let id = ident else { throw E2E3Error.noIdentity }
        let k = try E2E3P.generatePqPreKey(id, id: "pql-" + E2E3P.random(12).map { String(format: "%02x", $0) }.joined())
        var seeds = getJSON("pq")?.object ?? []
        seeds.append((k.id, .string(E2E3P.b64(k.seed))))
        putJSON("pq", .object(seeds))
        putJSON("pqLastIds", .array((pqLastIds() + [k.id]).suffix(2).map { E2E3JSON.string($0) }))
        let pub = E2E3JSON.object([("id", .string(k.id)), ("pub", .string(E2E3P.b64(k.pub))), ("sig", .string(E2E3P.b64(k.sig)))])
        putJSON("pqLast", pub)
        return pub
    }

    // MARK: - Bring-up

    /// Open (or create) this device's keys and make sure the server holds the
    /// public half. Call once the device is TRUSTED — publishing needs the
    /// device's RSA proof, which a pending device can't give.
    func start(username account: String, deviceId device: String, token: String) async {
        let u = account.lowercased()
        let opened: Bool = lock.withLock {
            if isReady, u == username, device == deviceId { return false }
            isReady = false
            username = u
            deviceId = device
            sessionMem = [:]
            ptMem = [:]
            do {
                let base = try FileManager.default.url(
                    for: .applicationSupportDirectory, in: .userDomainMask, appropriateFor: nil, create: true
                )
                let safe = u.replacingOccurrences(of: "[^a-z0-9_.-]", with: "_", options: .regularExpression)
                var d = base.appendingPathComponent("e2e3", isDirectory: true)
                    .appendingPathComponent(safe + "_" + device, isDirectory: true)
                try FileManager.default.createDirectory(at: d, withIntermediateDirectories: true)
                var rv = URLResourceValues()
                rv.isExcludedFromBackup = true
                try? d.setResourceValues(rv)
                dir = d

                let acct = u + "|" + device
                if let k = Self.keychainGet(acct + "|dk") {
                    dataKey = SymmetricKey(data: k)
                } else {
                    let k = E2E3P.random(32)
                    guard Self.keychainSet(acct + "|dk", k) else { return false }
                    dataKey = SymmetricKey(data: k)
                }
                let id = E2E3P.Identity(
                    sign: try Self.loadOrCreateSign(acct + "|idsign"),
                    dh: try Self.loadOrCreateDH(acct + "|iddh")
                )
                ident = id
                identityPub = (E2E3P.b64(id.sign.publicRaw), E2E3P.b64(id.dh.publicRaw))
                if getJSON("spks") == nil {
                    putJSON("spks", .array([try makeSpk(id)]))
                    putJSON("opks", .object([]))
                    put("self", E2E3P.random(32))
                }
                return true
            } catch {
                return false
            }
        }
        guard opened, let pub = lock.withLock({ identityPub }) else { return }

        // Does the server hold OUR identity for this device?
        let mine = await NetworkAPI.shared.trustedDevices(username: u, token: token)
        let published = mine.first(where: { $0.deviceId == device }).map {
            $0.e2e == 3 && $0.ikDh == pub.dh && $0.ikSign == pub.sign
        } ?? false
        let ok: Bool
        if published {
            ok = await maintain(token: token)
        } else {
            ok = await publish(count: Self.opkBatch, replaceAll: true, token: token)
        }
        lock.withLock { isReady = ok }
    }

    private func makeSpk(_ id: E2E3P.Identity) throws -> E2E3JSON {
        let kp = P256.KeyAgreement.PrivateKey()
        let pub = E2E3P.rawPub(kp)
        let sig = try id.sign.sign(pub)
        return .object([
            ("priv", .string(E2E3P.b64(kp.rawRepresentation))),
            ("pub", .string(E2E3P.b64(pub))),
            ("sig", .string(E2E3P.b64(sig))),
            ("at", .double(Date().timeIntervalSince1970)),
        ])
    }

    /// Upload identity + current signed prekey + `count` new one-time prekeys.
    private func publish(count: Int, replaceAll: Bool, token: String, pqCount: Int = E2E3Session.pqBatch) async -> Bool {
        let body: E2E3JSON? = lock.withLock {
            guard let pub = identityPub, let spk = getJSON("spks")?.array?.first,
                  let spkPub = spk["pub"]?.string, let spkSig = spk["sig"]?.string else { return nil }
            var kv: [(String, E2E3JSON)] = replaceAll ? [] : (getJSON("opks")?.object ?? [])
            var upload: [E2E3JSON] = []
            for _ in 0..<max(0, count) {
                let kp = P256.KeyAgreement.PrivateKey()
                let id = E2E3P.random(12).map { String(format: "%02x", $0) }.joined()
                let p = E2E3P.b64(E2E3P.rawPub(kp))
                kv.append((id, .string(E2E3P.b64(kp.rawRepresentation))))
                upload.append(.object([("id", .string(id)), ("pub", .string(p))]))
            }
            // Keep private halves for at most 240; the server holds at most 120.
            if kv.count > 240 { kv.removeFirst(kv.count - 240) }
            putJSON("opks", .object(kv))

            // Post-quantum: a last-resort key always, plus one-time keys.
            var fields: [(String, E2E3JSON)] = [
                ("ikSign", .string(pub.sign)), ("ikDh", .string(pub.dh)),
                ("spk", .string(spkPub)), ("spkSig", .string(spkSig)),
                ("opks", .array(upload)),
            ]
            if let id = ident,
               let last = (replaceAll || getJSON("pqLast") == nil) ? (try? newPqLast()) : getJSON("pqLast") {
                var seeds = getJSON("pq")?.object ?? []
                var pqUpload: [E2E3JSON] = []
                for _ in 0..<max(0, pqCount) {
                    guard let k = try? E2E3P.generatePqPreKey(id, id: "pq-" + E2E3P.random(12).map { String(format: "%02x", $0) }.joined()) else { break }
                    seeds.append((k.id, .string(E2E3P.b64(k.seed))))
                    pqUpload.append(.object([("id", .string(k.id)), ("pub", .string(E2E3P.b64(k.pub))), ("sig", .string(E2E3P.b64(k.sig)))]))
                }
                let lasts = Set(pqLastIds())
                while seeds.count > 120, let i = seeds.firstIndex(where: { !lasts.contains($0.0) }) { seeds.remove(at: i) }
                putJSON("pq", .object(seeds))
                fields.append(("pqLast", last))
                fields.append(("pqOpks", .array(pqUpload)))
            }
            return .object(fields)
        }
        guard let body else { return false }
        let (user, device) = lock.withLock { (username, deviceId) }
        return await NetworkAPI.shared.e2e3PublishPrekeys(body: body, username: user, deviceId: device, token: token)
    }

    /// Top up one-time prekeys; rotate the signed prekey weekly.
    private func maintain(token: String) async -> Bool {
        if let st = await NetworkAPI.shared.e2e3PrekeyStatus(token: token), let remaining = st["remaining"]?.int {
            let pqRemaining = st["pqRemaining"]?.int ?? 0
            var hasPq = false
            if case .bool(let b)? = st["pq"] { hasPq = b }
            let needPq = !hasPq || pqRemaining < Self.pqLow
            if remaining < Self.opkLow || needPq {
                _ = await publish(count: max(0, Self.opkBatch - remaining), replaceAll: false, token: token,
                                  pqCount: needPq ? Self.pqBatch - pqRemaining : 0)
            }
        }
        let rotation: (E2E3JSON, E2E3JSON)? = lock.withLock {
            guard let spks = getJSON("spks")?.array, let cur = spks.first, let id = ident else { return nil }
            let at: Double
            switch cur["at"] { case .double(let v)?: at = v; case .int(let v)?: at = Double(v); default: at = 0 }
            guard Date().timeIntervalSince1970 - at > Self.spkMaxAge, let fresh = try? makeSpk(id) else { return nil }
            return (fresh, cur)
        }
        // The ML-KEM last-resort key rotates with the signed prekey.
        let pqLast: E2E3JSON? = rotation == nil ? nil : lock.withLock { try? newPqLast() }
        if let r = rotation, let p = r.0["pub"]?.string, let s = r.0["sig"]?.string,
           await NetworkAPI.shared.e2e3RotateSignedPreKey(spk: p, spkSig: s, pqLast: pqLast, token: token) {
            // Keep the previous one: a sender may still hold a bundle naming it.
            lock.withLock { putJSON("spks", .array([r.0, r.1])) }
        }
        return true
    }

    // MARK: - Sending

    /// Establish sessions with every E2E3-capable device we don't have one
    /// with yet. Network; call on chat open. After it, `tryEncrypt` can send
    /// to them synchronously.
    func prepare(devices: [(username: String, deviceId: String)], token: String) async {
        guard ready else { return }
        for (owner, devId) in devices {
            let need: DeviceInfo? = lock.withLock {
                // Capability = identity keys (the key log commits to them), not the e2e flag.
                guard devId != deviceId, let info = device(devId),
                      info.ikDh != nil, info.ikSign != nil else { return nil }
                let peer = E2E3P.peerKey(owner, devId)
                // A device now publishing a different identity has reset; the
                // old session can never be read again, so start over.
                if let pin = pins()[peer], pin != info.ikDh { save(peer, []) }
                return load(peer).first?.session.sendChain == nil ? info : nil
            }
            guard let info = need,
                  let b = await NetworkAPI.shared.e2e3Bundle(username: owner, deviceId: devId, token: token) else { continue }
            guard b["identityDhPub"]?.string == info.ikDh, b["identitySignPub"]?.string == info.ikSign else { continue }
            // Downgrade guard: a device that publishes ML-KEM prekeys — per its
            // list, or because we've seen it do so — gets a hybrid session or none.
            let peerId = E2E3P.peerKey(owner, devId)
            let pinnedPq: Bool = lock.withLock {
                let pins = getJSON("pqpins")?.object ?? []
                let has = pins.contains { $0.0 == peerId }
                if !has, b["pqPreKeyPub"]?.string != nil { putJSON("pqpins", .object(pins + [(peerId, E2E3JSON.bool(true))])) }
                return has
            }
            if b["pqPreKeyPub"]?.string == nil, info.pq || pinnedPq { continue }
            lock.withLock {
                guard let id = ident,
                      let isp = b["identitySignPub"]?.string.flatMap({ Data(base64Encoded: $0) }),
                      let idh = b["identityDhPub"]?.string.flatMap({ Data(base64Encoded: $0) }),
                      let spk = b["signedPreKeyPub"]?.string.flatMap({ Data(base64Encoded: $0) }),
                      let sig = b["signedPreKeySig"]?.string.flatMap({ Data(base64Encoded: $0) }) else { return }
                let bundle = E2E3P.Bundle(
                    identitySignPub: isp, identityDhPub: idh, signedPreKeyPub: spk, signedPreKeySig: sig,
                    oneTimePreKeyPub: b["oneTimePreKeyPub"]?.string.flatMap { Data(base64Encoded: $0) },
                    oneTimePreKeyId: b["oneTimePreKeyId"]?.string,
                    pqPreKeyPub: b["pqPreKeyPub"]?.string.flatMap { Data(base64Encoded: $0) },
                    pqPreKeyId: b["pqPreKeyId"]?.string,
                    pqPreKeySig: b["pqPreKeySig"]?.string.flatMap { Data(base64Encoded: $0) }
                )
                guard let started = try? E2E3P.initiateSession(id, bundle) else { return }
                let peer = E2E3P.peerKey(owner, devId)
                var states = load(peer)
                states.insert(E2E3P.SessionState(session: started.0, ek: started.1.ek, pending: started.1), at: 0)
                save(peer, Array(states.prefix(E2E3P.maxStates)))
                pinSave(peer, idh.base64EncodedString())
            }
        }
    }

    /// An E2E3 envelope for `deviceIds`, or nil meaning "use E2E2". Only when
    /// every device other than this one is E2E3-capable, already has a ready
    /// session, and they all belong to one other account (plus ours) — a 1:1
    /// chat. Groups stay on E2E2 for now.
    func tryEncrypt(deviceIds: [String], plaintext: String) -> String? {
        guard !plaintext.isEmpty else { return nil }
        return lock.withLock { () -> String? in
            guard isReady else { return nil }
            var seen = Set<String>()
            let others = deviceIds.filter { $0 != deviceId && seen.insert($0).inserted }
            guard !others.isEmpty else { return nil }
            var targets: [E2E3P.Target] = []
            var owners = Set<String>()
            for id in others {
                guard let info = device(id), info.ikDh != nil, info.ikSign != nil else { return nil }
                if info.username != username { owners.insert(info.username) }
                guard load(E2E3P.peerKey(info.username, id)).first?.session.sendChain != nil else { return nil }
                targets.append(E2E3P.Target(username: info.username, deviceId: id, bundle: { throw E2E3Error.noSession }))
            }
            guard owners.count <= 1,
                  let env = try? E2E3P.encryptMessage(self, deviceId, targets, plaintext) else { return nil }
            cachePut(env, plaintext)
            return env
        }
    }

    /// Every device (other than this one) holds E2E3 identity keys.
    func allCapable(_ deviceIds: [String]) -> Bool {
        lock.withLock {
            let others = deviceIds.filter { $0 != deviceId }
            guard !others.isEmpty else { return false }
            return others.allSatisfy { id in
                guard let d = device(id) else { return false }
                return d.ikDh != nil && d.ikSign != nil
            }
        }
    }

    // MARK: - Receiving

    /// Plaintext of a ratchet envelope, or nil if this device can't read it.
    func decrypt(_ text: String) -> String? {
        lock.withLock { () -> String? in
            guard isReady else { return nil }
            let key = Self.sha(text)
            if let hit = ptMem[key] { return hit }
            if let d = get("pt_" + key), let s = String(data: d, encoding: .utf8) {
                ptMem[key] = s
                return s
            }
            guard let p = E2E3P.parseEnvelope(text), p.to[deviceId] != nil else { return nil }
            let sender: String
            // nil for our own self-copy: there is no sender to authenticate.
            var expected: PeerIdentity?
            if p.from == deviceId {
                sender = username
            } else {
                guard let info = device(p.from) else { return nil }
                if let dh = info.ikDh { pinSave(E2E3P.peerKey(info.username, p.from), dh) }
                sender = info.username
                // LIMITATION — this client has no key-transparency verifier yet
                // (no ktReplay / ktVerifySth here, unlike web and Android), so
                // the only identity available is the SERVER-SERVED one. That
                // stops a network attacker forging a handshake, but NOT a
                // hostile server, which is the adversary key transparency
                // exists for.
                //
                // Port the KT verifier, then source this from verified log
                // state. The protocol below already demands it; only this line
                // is weak.
                if let dh = info.ikDh, !dh.isEmpty { expected = PeerIdentity(dh: dh, sign: info.ikSign) }
            }
            guard let pt = try? E2E3P.decryptMessage(self, deviceId, sender, text, expected) else { return nil }
            cachePut(text, pt)
            return pt
        }
    }

    /// Lock held.
    private func cachePut(_ text: String, _ pt: String) {
        let key = Self.sha(text)
        put("pt_" + key, Data(pt.utf8))
        ptMem[key] = pt
        if ptMem.count > 500 { ptMem.removeAll(keepingCapacity: true) }
    }

    // MARK: - Identity pins (lock held)

    private func pins() -> [String: String] {
        var out: [String: String] = [:]
        for (k, v) in getJSON("pins")?.object ?? [] { if let s = v.string { out[k] = s } }
        return out
    }

    private func pinSave(_ peer: String, _ ikDh: String) {
        guard !ikDh.isEmpty else { return }
        var kv = getJSON("pins")?.object ?? []
        if let idx = kv.firstIndex(where: { $0.0 == peer }) {
            if kv[idx].1.string == ikDh { return }
            kv[idx] = (peer, .string(ikDh))
        } else {
            kv.append((peer, .string(ikDh)))
        }
        putJSON("pins", .object(kv))
    }
}

// MARK: - Prekey endpoints

extension NetworkAPI {
    private func e2e3Request(_ method: String, _ path: String, body: Data?, token: String) async -> (Int, Data?) {
        var req = URLRequest(url: baseURL.appendingPathComponent(path))
        req.httpMethod = method
        req.setValue("Bearer \(token)", forHTTPHeaderField: "Authorization")
        if let body {
            req.setValue("application/json", forHTTPHeaderField: "Content-Type")
            req.httpBody = body
        }
        do {
            let (data, response) = try await session.data(for: req)
            return ((response as? HTTPURLResponse)?.statusCode ?? 0, data)
        } catch {
            return (0, nil)
        }
    }

    private func e2e3JSON(_ data: Data?) -> E2E3JSON? {
        guard let data, let s = String(data: data, encoding: .utf8) else { return nil }
        return try? E2E3JSON.parse(s)
    }

    /// Publish E2E3 keys with this device's RSA proof over a fresh nonce —
    /// the server refuses them otherwise, so a stolen token can't plant keys.
    func e2e3PublishPrekeys(body: E2E3JSON, username: String, deviceId: String, token: String) async -> Bool {
        let (_, chData) = await e2e3Request("POST", "/devices/challenge", body: Data("{}".utf8), token: token)
        guard let nonce = e2e3JSON(chData)?["nonce"]?.string,
              let signature = DeviceKeyStore.signChallenge(nonce),
              case .object(var kv) = body else { return false }
        kv.append(("nonce", .string(nonce)))
        kv.append(("signature", .string(signature)))
        // Key transparency: sign our own new keys, so the public log shows they
        // came from this device (its other devices check exactly that).
        if let pk = DeviceKeyStore.publicKeySPKIBase64(),
           let iks = body["ikSign"]?.string, let ikd = body["ikDh"]?.string {
            // Covers our ML-KEM capability too (CryptoKit always has it on iOS 26).
            let hash = SHA256.hash(data: Data((pk + "|" + iks + "|" + ikd + "|pq").utf8)).map { String(format: "%02x", $0) }.joined()
            let msg = "AllineKT v1 keys|" + username.lowercased() + "|" + deviceId + "|" + hash
            if let sig = DeviceKeyStore.signChallenge(Data(msg.utf8).base64EncodedString()) {
                kv.append(("ktSig", .string(sig)))
            }
        }
        let (status, _) = await e2e3Request(
            "POST", "/devices/prekeys", body: Data(E2E3JSON.object(kv).stringify().utf8), token: token
        )
        return (200...299).contains(status)
    }

    func e2e3PrekeyCount(token: String) async -> Int? {
        await e2e3PrekeyStatus(token: token)?["remaining"]?.int
    }

    /// The whole /devices/prekeys/count answer (remaining, pq, pqRemaining…).
    func e2e3PrekeyStatus(token: String) async -> E2E3JSON? {
        let (status, data) = await e2e3Request("GET", "/devices/prekeys/count", body: nil, token: token)
        guard (200...299).contains(status) else { return nil }
        return e2e3JSON(data)
    }

    func e2e3RotateSignedPreKey(spk: String, spkSig: String, pqLast: E2E3JSON? = nil, token: String) async -> Bool {
        var fields: [(String, E2E3JSON)] = [("spk", .string(spk)), ("spkSig", .string(spkSig))]
        if let pqLast { fields.append(("pqLast", pqLast)) }
        let body = E2E3JSON.object(fields).stringify()
        let (status, _) = await e2e3Request("POST", "/devices/prekeys/rotate", body: Data(body.utf8), token: token)
        return (200...299).contains(status)
    }

    /// A session bundle for one device; pops one of its one-time prekeys.
    func e2e3Bundle(username: String, deviceId: String, token: String) async -> E2E3JSON? {
        let (status, data) = await e2e3Request("GET", "/devices/\(username)/\(deviceId)/bundle", body: nil, token: token)
        guard (200...299).contains(status) else { return nil }
        return e2e3JSON(data)
    }
}
