//
//  E2E3Protocol.swift
//  AllineChat
//
//  E2E3 — forward-secret messaging (X3DH + Double Ratchet on P-256).
//
//  A port of server/src/e2e3.ts, the reference implementation that generates
//  the frozen test vectors and ships to the web. Android's E2E3Protocol.kt is
//  the other port; all three are checked against the same vectors
//  (AllineChatTests/E2E3Tests.swift here). Where they could silently disagree,
//  the TypeScript wins:
//
//   • The ratchet AAD is `JSON.stringify(header)` — BYTE-exact: key order as it
//     arrived, no `\/` escaping. JSONSerialization reorders keys and escapes
//     `/` (every base64 string has them), so this file has its own small
//     ordered JSON reader/writer.
//   • ECDSA signatures are raw r‖s (64 bytes) — CryptoKit's rawRepresentation,
//     which is exactly WebCrypto's format.
//   • Public keys are SEC1 uncompressed points (65 bytes) — x963Representation.
//     CryptoKit rejects off-curve points on import.
//
//  Keys behind protocols so the identity can live in the Secure Enclave
//  (E2E3Session.swift) while ratchet keys stay in software.
//

import Foundation
import CryptoKit
import Security

enum E2E3Error: Error {
    case json, envelope, badSignature, noChain, tooManySkipped, notAddressed
    case noSession, handshake, duplicate, oneTimePreKeyGone, noSelfKey, noIdentity
    /// No verified key-log record for the sending device: sync and retry,
    /// don't mark the message failed.
    case identityUnknown
    /// The handshake names an identity the log does not state for that device.
    case identityMismatch
}

/// The identity keys the KEY TRANSPARENCY LOG states for one device (base64,
/// the `ikd` / `iks` of a log entry). `dh` is what a prekey header's `ik` must
/// equal. `sign` is carried for completeness and is NOT compared — nothing in
/// the handshake transmits a signing key.
struct PeerIdentity: Sendable {
    let dh: String
    let sign: String?
    init(dh: String, sign: String? = nil) { self.dh = dh; self.sign = sign }
}

// MARK: - Ordered JSON

