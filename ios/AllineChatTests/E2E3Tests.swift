//
//  E2E3Tests.swift
//  AllineChatTests
//
//  The iOS E2E3 core against the reference implementation (server/src/e2e3.ts):
//
//   • web → iOS: replays server/src/e2e3-vectors.json.
//   • iOS → web: writes ios/build/e2e3-ios-out.json, which
//       node tools/verify-android-e2e3.js ios/build/e2e3-ios-out.json
//     opens with the TypeScript core.
//   • Security code: server/src/security-code-vectors.json, digit for digit.
//   • iOS ↔ iOS: full conversations through the session manager, with every
//     session saved and reloaded through the persistence format.
//
//  Reads the repo through #filePath, so run it from the checkout on the Mac
//  (simulator destination).
//

import XCTest
import CryptoKit
@testable import AllineChat

final class E2E3Tests: XCTestCase {

    private var repo: URL {
        URL(fileURLWithPath: #filePath)
            .deletingLastPathComponent()   // AllineChatTests
            .deletingLastPathComponent()   // ios
            .deletingLastPathComponent()   // repo root
    }

    private func json(_ relative: String) throws -> E2E3JSON {
        let text = try String(contentsOf: repo.appendingPathComponent(relative), encoding: .utf8)
        return try E2E3JSON.parse(text)
    }

    private func data(_ v: E2E3JSON?) throws -> Data {
        try E2E3P.unb64(XCTUnwrap(v?.string))
    }

    // MARK: web → iOS

    func testVectorsDecrypt() throws {
        let v = try json("server/src/e2e3-vectors.json")
        let bob = try XCTUnwrap(v["bob"])
        let identity = E2E3P.Identity(
            sign: SoftSignKey(key: try P256.Signing.PrivateKey(derRepresentation: data(bob["identitySignPriv"]))),
            dh: SoftDHKey(key: try P256.KeyAgreement.PrivateKey(derRepresentation: data(bob["identityDhPriv"])))
        )
        let spk = try P256.KeyAgreement.PrivateKey(derRepresentation: data(bob["signedPreKeyPriv"]))
        let opk = try P256.KeyAgreement.PrivateKey(derRepresentation: data(bob["oneTimePreKeyPriv"]))
        XCTAssertTrue(E2E3P.verifySignedPreKey(
            try data(bob["identitySignPub"]), try data(bob["signedPreKeyPub"]), try data(bob["signedPreKeySig"])
        ))

        let msgs = (v["messages"]?.array ?? []).filter { $0["direction"]?.string == "A->B" }
        XCTAssertFalse(msgs.isEmpty)
        let header = { (m: E2E3JSON) in E2E3P.Header(fields: m["header"]?.object ?? []) }
        var s = try E2E3P.receiveSession(identity, spk, opk, header(msgs[0]))
        for m in msgs {
            let pt = try E2E3P.ratchetDecrypt(&s, header(m), try data(m["ciphertext"]), try data(m["iv"]))
            XCTAssertEqual(pt, m["plaintext"]?.string)
        }

        let env = try XCTUnwrap(v["envelope"])
        let p = try XCTUnwrap(E2E3P.parseEnvelope(try XCTUnwrap(env["wire"]?.string)))
        XCTAssertEqual(p.from, env["from"]?.string)
        let to = try XCTUnwrap(env["to"]?.string)
        let opened = try E2E3P.openEnvelope(p, to, &s)
        XCTAssertEqual(opened, env["plaintext"]?.string)
    }

    // MARK: post-quantum

    func testPostQuantumVectors() throws {
        let v = try json("server/src/e2e3-vectors.json")
        let bob = try XCTUnwrap(v["bob"]), pq = try XCTUnwrap(v["pq"])
        let seed = try data(pq["bobPqPreKeySeed"])
        XCTAssertEqual(E2E3P.b64(try E2E3P.Kem.publicFromSeed(seed)), pq["bobPqPreKeyPub"]?.string, "seed reproduces the prekey")
        XCTAssertTrue(E2E3P.verifyPqPreKey(try data(bob["identitySignPub"]), id: try XCTUnwrap(pq["bobPqPreKeyId"]?.string),
                                          pub: try data(pq["bobPqPreKeyPub"]), sig: try data(pq["bobPqPreKeySig"])))
        let identity = E2E3P.Identity(
            sign: SoftSignKey(key: try P256.Signing.PrivateKey(derRepresentation: data(bob["identitySignPriv"]))),
            dh: SoftDHKey(key: try P256.KeyAgreement.PrivateKey(derRepresentation: data(bob["identityDhPriv"])))
        )
        let spk = try P256.KeyAgreement.PrivateKey(derRepresentation: data(bob["signedPreKeyPriv"]))
        let msgs = pq["messages"]?.array ?? []
        let header = { (m: E2E3JSON) in E2E3P.Header(fields: m["header"]?.object ?? []) }
        var s = try E2E3P.receiveSession(identity, spk, nil, header(msgs[0]), pqSeed: seed)
        for m in msgs {
            let pt = try E2E3P.ratchetDecrypt(&s, header(m), try data(m["ciphertext"]), try data(m["iv"]))
            XCTAssertEqual(pt, m["plaintext"]?.string)
        }
    }

    func testHeaderAadIsJsonStringifyExact() throws {
        let h = E2E3P.Header(fields: try E2E3JSON.parse(#"{"dh":"a/b+c=","pn":0,"n":12,"ek":"x/y"}"#).object ?? [])
        XCTAssertEqual(String(data: h.aad, encoding: .utf8), #"{"dh":"a/b+c=","pn":0,"n":12,"ek":"x/y"}"#)
        let h2 = E2E3P.Header(fields: try E2E3JSON.parse(#"{"n":1,"dh":"q","pn":2}"#).object ?? [])
        XCTAssertEqual(String(data: h2.aad, encoding: .utf8), #"{"n":1,"dh":"q","pn":2}"#)
    }

    func testMaxCascadeIsNotARatchetEnvelope() {
        XCTAssertFalse(E2E3P.isRatchetEnvelope("[E2E3]a|b|c|d"))
        XCTAssertTrue(E2E3P.isRatchetEnvelope("[E2E3]a|b|c"))
    }

    // MARK: security code

    func testSecurityCodeMatchesReference() throws {
        let v = try json("server/src/security-code-vectors.json")
        func account(_ key: String) throws -> (String, [E2E3P.AccountDevice]) {
            let a = try XCTUnwrap(v[key])
            let devs = (a["devices"]?.array ?? []).map {
                E2E3P.AccountDevice(
                    deviceId: $0["deviceId"]?.string ?? "", publicKey: $0["publicKey"]?.string,
                    ikSign: $0["ikSign"]?.string, ikDh: $0["ikDh"]?.string
                )
            }
            return (try XCTUnwrap(a["username"]?.string), devs)
        }
        let (au, ad) = try account("alice")
        let (bu, bd) = try account("bob")
        let fpA = E2E3P.accountFingerprint(au, ad)
        let fpB = E2E3P.accountFingerprint(bu, bd)
        XCTAssertEqual(fpA, v["aliceFingerprint"]?.string)
        XCTAssertEqual(fpB, v["bobFingerprint"]?.string)
        XCTAssertEqual(E2E3P.securityCode(fpA, fpB), v["code"]?.string)
        XCTAssertEqual(E2E3P.securityCode(fpB, fpA), v["code"]?.string)
        let extra = ad + [E2E3P.AccountDevice(deviceId: "evil", publicKey: "X", ikSign: nil, ikDh: nil)]
        XCTAssertEqual(E2E3P.accountFingerprint(au, extra), v["aliceWithExtraDevice"]?.string)
        XCTAssertEqual(E2E3P.securityQr(from: au, to: bu, code: try XCTUnwrap(v["code"]?.string)), v["qr"]?.string)
        let scanned = try XCTUnwrap(E2E3P.parseSecurityQr(try XCTUnwrap(v["qr"]?.string)))
        XCTAssertEqual(scanned.from, "alice")
        XCTAssertEqual(scanned.to, "bob")
        XCTAssertNil(E2E3P.parseSecurityQr("alline-verify:1:a:b:123"))
    }

    // MARK: iOS → web

    func testWriteEnvelopeForWeb() throws {
        let v = try json("server/src/e2e3-vectors.json")
        let bob = try XCTUnwrap(v["bob"])
        let carol = E2E3P.Identity(
            sign: SoftSignKey(key: P256.Signing.PrivateKey()),
            dh: SoftDHKey(key: P256.KeyAgreement.PrivateKey())
        )
        let bundle = E2E3P.Bundle(
            identitySignPub: try data(bob["identitySignPub"]), identityDhPub: try data(bob["identityDhPub"]),
            signedPreKeyPub: try data(bob["signedPreKeyPub"]), signedPreKeySig: try data(bob["signedPreKeySig"]),
            oneTimePreKeyPub: try data(bob["oneTimePreKeyPub"]), oneTimePreKeyId: bob["oneTimePreKeyId"]?.string
        )
        let started = try E2E3P.initiateSession(carol, bundle)
        var recipients = [E2E3P.Recipient(deviceId: "bob-device-1", session: started.0, handshake: started.1)]
        let texts = ["from ios, 1", "from ios — ünïcödé ✓ 2", "3/3 + slashes/and=pad"]
        var out: [E2E3JSON] = []
        for t in texts {
            let wire = try E2E3P.sealEnvelope("carol-ios-1", &recipients, t, selfKey: nil)
            out.append(.object([("wire", .string(wire)), ("plaintext", .string(t))]))
        }
        let file = E2E3JSON.object([
            ("from", .string("carol-ios-1")), ("to", .string("bob-device-1")),
            ("carolIdentityDhPub", .string(E2E3P.b64(carol.dh.publicRaw))),
            ("messages", .array(out)),
        ])
        let dir = repo.appendingPathComponent("ios/build", isDirectory: true)
        try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        try Data(file.stringify().utf8).write(to: dir.appendingPathComponent("e2e3-ios-out.json"))
    }

    // MARK: iOS ↔ iOS through the manager

    private final class MemStore: E2E3Store {
        let id: E2E3P.Identity
        var spks: [P256.KeyAgreement.PrivateKey]
        let spkSig: Data
        var opks: [(String, P256.KeyAgreement.PrivateKey)] = []
        var sessions: [String: String] = [:]     // stored SERIALISED
        let selfK = SymmetricKey(size: .bits256)

        /// The store holding keys that came from the vector file, so the frozen
        /// forged envelope can be replayed against the identity it was built for.
        init(id: E2E3P.Identity, spk: P256.KeyAgreement.PrivateKey, spkSig: Data,
             opkId: String, opk: P256.KeyAgreement.PrivateKey) {
            self.id = id
            self.spks = [spk]
            self.spkSig = spkSig
            self.opks = [(opkId, opk)]
        }

        init() throws {
            id = E2E3P.Identity(sign: SoftSignKey(key: P256.Signing.PrivateKey()), dh: SoftDHKey(key: P256.KeyAgreement.PrivateKey()))
            let spk = P256.KeyAgreement.PrivateKey()
            spks = [spk]
            spkSig = try id.sign.sign(E2E3P.rawPub(spk))
            for n in 0..<5 { opks.append(("o\(n)", P256.KeyAgreement.PrivateKey())) }
        }
        func identity() throws -> E2E3P.Identity { id }
        func signedPreKeys() -> [P256.KeyAgreement.PrivateKey] { spks }
        func oneTimePreKey(_ i: String) -> P256.KeyAgreement.PrivateKey? { opks.first(where: { $0.0 == i })?.1 }
        func deleteOneTimePreKey(_ i: String) { opks.removeAll { $0.0 == i } }
        func load(_ peer: String) -> [E2E3P.SessionState] { sessions[peer].flatMap(E2E3P.statesFromJSON) ?? [] }
        func save(_ peer: String, _ states: [E2E3P.SessionState]) { sessions[peer] = E2E3P.statesToJSON(states) }
        func selfKey() -> SymmetricKey? { selfK }
        func bundle() -> E2E3P.Bundle {
            E2E3P.Bundle(
                identitySignPub: id.sign.publicRaw, identityDhPub: id.dh.publicRaw,
                signedPreKeyPub: E2E3P.rawPub(spks[0]), signedPreKeySig: spkSig,
                oneTimePreKeyPub: opks.first.map { E2E3P.rawPub($0.1) }, oneTimePreKeyId: opks.first?.0
            )
        }
    }

    /// The forged-identity vector from the reference: an envelope whose every
    /// byte is valid but whose handshake identity is not the one the key log
    /// states for the device it claims. Without the sender check it decrypts.
    func testForgedIdentityVectorRefused() throws {
        let v = try json("server/src/e2e3-vectors.json")
        let bob = try XCTUnwrap(v["bob"])
        let f = try XCTUnwrap(v["forgedIdentity"])
        let identity = E2E3P.Identity(
            sign: SoftSignKey(key: try P256.Signing.PrivateKey(derRepresentation: data(bob["identitySignPriv"]))),
            dh: SoftDHKey(key: try P256.KeyAgreement.PrivateKey(derRepresentation: data(bob["identityDhPriv"])))
        )
        let store = MemStore(
            id: identity,
            spk: try P256.KeyAgreement.PrivateKey(derRepresentation: data(bob["signedPreKeyPriv"])),
            spkSig: try data(bob["signedPreKeySig"]),
            opkId: try XCTUnwrap(bob["oneTimePreKeyId"]?.string),
            opk: try P256.KeyAgreement.PrivateKey(derRepresentation: data(bob["oneTimePreKeyPriv"])))

        let wire = try XCTUnwrap(f["wire"]?.string)
        let me = try XCTUnwrap(f["recipientDeviceId"]?.string)
        let sender = try XCTUnwrap(f["senderUsername"]?.string)
        let expected = PeerIdentity(dh: try XCTUnwrap(f["expectedIdentityDh"]?.string), sign: nil)

        XCTAssertThrowsError(try E2E3P.decryptMessage(store, me, sender, wire, expected)) { e in
            guard case E2E3Error.identityMismatch = e else { return XCTFail("wrong refusal, not a mismatch") }
        }
        XCTAssertTrue(store.sessions.isEmpty, "no session stored for the forged sender")
        XCTAssertEqual(store.opks.count, 1, "no one-time prekey consumed")

        // No verified identity at all must be the DISTINCT, retryable refusal.
        XCTAssertThrowsError(try E2E3P.decryptMessage(store, me, sender, wire, nil)) { e in
            guard case E2E3Error.identityUnknown = e else { return XCTFail("wrong refusal, not unknown") }
        }
        XCTAssertEqual(store.opks.count, 1)
        XCTAssertTrue(store.sessions.isEmpty)
    }

    func testConversationThroughManager() throws {
        let a = try MemStore(), b = try MemStore()
        // What the key log states for each device — what a receiver must be given.
        let ikA = PeerIdentity(dh: E2E3P.b64(a.id.dh.publicRaw), sign: E2E3P.b64(a.id.sign.publicRaw))
        let ikB = PeerIdentity(dh: E2E3P.b64(b.id.dh.publicRaw), sign: E2E3P.b64(b.id.sign.publicRaw))
        let toB = [E2E3P.Target(username: "bob", deviceId: "B", bundle: { b.bundle() })]
        let toA = [E2E3P.Target(username: "alice", deviceId: "A", bundle: { a.bundle() })]

        let m1 = try E2E3P.encryptMessage(a, "A", toB, "hello")
        XCTAssertEqual(try E2E3P.decryptMessage(b, "B", "alice", m1, ikA), "hello")
        XCTAssertEqual(try E2E3P.decryptMessage(a, "A", "alice", m1, nil), "hello", "self-copy")
        XCTAssertEqual(b.opks.count, 4, "one-time prekey consumed")

        for i in 0..<4 {
            let r = try E2E3P.encryptMessage(b, "B", toA, "b\(i)")
            XCTAssertEqual(try E2E3P.decryptMessage(a, "A", "bob", r, ikB), "b\(i)")
            let s = try E2E3P.encryptMessage(a, "A", toB, "a\(i)")
            XCTAssertEqual(try E2E3P.decryptMessage(b, "B", "alice", s, ikA), "a\(i)")
        }

        let burst = try (0..<4).map { try E2E3P.encryptMessage(a, "A", toB, "x\($0)") }
        for i in [2, 0, 3, 1] { XCTAssertEqual(try E2E3P.decryptMessage(b, "B", "alice", burst[i], ikA), "x\(i)") }

        XCTAssertThrowsError(try E2E3P.decryptMessage(b, "B", "alice", burst[0], ikA), "replay refused")
        let after = try E2E3P.encryptMessage(a, "A", toB, "still fine")
        XCTAssertEqual(try E2E3P.decryptMessage(b, "B", "alice", after, ikA), "still fine")

        // Forward secrecy: a stolen CURRENT session can't open an old message.
        let thief = try MemStore()
        thief.sessions["alice/A"] = b.sessions["alice/A"]
        XCTAssertThrowsError(try E2E3P.decryptMessage(thief, "B", "alice", m1, ikA))
    }

    func testTamperedHeaderRejected() throws {
        let a = try MemStore(), b = try MemStore()
        let ikA = PeerIdentity(dh: E2E3P.b64(a.id.dh.publicRaw), sign: E2E3P.b64(a.id.sign.publicRaw))
        let m = try E2E3P.encryptMessage(a, "A", [E2E3P.Target(username: "bob", deviceId: "B", bundle: { b.bundle() })], "secret")
        let p = try XCTUnwrap(E2E3P.parseEnvelope(m))
        var h = try XCTUnwrap(p.to["B"]).h.fields
        if let i = h.firstIndex(where: { $0.0 == "n" }) { h[i] = ("n", .int(5)) }
        let e = try XCTUnwrap(p.to["B"])
        let meta = E2E3JSON.object([("v", .int(1)), ("from", .string(p.from)), ("to", .object([
            ("B", .object([("h", .object(h)), ("k", .string(e.k)), ("i", .string(e.i))])),
        ]))])
        let parts = m.dropFirst(6).split(separator: "|").map(String.init)
        let forged = "[E2E3]" + E2E3P.b64(Data(meta.stringify().utf8)) + "|" + parts[1] + "|" + parts[2]
        XCTAssertThrowsError(try E2E3P.decryptMessage(b, "B", "alice", forged, ikA))
        XCTAssertEqual(try E2E3P.decryptMessage(b, "B", "alice", m, ikA), "secret")
    }
    /// A prekey message whose handshake names an identity the key log does not
    /// state for that device must be refused before any state is built.
    func testForgedSenderIdentityRejected() throws {
        let a = try MemStore(), b = try MemStore(), mallory = try MemStore()
        let ikA = PeerIdentity(dh: E2E3P.b64(a.id.dh.publicRaw), sign: E2E3P.b64(a.id.sign.publicRaw))

        // Mallory does a real handshake to Bob but puts Alice's device id on it.
        let (session, hs) = try E2E3P.initiateSession(mallory.id, b.bundle())
        var rs = [E2E3P.Recipient(deviceId: "B", session: session, handshake: hs)]
        let env = try E2E3P.sealEnvelope("A", &rs, "I am Alice", selfKey: nil)

        let opks = b.opks.count
        XCTAssertThrowsError(try E2E3P.decryptMessage(b, "B", "alice", env, ikA)) { e in
            guard case E2E3Error.identityMismatch = e else { return XCTFail("wrong refusal: \(e)") }
        }
        XCTAssertNil(b.sessions["alice/A"], "no session saved for the forged sender")
        XCTAssertEqual(b.opks.count, opks, "no one-time prekey consumed")

        // With no verified identity at all the refusal is a DIFFERENT one, so a
        // caller can tell "sync the log and retry" from "this is an attack".
        XCTAssertThrowsError(try E2E3P.decryptMessage(b, "B", "alice", env, nil)) { e in
            guard case E2E3Error.identityUnknown = e else { return XCTFail("wrong refusal: \(e)") }
        }
        XCTAssertEqual(b.opks.count, opks, "nothing consumed while the identity is unknown")

        // The genuine sender still gets through.
        let good = try E2E3P.encryptMessage(a, "A", [E2E3P.Target(username: "bob", deviceId: "B", bundle: { b.bundle() })], "hello")
        XCTAssertEqual(try E2E3P.decryptMessage(b, "B", "alice", good, ikA), "hello")
    }
}