indirect enum E2E3JSON: Sendable {
    case string(String)
    case int(Int64)
    case double(Double)
    case bool(Bool)
    case null
    case array([E2E3JSON])
    case object([(String, E2E3JSON)])

    subscript(key: String) -> E2E3JSON? {
        if case .object(let kv) = self { return kv.first(where: { $0.0 == key })?.1 }
        return nil
    }
    var string: String? { if case .string(let s) = self { return s }; return nil }
    var int: Int? {
        switch self {
        case .int(let v): return Int(v)
        case .double(let d): return Int(d)
        default: return nil
        }
    }
    var array: [E2E3JSON]? { if case .array(let a) = self { return a }; return nil }
    var object: [(String, E2E3JSON)]? { if case .object(let kv) = self { return kv }; return nil }

    // MARK: stringify — exactly JSON.stringify's output for these types

    func stringify() -> String {
        var out = ""
        write(&out)
        return out
    }

    private func write(_ s: inout String) {
        switch self {
        case .string(let v): E2E3JSON.quote(v, into: &s)
        case .int(let v): s += String(v)
        case .double(let v):
            if v == v.rounded(), abs(v) < 1e15 { s += String(Int64(v)) } else { s += String(v) }
        case .bool(let b): s += b ? "true" : "false"
        case .null: s += "null"
        case .array(let a):
            s += "["
            for (n, x) in a.enumerated() {
                if n > 0 { s += "," }
                x.write(&s)
            }
            s += "]"
        case .object(let kv):
            s += "{"
            for (n, pair) in kv.enumerated() {
                if n > 0 { s += "," }
                E2E3JSON.quote(pair.0, into: &s)
                s += ":"
                pair.1.write(&s)
            }
            s += "}"
        }
    }

    /// Quote, backslash, the named control escapes, \u00xx for the rest below
    /// 0x20 — and nothing else. Not '/'.
    private static func quote(_ v: String, into s: inout String) {
        s += "\""
        for u in v.unicodeScalars {
            switch u.value {
            case 0x22: s += "\\\""
            case 0x5C: s += "\\\\"
            case 0x08: s += "\\b"
            case 0x0C: s += "\\f"
            case 0x0A: s += "\\n"
            case 0x0D: s += "\\r"
            case 0x09: s += "\\t"
            case 0..<0x20:
                let hex = String(u.value, radix: 16)
                s += "\\u" + String(repeating: "0", count: 4 - hex.count) + hex
            default: s.unicodeScalars.append(u)
            }
        }
        s += "\""
    }

    // MARK: parse — preserves key order

    static func parse(_ text: String) throws -> E2E3JSON {
        var p = Parser(bytes: Array(text.utf8))
        let v = try p.value()
        p.ws()
        guard p.i == p.bytes.count else { throw E2E3Error.json }
        return v
    }

    private struct Parser {
        let bytes: [UInt8]
        var i = 0

        init(bytes: [UInt8]) { self.bytes = bytes }

        mutating func ws() {
            while i < bytes.count, bytes[i] == 0x20 || bytes[i] == 0x09 || bytes[i] == 0x0A || bytes[i] == 0x0D { i += 1 }
        }

        mutating func value() throws -> E2E3JSON {
            ws()
            guard i < bytes.count else { throw E2E3Error.json }
            switch bytes[i] {
            case UInt8(ascii: "{"): return try object()
            case UInt8(ascii: "["): return try array()
            case UInt8(ascii: "\""): return .string(try string())
            case UInt8(ascii: "t"): try literal("true"); return .bool(true)
            case UInt8(ascii: "f"): try literal("false"); return .bool(false)
            case UInt8(ascii: "n"): try literal("null"); return .null
            default: return try number()
            }
        }

        mutating func literal(_ w: String) throws {
            let b = Array(w.utf8)
            guard i + b.count <= bytes.count, Array(bytes[i..<(i + b.count)]) == b else { throw E2E3Error.json }
            i += b.count
        }

        mutating func object() throws -> E2E3JSON {
            i += 1
            var kv: [(String, E2E3JSON)] = []
            ws()
            if i < bytes.count, bytes[i] == UInt8(ascii: "}") { i += 1; return .object(kv) }
            while true {
                ws()
                guard i < bytes.count, bytes[i] == UInt8(ascii: "\"") else { throw E2E3Error.json }
                let k = try string()
                ws()
                guard i < bytes.count, bytes[i] == UInt8(ascii: ":") else { throw E2E3Error.json }
                i += 1
                kv.append((k, try value()))
                ws()
                guard i < bytes.count else { throw E2E3Error.json }
                if bytes[i] == UInt8(ascii: ",") { i += 1; continue }
                guard bytes[i] == UInt8(ascii: "}") else { throw E2E3Error.json }
                i += 1
                return .object(kv)
            }
        }

        mutating func array() throws -> E2E3JSON {
            i += 1
            var a: [E2E3JSON] = []
            ws()
            if i < bytes.count, bytes[i] == UInt8(ascii: "]") { i += 1; return .array(a) }
            while true {
                a.append(try value())
                ws()
                guard i < bytes.count else { throw E2E3Error.json }
                if bytes[i] == UInt8(ascii: ",") { i += 1; continue }
                guard bytes[i] == UInt8(ascii: "]") else { throw E2E3Error.json }
                i += 1
                return .array(a)
            }
        }

        mutating func hex4() throws -> UInt32 {
            guard i + 4 <= bytes.count,
                  let s = String(bytes: bytes[i..<(i + 4)], encoding: .ascii),
                  let v = UInt32(s, radix: 16) else { throw E2E3Error.json }
            i += 4
            return v
        }

        mutating func string() throws -> String {
            i += 1 // opening quote
            var out: [UInt8] = []
            while true {
                guard i < bytes.count else { throw E2E3Error.json }
                let c = bytes[i]
                i += 1
                if c == UInt8(ascii: "\"") { break }
                if c != UInt8(ascii: "\\") { out.append(c); continue }
                guard i < bytes.count else { throw E2E3Error.json }
                let e = bytes[i]
                i += 1
                switch e {
                case UInt8(ascii: "\""): out.append(0x22)
                case UInt8(ascii: "\\"): out.append(0x5C)
                case UInt8(ascii: "/"): out.append(0x2F)
                case UInt8(ascii: "b"): out.append(0x08)
                case UInt8(ascii: "f"): out.append(0x0C)
                case UInt8(ascii: "n"): out.append(0x0A)
                case UInt8(ascii: "r"): out.append(0x0D)
                case UInt8(ascii: "t"): out.append(0x09)
                case UInt8(ascii: "u"):
                    var code = try hex4()
                    // A surrogate pair arrives as two \u escapes.
                    if code >= 0xD800, code < 0xDC00, i + 6 <= bytes.count,
                       bytes[i] == UInt8(ascii: "\\"), bytes[i + 1] == UInt8(ascii: "u") {
                        i += 2
                        let low = try hex4()
                        code = 0x10000 + ((code - 0xD800) << 10) + (low - 0xDC00)
                    }
                    guard let scalar = Unicode.Scalar(code) else { throw E2E3Error.json }
                    out.append(contentsOf: Array(String(Character(scalar)).utf8))
                default: throw E2E3Error.json
                }
            }
            guard let s = String(bytes: out, encoding: .utf8) else { throw E2E3Error.json }
            return s
        }

        mutating func number() throws -> E2E3JSON {
            let start = i
            while i < bytes.count {
                let c = bytes[i]
                let isNum = (c >= 0x30 && c <= 0x39) || c == UInt8(ascii: "-") || c == UInt8(ascii: "+")
                    || c == UInt8(ascii: ".") || c == UInt8(ascii: "e") || c == UInt8(ascii: "E")
                if !isNum { break }
                i += 1
            }
            guard i > start, let s = String(bytes: bytes[start..<i], encoding: .ascii) else { throw E2E3Error.json }
            if let n = Int64(s) { return .int(n) }
            if let d = Double(s) { return .double(d) }
            throw E2E3Error.json
        }
    }
}

// MARK: - Keys

/// A P-256 key-agreement private key: software, or held by the Secure Enclave.
protocol E2E3DHKey {
    var publicRaw: Data { get }
    func ecdh(_ theirRaw: Data) throws -> Data
}

/// A P-256 signing private key: software, or held by the Secure Enclave.
protocol E2E3SignKey {
    var publicRaw: Data { get }
    func sign(_ data: Data) throws -> Data
}

struct SoftDHKey: E2E3DHKey {
    let key: P256.KeyAgreement.PrivateKey
    var publicRaw: Data { key.publicKey.x963Representation }
    func ecdh(_ theirRaw: Data) throws -> Data {
        let pub = try P256.KeyAgreement.PublicKey(x963Representation: theirRaw)
        let secret = try key.sharedSecretFromKeyAgreement(with: pub)
        return secret.withUnsafeBytes { Data($0) }
    }
}

struct EnclaveDHKey: E2E3DHKey {
    let key: SecureEnclave.P256.KeyAgreement.PrivateKey
    var publicRaw: Data { key.publicKey.x963Representation }
    func ecdh(_ theirRaw: Data) throws -> Data {
        let pub = try P256.KeyAgreement.PublicKey(x963Representation: theirRaw)
        let secret = try key.sharedSecretFromKeyAgreement(with: pub)
        return secret.withUnsafeBytes { Data($0) }
    }
}

struct SoftSignKey: E2E3SignKey {
    let key: P256.Signing.PrivateKey
    var publicRaw: Data { key.publicKey.x963Representation }
    func sign(_ data: Data) throws -> Data { try key.signature(for: data).rawRepresentation }
}

struct EnclaveSignKey: E2E3SignKey {
    let key: SecureEnclave.P256.Signing.PrivateKey
    var publicRaw: Data { key.publicKey.x963Representation }
    func sign(_ data: Data) throws -> Data { try key.signature(for: data).rawRepresentation }
}

// MARK: - Store

/// Where a device keeps its keys and sessions. Called with the caller's lock
/// held (E2E3Session), so implementations need no locking of their own.
protocol E2E3Store: AnyObject {
    func identity() throws -> E2E3P.Identity
    /// Current signed prekey first, then the previous one.
    func signedPreKeys() -> [P256.KeyAgreement.PrivateKey]
    func oneTimePreKey(_ id: String) -> P256.KeyAgreement.PrivateKey?
    func deleteOneTimePreKey(_ id: String)
    func load(_ peer: String) -> [E2E3P.SessionState]
    func save(_ peer: String, _ states: [E2E3P.SessionState])
    func selfKey() -> SymmetricKey?
    /// Post-quantum: the 64-byte seed of an ML-KEM prekey, by id.
    func pqPreKey(_ id: String) -> Data?
    /// After a handshake using it succeeds. One-time keys go; the last-resort key stays.
    func deletePqPreKey(_ id: String)
}

extension E2E3Store {
    func pqPreKey(_ id: String) -> Data? { nil }
    func deletePqPreKey(_ id: String) {}
}

// MARK: - Protocol

enum E2E3P {
    static let tag = "[E2E3]"
    static let selfMark = "self"
    static let infoRoot = "AllineE2E3 v1 root"
    static let infoChain = "AllineE2E3 v1 chain"
    /** Hybrid handshakes derive the root under a different label (see e2e3.ts). */
    static let infoRootPq = "AllineE2E3 v1 root pq"
    static let pqSigPrefix = "AllineE2E3 v1 pqkem|"
    static let maxSkip = 1000
    static let maxStates = 3

    /// "[E2E3]" is also the Maximum-encryption tag on Android (4 parts). The
    /// ratchet envelope always has exactly 3.
    static func isRatchetEnvelope(_ text: String?) -> Bool {
        guard let text, text.hasPrefix(tag) else { return false }
        return text.dropFirst(tag.count).split(separator: "|", omittingEmptySubsequences: false).count == 3
    }

    // MARK: helpers

    static func b64(_ d: Data) -> String { d.base64EncodedString() }
    static func unb64(_ s: String) throws -> Data {
        guard let d = Data(base64Encoded: s) else { throw E2E3Error.envelope }
        return d
    }

    static func random(_ n: Int) -> Data {
        var d = Data(count: n)
        let ok = d.withUnsafeMutableBytes { SecRandomCopyBytes(kSecRandomDefault, n, $0.baseAddress!) }
        precondition(ok == errSecSuccess, "SecRandomCopyBytes failed")
        return d
    }

    static func hkdf(_ ikm: Data, salt: Data, info: String, count: Int) -> Data {
        let k = HKDF<SHA256>.deriveKey(
            inputKeyMaterial: SymmetricKey(data: ikm), salt: salt, info: Data(info.utf8), outputByteCount: count
        )
        return k.withUnsafeBytes { Data($0) }
    }

    /// One step of the symmetric ratchet: 0x01 → message key, 0x02 → next chain key.
    static func chainStep(_ ck: Data) -> (messageKey: Data, nextChain: Data) {
        let key = SymmetricKey(data: ck)
        let mk = Data(HMAC<SHA256>.authenticationCode(for: Data([0x01]), using: key))
        let next = Data(HMAC<SHA256>.authenticationCode(for: Data([0x02]), using: key))
        return (mk, next)
    }

    /// AES-256-GCM; output is ciphertext ‖ tag, as WebCrypto produces.
    static func gcmSeal(_ key: SymmetricKey, iv: Data, aad: Data, _ pt: Data) throws -> Data {
        let box = try AES.GCM.seal(pt, using: key, nonce: AES.GCM.Nonce(data: iv), authenticating: aad)
        return box.ciphertext + box.tag
    }

    static func gcmOpen(_ key: SymmetricKey, iv: Data, aad: Data, _ ct: Data) throws -> Data {
        guard ct.count >= 16 else { throw E2E3Error.envelope }
        let box = try AES.GCM.SealedBox(
            nonce: AES.GCM.Nonce(data: iv),
            ciphertext: Data(ct.prefix(ct.count - 16)),
            tag: Data(ct.suffix(16))
        )
        return try AES.GCM.open(box, using: key, authenticating: aad)
    }

    static func ecdh(_ priv: P256.KeyAgreement.PrivateKey, _ theirRaw: Data) throws -> Data {
        try SoftDHKey(key: priv).ecdh(theirRaw)
    }

    static func rawPub(_ k: P256.KeyAgreement.PrivateKey) -> Data { k.publicKey.x963Representation }

    // MARK: types

    struct Identity {
        let sign: any E2E3SignKey
        let dh: any E2E3DHKey
    }

    struct Bundle {
        let identitySignPub: Data
        let identityDhPub: Data
        let signedPreKeyPub: Data
        let signedPreKeySig: Data
        var oneTimePreKeyPub: Data?
        var oneTimePreKeyId: String?
        /// ML-KEM-768 prekey (one-time or last-resort), signed by the identity.
        var pqPreKeyPub: Data? = nil
        var pqPreKeyId: String? = nil
        var pqPreKeySig: Data? = nil
    }

    // MARK: Post-quantum — ML-KEM-768 (FIPS 203) via CryptoKit
    //
    // Private KEM keys travel as their 64-byte seed (d‖z) — the form the web
    // (noble), Android (BouncyCastle) and Windows (CNG) all share.

    enum Kem {
        static func publicFromSeed(_ seed: Data) throws -> Data {
            try MLKEM768.PrivateKey(seedRepresentation: seed, publicKey: nil).publicKey.rawRepresentation
        }
        /// (ciphertext, shared secret)
        static func encapsulate(_ pub: Data) throws -> (Data, Data) {
            let r = try MLKEM768.PublicKey(rawRepresentation: pub).encapsulate()
            return (r.encapsulated, r.sharedSecret.withUnsafeBytes { Data($0) })
        }
        static func decapsulate(_ ct: Data, seed: Data) throws -> Data {
            let ss = try MLKEM768.PrivateKey(seedRepresentation: seed, publicKey: nil).decapsulate(ct)
            return ss.withUnsafeBytes { Data($0) }
        }
    }

    struct PqPreKey {
        let id: String
        let seed: Data
        let pub: Data
        let sig: Data
    }

    private static func pqSigMessage(_ id: String, _ pub: Data) -> Data { Data((pqSigPrefix + id + "|").utf8) + pub }

    static func generatePqPreKey(_ identity: Identity, id: String) throws -> PqPreKey {
        let seed = random(64)
        let pub = try Kem.publicFromSeed(seed)
        return PqPreKey(id: id, seed: seed, pub: pub, sig: try identity.sign.sign(pqSigMessage(id, pub)))
    }

    static func verifyPqPreKey(_ identitySignPub: Data, id: String, pub: Data, sig: Data) -> Bool {
        verifySignedPreKey(identitySignPub, pqSigMessage(id, pub), sig)
    }

    struct Session {
        var rootKey: Data
        var sendChain: Data?
        var recvChain: Data?
        /// Always a software key: the signed prekey or one we generated.
        var ratchet: P256.KeyAgreement.PrivateKey
        var theirRatchetPub: Data?
        var sendN = 0
        var recvN = 0
        var prevSendN = 0
        /// Out-of-order arrivals: "<ratchetPubB64>:<n>" → message key, oldest first.
        var skipped: [(String, Data)] = []
    }

    /// Header as an ORDERED field list — the AAD is its exact JSON.
    struct Header {
        var fields: [(String, E2E3JSON)]
        private func field(_ k: String) -> E2E3JSON? { fields.first(where: { $0.0 == k })?.1 }
        var dh: String? { field("dh")?.string }
        var pn: Int? { field("pn")?.int }
        var n: Int? { field("n")?.int }
        var ek: String? { field("ek")?.string }
        var ik: String? { field("ik")?.string }
        var ok: String? { field("ok")?.string }
        var kid: String? { field("kid")?.string }
        var kc: String? { field("kc")?.string }
        var aad: Data { Data(E2E3JSON.object(fields).stringify().utf8) }
    }

    struct Handshake {
        let ek: String
        let ik: String
        let ok: String?
        var kid: String? = nil
        var kc: String? = nil
    }

    struct SessionState {
        var session: Session
        var ek: String?
        var pending: Handshake?
    }

    static func peerKey(_ username: String, _ deviceId: String) -> String {
        username.lowercased() + "/" + deviceId
    }

    // MARK: prekeys

    static func verifySignedPreKey(_ identitySignPub: Data, _ spkPub: Data, _ sig: Data) -> Bool {
        guard let pub = try? P256.Signing.PublicKey(x963Representation: identitySignPub),
              let s = try? P256.Signing.ECDSASignature(rawRepresentation: sig) else { return false }
        return pub.isValidSignature(s, for: spkPub)
    }

    // MARK: X3DH

    static func initiateSession(_ me: Identity, _ b: Bundle) throws -> (Session, Handshake) {
        guard verifySignedPreKey(b.identitySignPub, b.signedPreKeyPub, b.signedPreKeySig) else {
            throw E2E3Error.badSignature
        }
        let ek = P256.KeyAgreement.PrivateKey()
        var ikm = try me.dh.ecdh(b.signedPreKeyPub)
        ikm += try ecdh(ek, b.identityDhPub)
        ikm += try ecdh(ek, b.signedPreKeyPub)
        if let o = b.oneTimePreKeyPub { ikm += try ecdh(ek, o) }
        // Hybrid: encapsulate to their ML-KEM prekey and mix the secret in, so
        // breaking this session needs P-256 AND ML-KEM-768 broken. A prekey
        // whose signature fails is refused, never quietly skipped.
        var rootInfo = infoRoot
        var kid: String? = nil
        var kc: String? = nil
        if let pqPub = b.pqPreKeyPub, let pqId = b.pqPreKeyId, let pqSig = b.pqPreKeySig {
            guard verifyPqPreKey(b.identitySignPub, id: pqId, pub: pqPub, sig: pqSig) else { throw E2E3Error.badSignature }
            let (ct, ss) = try Kem.encapsulate(pqPub)
            ikm += ss
            rootInfo = infoRootPq
            kid = pqId
            kc = b64(ct)
        }
        let sk = hkdf(ikm, salt: Data(count: 32), info: rootInfo, count: 32)

        // First DH ratchet step: our fresh ratchet key against their signed
        // prekey, which is the ratchet key they hold until they reply.
        let ratchet = P256.KeyAgreement.PrivateKey()
        let d = hkdf(try ecdh(ratchet, b.signedPreKeyPub), salt: sk, info: infoChain, count: 64)
        let s = Session(
            rootKey: Data(d.prefix(32)),
            sendChain: Data(d.suffix(32)),
            recvChain: nil,
            ratchet: ratchet,
            theirRatchetPub: b.signedPreKeyPub
        )
        let hs = Handshake(ek: b64(rawPub(ek)), ik: b64(me.dh.publicRaw), ok: b.oneTimePreKeyId, kid: kid, kc: kc)
        return (s, hs)
    }

    static func receiveSession(
        _ me: Identity, _ spk: P256.KeyAgreement.PrivateKey, _ opk: P256.KeyAgreement.PrivateKey?, _ h: Header,
        pqSeed: Data? = nil
    ) throws -> Session {
        guard let ekB64 = h.ek, let ikB64 = h.ik else { throw E2E3Error.handshake }
        let ekPub = try unb64(ekB64)
        var ikm = try ecdh(spk, try unb64(ikB64))
        ikm += try me.dh.ecdh(ekPub)
        ikm += try ecdh(spk, ekPub)
        if let opk { ikm += try ecdh(opk, ekPub) }
        var rootInfo = infoRoot
        if let kc = h.kc {
            guard let seed = pqSeed else { throw E2E3Error.handshake }
            ikm += try Kem.decapsulate(try unb64(kc), seed: seed)
            rootInfo = infoRootPq
        }
        let sk = hkdf(ikm, salt: Data(count: 32), info: rootInfo, count: 32)
        // Our signed prekey IS our first ratchet key.
        return Session(rootKey: sk, sendChain: nil, recvChain: nil, ratchet: spk, theirRatchetPub: nil)
    }

    // MARK: Double Ratchet

    private static func dhRatchet(_ s: inout Session, _ theirPub: Data) throws {
        s.prevSendN = s.sendN
        s.sendN = 0
        s.recvN = 0
        s.theirRatchetPub = theirPub
        var d = hkdf(try ecdh(s.ratchet, theirPub), salt: s.rootKey, info: infoChain, count: 64)
        s.rootKey = Data(d.prefix(32))
        s.recvChain = Data(d.suffix(32))
        s.ratchet = P256.KeyAgreement.PrivateKey()
        d = hkdf(try ecdh(s.ratchet, theirPub), salt: s.rootKey, info: infoChain, count: 64)
        s.rootKey = Data(d.prefix(32))
        s.sendChain = Data(d.suffix(32))
    }

    private static func skipTo(_ s: inout Session, _ until: Int) throws {
        guard var rc = s.recvChain else { return }
        guard until - s.recvN <= maxSkip else { throw E2E3Error.tooManySkipped }
        let pub = s.theirRatchetPub.map { b64($0) } ?? ""
        while s.recvN < until {
            let st = chainStep(rc)
            s.skipped.append((pub + ":" + String(s.recvN), st.messageKey))
            rc = st.nextChain
            s.recvN += 1
        }
        s.recvChain = rc
        if s.skipped.count > maxSkip { s.skipped.removeFirst(s.skipped.count - maxSkip) }
    }

    static func ratchetEncrypt(_ s: inout Session, _ plaintext: String, _ hs: Handshake?) throws -> (Header, Data, Data) {
        guard let sc = s.sendChain else { throw E2E3Error.noChain }
        let st = chainStep(sc)
        s.sendChain = st.nextChain
        // Field order is the reference's: dh, pn, n, then ek, ik, ok.
        var f: [(String, E2E3JSON)] = [
            ("dh", .string(b64(rawPub(s.ratchet)))),
            ("pn", .int(Int64(s.prevSendN))),
            ("n", .int(Int64(s.sendN))),
        ]
        if let hs {
            f.append(("ek", .string(hs.ek)))
            f.append(("ik", .string(hs.ik)))
            if let ok = hs.ok { f.append(("ok", .string(ok))) }
            if let kid = hs.kid { f.append(("kid", .string(kid))) }
            if let kc = hs.kc { f.append(("kc", .string(kc))) }
        }
        let h = Header(fields: f)
        s.sendN += 1
        let iv = random(12)
        let ct = try gcmSeal(SymmetricKey(data: st.messageKey), iv: iv, aad: h.aad, Data(plaintext.utf8))
        return (h, ct, iv)
    }

    static func ratchetDecrypt(_ s: inout Session, _ h: Header, _ ct: Data, _ iv: Data) throws -> String {
        guard let dh = h.dh, let n = h.n, let pn = h.pn else { throw E2E3Error.envelope }
        let theirPub = try unb64(dh)
        let cacheKey = dh + ":" + String(n)
        if let idx = s.skipped.firstIndex(where: { $0.0 == cacheKey }) {
            let mk = s.skipped[idx].1
            s.skipped.remove(at: idx)
            return try openMessage(mk, h, ct, iv)
        }
        if s.theirRatchetPub != theirPub {
            if s.recvChain != nil { try skipTo(&s, pn) }
            try dhRatchet(&s, theirPub)
        }
        try skipTo(&s, n)
        guard let rc = s.recvChain else { throw E2E3Error.noChain }
        let st = chainStep(rc)
        s.recvChain = st.nextChain
        s.recvN += 1
        return try openMessage(st.messageKey, h, ct, iv)
    }

    private static func openMessage(_ mk: Data, _ h: Header, _ ct: Data, _ iv: Data) throws -> String {
        let pt = try gcmOpen(SymmetricKey(data: mk), iv: iv, aad: h.aad, ct)
        guard let s = String(data: pt, encoding: .utf8) else { throw E2E3Error.envelope }
        return s
    }

    // MARK: Envelope — [E2E3]<b64(JSON meta)>|<bodyCt>|<bodyIv>

    struct Entry {
        let h: Header
        let k: String
        let i: String
    }

    struct Parsed {
        let from: String
        let to: [String: Entry]
        let body: Data
        let bodyIv: Data
    }

    private static func bodyAad(_ from: String) -> Data { Data(("AllineE2E3 body|" + from).utf8) }

    static func parseEnvelope(_ text: String) -> Parsed? {
        guard isRatchetEnvelope(text) else { return nil }
        let parts = text.dropFirst(tag.count).split(separator: "|", omittingEmptySubsequences: false).map(String.init)
        guard let metaData = Data(base64Encoded: parts[0]),
              let metaText = String(data: metaData, encoding: .utf8),
              let meta = try? E2E3JSON.parse(metaText),
              meta["v"]?.int == 1,
              let from = meta["from"]?.string,
              let toObj = meta["to"]?.object,
              let body = Data(base64Encoded: parts[1]),
              let bodyIv = Data(base64Encoded: parts[2]) else { return nil }
        var to: [String: Entry] = [:]
        for (dev, e) in toObj {
            guard let h = e["h"]?.object, let k = e["k"]?.string, let i = e["i"]?.string else { return nil }
            to[dev] = Entry(h: Header(fields: h), k: k, i: i)
        }
        return Parsed(from: from, to: to, body: body, bodyIv: bodyIv)
    }

    struct Recipient {
        let deviceId: String
        var session: Session
        let handshake: Handshake?
    }

    /// Seal once under a fresh K; seal K per device through its ratchet. The
    /// recipients' sessions advance (inout).
    static func sealEnvelope(_ from: String, _ recipients: inout [Recipient], _ plaintext: String, selfKey: SymmetricKey?) throws -> String {
        guard !recipients.isEmpty else { throw E2E3Error.notAddressed }
        let k = random(32)
        let bodyIv = random(12)
        let body = try gcmSeal(SymmetricKey(data: k), iv: bodyIv, aad: bodyAad(from), Data(plaintext.utf8))
        let kB64 = b64(k)
        var to: [(String, E2E3JSON)] = []
        for idx in recipients.indices {
            let hs = recipients[idx].handshake
            let sealed = try ratchetEncrypt(&recipients[idx].session, kB64, hs)
            to.append((recipients[idx].deviceId, .object([
                ("h", .object(sealed.0.fields)), ("k", .string(b64(sealed.1))), ("i", .string(b64(sealed.2))),
            ])))
        }
        if let selfKey {
            let iv = random(12)
            let ct = try gcmSeal(selfKey, iv: iv, aad: bodyAad(from), k)
            to.append((from, .object([
                ("h", .object([("dh", .string(selfMark)), ("pn", .int(0)), ("n", .int(0))])),
                ("k", .string(b64(ct))), ("i", .string(b64(iv))),
            ])))
        }
        let meta = E2E3JSON.object([("v", .int(1)), ("from", .string(from)), ("to", .object(to))])
        return tag + b64(Data(meta.stringify().utf8)) + "|" + b64(body) + "|" + b64(bodyIv)
    }

    private static func openBody(_ p: Parsed, _ k: Data) throws -> String {
        let pt = try gcmOpen(SymmetricKey(data: k), iv: p.bodyIv, aad: bodyAad(p.from), p.body)
        guard let s = String(data: pt, encoding: .utf8) else { throw E2E3Error.envelope }
        return s
    }

    static func openSelfCopy(_ p: Parsed, _ myDeviceId: String, _ selfKey: SymmetricKey) throws -> String {
        guard let e = p.to[myDeviceId], e.h.dh == selfMark, p.from == myDeviceId else { throw E2E3Error.notAddressed }
        let k = try gcmOpen(selfKey, iv: try unb64(e.i), aad: bodyAad(myDeviceId), try unb64(e.k))
        return try openBody(p, k)
    }

    static func openEnvelope(_ p: Parsed, _ myDeviceId: String, _ s: inout Session) throws -> String {
        guard let e = p.to[myDeviceId] else { throw E2E3Error.notAddressed }
        let kB64 = try ratchetDecrypt(&s, e.h, try unb64(e.k), try unb64(e.i))
        return try openBody(p, try unb64(kB64))
    }

    // MARK: Session manager (same rules as the reference; see e2e3.ts)

    struct Target {
        let username: String
        let deviceId: String
        let bundle: () throws -> Bundle
    }

    static func encryptMessage(_ store: E2E3Store, _ myDeviceId: String, _ targets: [Target], _ plaintext: String) throws -> String {
        let me = try store.identity()
        var recipients: [Recipient] = []
        var commits: [(String, [SessionState])] = []
        for t in targets where t.deviceId != myDeviceId {
            let peer = peerKey(t.username, t.deviceId)
            var states = store.load(peer)
            if states.first?.session.sendChain == nil {
                let (session, hs) = try initiateSession(me, try t.bundle())
                states.insert(SessionState(session: session, ek: hs.ek, pending: hs), at: 0)
            }
            recipients.append(Recipient(deviceId: t.deviceId, session: states[0].session, handshake: states[0].pending))
            commits.append((peer, states))
        }
        let env = try sealEnvelope(myDeviceId, &recipients, plaintext, selfKey: store.selfKey())
        // Sending chains advanced inside sealEnvelope; persist them.
        for (n, c) in commits.enumerated() {
            var states = c.1
            states[0].session = recipients[n].session
            store.save(c.0, Array(states.prefix(maxStates)))
        }
        return env
    }

    /// Authenticate the device a prekey message claims to come from.
    ///
    /// Without this, `decryptMessage` builds a session out of whatever identity
    /// the header names, so anyone who can place bytes on the wire — the server
    /// included — forges a handshake "from" any device, and that forged session
    /// is promoted and used for every reply. Nothing state-changing may run
    /// before this returns.
    private static func assertSenderIdentity(
        _ expected: PeerIdentity?, _ headerIk: String, _ user: String, _ deviceId: String
    ) throws {
        guard let expected, !expected.dh.isEmpty else { throw E2E3Error.identityUnknown }
        guard let got = try? unb64(headerIk), let want = try? unb64(expected.dh) else {
            throw E2E3Error.identityMismatch
        }
        // Constant-time: the keys are public, but there is no reason to leak a
        // comparison profile and it costs nothing.
        guard got.count == want.count else { throw E2E3Error.identityMismatch }
        var diff: UInt8 = 0
        for i in 0..<got.count { diff |= got[got.startIndex + i] ^ want[want.startIndex + i] }
        guard diff == 0 else { throw E2E3Error.identityMismatch }
    }

    /// - Parameter expected: what the VERIFIED key-transparency state says the
    ///   sending device's identity keys are. Required: a prekey message creates
    ///   a session out of the identity it names. `nil` throws
    ///   `.identityUnknown`, which the caller treats as "sync the log and
    ///   retry", keeping the message pending.
    ///
    ///   MUST NOT come from the server-served device list — that list is
    ///   exactly what a hostile server controls.
    static func decryptMessage(
        _ store: E2E3Store, _ myDeviceId: String, _ senderUsername: String, _ text: String,
        _ expected: PeerIdentity?
    ) throws -> String {
        guard let p = parseEnvelope(text) else { throw E2E3Error.envelope }
        guard let entry = p.to[myDeviceId] else { throw E2E3Error.notAddressed }

        if p.from == myDeviceId, entry.h.dh == selfMark {
            guard let sk = store.selfKey() else { throw E2E3Error.noSelfKey }
            return try openSelfCopy(p, myDeviceId, sk)
        }

        let peer = peerKey(senderUsername, p.from)
        var states = store.load(peer)
        // 1. An existing session, each tried on a copy (structs copy on write).
        for idx in states.indices {
            var trial = states[idx].session
            if let pt = try? openEnvelope(p, myDeviceId, &trial) {
                let hit = SessionState(session: trial, ek: states[idx].ek, pending: nil)
                states.remove(at: idx)
                states.insert(hit, at: 0)
                store.save(peer, Array(states.prefix(maxStates)))
                return pt
            }
        }

        // 2. A prekey message we haven't built a session from yet.
        let h = entry.h
        guard let ek = h.ek, let ik = h.ik else { throw E2E3Error.noSession }

        // Authenticate the sender BEFORE anything is built from their
        // handshake. Everything below is state-changing — a session, a saved
        // state, a consumed one-time or ML-KEM prekey — and none of it may
        // happen for an identity the key log does not state.
        try assertSenderIdentity(expected, ik, senderUsername, p.from)

        if states.contains(where: { $0.ek == ek }) { throw E2E3Error.duplicate }

        let me = try store.identity()
        var opk: P256.KeyAgreement.PrivateKey? = nil
        if let okId = h.ok {
            guard let k = store.oneTimePreKey(okId) else { throw E2E3Error.oneTimePreKeyGone }
            opk = k
        }
        var pqSeed: Data? = nil
        if h.kc != nil {
            guard let kid = h.kid, let seed = store.pqPreKey(kid) else { throw E2E3Error.oneTimePreKeyGone }
            pqSeed = seed
        }
        for spk in store.signedPreKeys() {
            var s = try receiveSession(me, spk, opk, h, pqSeed: pqSeed)
            if let pt = try? openEnvelope(p, myDeviceId, &s) {
                if let okId = h.ok { store.deleteOneTimePreKey(okId) }   // only once it WORKED
                if let kid = h.kid { store.deletePqPreKey(kid) }
                states.insert(SessionState(session: s, ek: ek, pending: nil), at: 0)
                store.save(peer, Array(states.prefix(maxStates)))
                return pt
            }
        }
        throw E2E3Error.handshake
    }

    // MARK: Security code (account level; see securityCode in e2e3.ts)

    struct AccountDevice {
        let deviceId: String
        let publicKey: String?
        let ikSign: String?
        let ikDh: String?
    }

    private static func sha256(_ s: String) -> Data { Data(SHA256.hash(data: Data(s.utf8))) }

    private static func thirtyDigits(_ d: Data) -> String {
        let b = [UInt8](d)
        var out = ""
        for i in 0..<6 {
            let n = ((Int(b[i * 2]) << 8) | Int(b[i * 2 + 1])) % 100000
            let s = String(n)
            out += String(repeating: "0", count: 5 - s.count) + s
        }
        return out
    }

    /// JS string order (UTF-16 code units) — not Swift's Unicode ordering.
    private static func jsLess(_ a: String, _ b: String) -> Bool {
        a.utf16.lexicographicallyPrecedes(b.utf16)
    }

    /// SHA-256 hex over the account's sorted device lines.
    static func accountFingerprint(_ username: String, _ devices: [AccountDevice]) -> String {
        let lines = devices.map {
            [$0.deviceId, $0.publicKey ?? "", $0.ikSign ?? "", $0.ikDh ?? ""].joined(separator: "|")
        }.sorted(by: jsLess)
        let text = "AllineSafety v1|" + username.lowercased() + "\n" + lines.joined(separator: "\n")
        return sha256(text).map { String(format: "%02x", $0) }.joined()
    }

    /// The 30-digit code for two account fingerprints. Symmetric.
    static func securityCode(_ fpA: String, _ fpB: String) -> String {
        thirtyDigits(sha256(jsLess(fpA, fpB) ? fpA + fpB : fpB + fpA))
    }

    static let qrPrefix = "alline-verify:1:"

    static func securityQr(from: String, to: String, code: String) -> String {
        qrPrefix + from.lowercased() + ":" + to.lowercased() + ":" + code
    }

    static func parseSecurityQr(_ text: String) -> (from: String, to: String, code: String)? {
        guard text.hasPrefix(qrPrefix) else { return nil }
        let p = text.dropFirst(qrPrefix.count).split(separator: ":", omittingEmptySubsequences: false).map(String.init)
        guard p.count == 3, p[2].count == 30, p[2].allSatisfy({ $0.isASCII && $0.isNumber }) else { return nil }
        return (p[0], p[1], p[2])
    }

    // MARK: Persistence of sessions (sealed at rest by E2E3Session)

    static func statesToJSON(_ states: [SessionState]) -> String {
        E2E3JSON.array(states.map { st -> E2E3JSON in
            let s = st.session
            var o: [(String, E2E3JSON)] = [
                ("rk", .string(b64(s.rootKey))),
                ("sc", s.sendChain.map { E2E3JSON.string(b64($0)) } ?? .null),
                ("rc", s.recvChain.map { E2E3JSON.string(b64($0)) } ?? .null),
                ("rpriv", .string(b64(s.ratchet.rawRepresentation))),
                ("trp", s.theirRatchetPub.map { E2E3JSON.string(b64($0)) } ?? .null),
                ("sn", .int(Int64(s.sendN))), ("rn", .int(Int64(s.recvN))), ("psn", .int(Int64(s.prevSendN))),
                ("sk", .array(s.skipped.map { E2E3JSON.array([.string($0.0), .string(b64($0.1))]) })),
                ("ek", st.ek.map { E2E3JSON.string($0) } ?? .null),
            ]
            if let p = st.pending {
                o.append(("pend", .object([
                    ("ek", .string(p.ek)), ("ik", .string(p.ik)), ("ok", p.ok.map { E2E3JSON.string($0) } ?? .null),
                    ("kid", p.kid.map { E2E3JSON.string($0) } ?? .null), ("kc", p.kc.map { E2E3JSON.string($0) } ?? .null),
                ])))
            }
            return .object(o)
        }).stringify()
    }

    static func statesFromJSON(_ text: String) -> [SessionState]? {
        guard let arr = (try? E2E3JSON.parse(text))?.array else { return nil }
        var out: [SessionState] = []
        for o in arr {
            guard let rk = o["rk"]?.string.flatMap({ Data(base64Encoded: $0) }),
                  let rpriv = o["rpriv"]?.string.flatMap({ Data(base64Encoded: $0) }),
                  let ratchet = try? P256.KeyAgreement.PrivateKey(rawRepresentation: rpriv) else { return nil }
            var s = Session(
                rootKey: rk,
                sendChain: o["sc"]?.string.flatMap { Data(base64Encoded: $0) },
                recvChain: o["rc"]?.string.flatMap { Data(base64Encoded: $0) },
                ratchet: ratchet,
                theirRatchetPub: o["trp"]?.string.flatMap { Data(base64Encoded: $0) }
            )
            s.sendN = o["sn"]?.int ?? 0
            s.recvN = o["rn"]?.int ?? 0
            s.prevSendN = o["psn"]?.int ?? 0
            for e in o["sk"]?.array ?? [] {
                if let pair = e.array, pair.count == 2, let k = pair[0].string,
                   let v = pair[1].string.flatMap({ Data(base64Encoded: $0) }) {
                    s.skipped.append((k, v))
                }
            }
            var pend: Handshake? = nil
            if let p = o["pend"], let ek = p["ek"]?.string, let ik = p["ik"]?.string {
                pend = Handshake(ek: ek, ik: ik, ok: p["ok"]?.string, kid: p["kid"]?.string, kc: p["kc"]?.string)
            }
            out.append(SessionState(session: s, ek: o["ek"]?.string, pending: pend))
        }
        return out
    }
}
