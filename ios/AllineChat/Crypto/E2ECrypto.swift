//
//  E2ECrypto.swift
//  AllineChat
//
//  Swift port of Android's `E2EEncrypt` (E2EEncrypt.kt). Byte-for-byte
//  wire-compatible so iOS can decrypt Android's messages and Android can
//  decrypt iOS's.
//
//  Wire format (multi-device):
//    [E2E2]<ciphertextB64>|<ivB64>|<wrapMapB64>
//      ciphertext = AES-256-GCM(body)  ‖ 16-byte GCM tag   (Java appends the tag)
//      iv         = 12-byte GCM nonce
//      wrapMap    = base64( JSON { deviceId: rsaWrap(aesKey)B64, … } )
//
//  Legacy: [E2E]<ct>|<keyForPeer>|<keyForSelf>|<iv>
//
//  The AES key is RSA-OAEP-wrapped per device. CRITICAL: Android uses
//  OAEP with hash = SHA-256 but MGF1 = SHA-1 (E2EEncrypt.kt:57). Apple's
//  high-level SecKey OAEP algorithms always pair the hash and MGF1 digest,
//  so there is no built-in match. We therefore implement EME-OAEP
//  (PKCS#1 v2) by hand and run the modular exponentiation with the raw
//  RSA primitive (`.rsaEncryptionRaw`).
//

import Foundation
import CryptoKit
import Security

enum E2ECrypto {
    static let markerLegacy = "[E2E]"
    static let marker = "[E2E2]"

    static func isEncrypted(_ text: String?) -> Bool {
        guard let text else { return false }
        return text.hasPrefix(marker) || text.hasPrefix(markerLegacy) || E2E3P.isRatchetEnvelope(text)
    }

    // MARK: - Unified decrypt

    static func decrypt(_ text: String, ownDeviceId: String, ownPrivateKey: SecKey, isFromMe: Bool) -> String? {
        guard isEncrypted(text) else { return nil }
        if text.hasPrefix(marker) {
            return decryptE2E2(text, ownDeviceId: ownDeviceId, ownPrivateKey: ownPrivateKey)
        }
        return decryptLegacy(text, ownPrivateKey: ownPrivateKey, isFromMe: isFromMe)
    }

    /// Why did a decrypt fail? Distinguishes a trust problem (our device
    /// isn't in the sender's wrap map — they hadn't trusted us at send time)
    /// from a crypto problem (key/param mismatch). Logged, never shown.
    static func failureReason(_ text: String, ownDeviceId: String, hasPrivateKey: Bool) -> String {
        if !hasPrivateKey { return "no local private key" }
        guard text.hasPrefix(marker) else { return "legacy [E2E] envelope" }
        let parts = String(text.dropFirst(marker.count)).components(separatedBy: "|")
        guard parts.count >= 3,
              let wrapBytes = Data(base64Encoded: parts[2]),
              let wrapMap = (try? JSONSerialization.jsonObject(with: wrapBytes)) as? [String: String]
        else { return "malformed envelope" }
        if wrapMap[ownDeviceId] == nil {
            return "our device NOT in wrap map (\(wrapMap.count) recipients) — sender hadn't trusted this device"
        }
        return "wrapped key present but unwrap failed (RSA/AES key or param mismatch)"
    }

    // MARK: - [E2E2] multi-wrap

    static func encryptForDevices(
        plaintext: String,
        recipientDevices: [(deviceId: String, publicKey: SecKey)],
        ownDevices: [(deviceId: String, publicKey: SecKey)]
    ) -> String? {
        let aesKey = symmetricKeyBytes(32)
        let iv = symmetricKeyBytes(12)
        guard let ciphertext = aesGCMSeal(Data(plaintext.utf8), key: aesKey, iv: iv) else { return nil }

        var wrapMap: [String: String] = [:]
        var seen = Set<String>()
        for (deviceId, pub) in recipientDevices + ownDevices {
            guard seen.insert(deviceId).inserted else { continue }
            guard let wrapped = rsaOAEPEncrypt(aesKey, publicKey: pub) else { return nil }
            wrapMap[deviceId] = wrapped.base64EncodedString()
        }
        guard
            let wrapJson = try? JSONSerialization.data(withJSONObject: wrapMap),
            !wrapMap.isEmpty
        else { return nil }

        return marker
            + ciphertext.base64EncodedString() + "|"
            + iv.base64EncodedString() + "|"
            + wrapJson.base64EncodedString()
    }

    static func decryptE2E2(_ text: String, ownDeviceId: String, ownPrivateKey: SecKey) -> String? {
        guard text.hasPrefix(marker) else { return nil }
        let parts = String(text.dropFirst(marker.count)).components(separatedBy: "|")
        guard parts.count >= 3,
              let ciphertext = Data(base64Encoded: parts[0]),
              let iv = Data(base64Encoded: parts[1]),
              let wrapBytes = Data(base64Encoded: parts[2]),
              let wrapMap = (try? JSONSerialization.jsonObject(with: wrapBytes)) as? [String: String],
              let wrappedB64 = wrapMap[ownDeviceId], !wrappedB64.isEmpty,
              let wrapped = Data(base64Encoded: wrappedB64),
              let aesKey = rsaOAEPDecrypt(wrapped, privateKey: ownPrivateKey),
              let plain = aesGCMOpen(ciphertext, key: aesKey, iv: iv)
        else { return nil }
        return String(data: plain, encoding: .utf8)
    }

    // MARK: - Legacy [E2E]

    static func decryptLegacy(_ text: String, ownPrivateKey: SecKey, isFromMe: Bool) -> String? {
        guard text.hasPrefix(markerLegacy) else { return nil }
        let parts = String(text.dropFirst(markerLegacy.count)).components(separatedBy: "|")
        guard parts.count >= 4,
              let ciphertext = Data(base64Encoded: parts[0]),
              let keyBlob = Data(base64Encoded: parts[isFromMe ? 2 : 1]),
              let iv = Data(base64Encoded: parts[3]),
              let aesKey = rsaOAEPDecrypt(keyBlob, privateKey: ownPrivateKey),
              let plain = aesGCMOpen(ciphertext, key: aesKey, iv: iv)
        else { return nil }
        return String(data: plain, encoding: .utf8)
    }

    // MARK: - AES-256-GCM (Java packs ciphertext‖tag; iv is separate)

    private static func aesGCMSeal(_ plaintext: Data, key: Data, iv: Data) -> Data? {
        guard let nonce = try? AES.GCM.Nonce(data: iv),
              let box = try? AES.GCM.seal(plaintext, using: SymmetricKey(data: key), nonce: nonce)
        else { return nil }
        return box.ciphertext + box.tag
    }

    private static func aesGCMOpen(_ ciphertextAndTag: Data, key: Data, iv: Data) -> Data? {
        guard ciphertextAndTag.count >= 16 else { return nil }
        let ct = ciphertextAndTag.prefix(ciphertextAndTag.count - 16)
        let tag = ciphertextAndTag.suffix(16)
        guard let nonce = try? AES.GCM.Nonce(data: iv),
              let box = try? AES.GCM.SealedBox(nonce: nonce, ciphertext: ct, tag: tag)
        else { return nil }
        return try? AES.GCM.open(box, using: SymmetricKey(data: key))
    }

    // MARK: - RSA-OAEP(SHA-256, MGF1-SHA1) over raw RSA

    static func rsaOAEPEncrypt(_ message: Data, publicKey: SecKey) -> Data? {
        let k = SecKeyGetBlockSize(publicKey)            // modulus bytes (256 for 2048-bit)
        guard let em = oaepEncode(message: message, k: k) else { return nil }
        var error: Unmanaged<CFError>?
        guard let out = SecKeyCreateEncryptedData(publicKey, .rsaEncryptionRaw, em as CFData, &error) else {
            return nil
        }
        return out as Data
    }

    static func rsaOAEPDecrypt(_ wrapped: Data, privateKey: SecKey) -> Data? {
        let k = SecKeyGetBlockSize(privateKey)
        var error: Unmanaged<CFError>?
        guard let emRaw = SecKeyCreateDecryptedData(privateKey, .rsaEncryptionRaw, wrapped as CFData, &error) else {
            return nil
        }
        // Raw RSA may drop leading zero bytes; OAEP expects a k-byte EM
        // beginning with 0x00. Left-pad back to k.
        var em = emRaw as Data
        if em.count < k { em = Data(repeating: 0, count: k - em.count) + em }
        return oaepDecode(em: em, k: k)
    }

    // EME-OAEP encode. hash = SHA-256 (hLen 32), MGF1 = SHA-1.
    private static func oaepEncode(message m: Data, k: Int) -> Data? {
        let hLen = 32
        guard m.count <= k - 2 * hLen - 2 else { return nil }
        let lHash = Data(SHA256.hash(data: Data()))                    // SHA-256("")
        let psLen = k - m.count - 2 * hLen - 2
        var db = Data()
        db.append(lHash)
        db.append(Data(repeating: 0, count: psLen))
        db.append(0x01)
        db.append(m)                                                   // DB len = k - hLen - 1
        let seed = symmetricKeyBytes(hLen)
        let dbMask = mgf1(seed: seed, length: k - hLen - 1)
        let maskedDB = xor(db, dbMask)
        let seedMask = mgf1(seed: maskedDB, length: hLen)
        let maskedSeed = xor(seed, seedMask)
        var em = Data([0x00])
        em.append(maskedSeed)
        em.append(maskedDB)
        return em                                                      // len k
    }

    private static func oaepDecode(em: Data, k: Int) -> Data? {
        let hLen = 32
        guard em.count == k, em.first == 0x00 else { return nil }
        let bytes = [UInt8](em)
        let maskedSeed = Data(bytes[1..<(1 + hLen)])
        let maskedDB = Data(bytes[(1 + hLen)..<k])
        let seedMask = mgf1(seed: maskedDB, length: hLen)
        let seed = xor(maskedSeed, seedMask)
        let dbMask = mgf1(seed: seed, length: k - hLen - 1)
        let db = xor(maskedDB, dbMask)
        let lHash = Data(SHA256.hash(data: Data()))
        let dbBytes = [UInt8](db)
        guard Data(dbBytes[0..<hLen]) == lHash else { return nil }
        // Skip PS zeros, expect a 0x01 separator, then the message.
        var i = hLen
        while i < dbBytes.count, dbBytes[i] == 0x00 { i += 1 }
        guard i < dbBytes.count, dbBytes[i] == 0x01 else { return nil }
        return Data(dbBytes[(i + 1)...])
    }

    // MGF1 with SHA-1 (mgfHLen 20).
    private static func mgf1(seed: Data, length: Int) -> Data {
        var out = Data()
        var counter: UInt32 = 0
        while out.count < length {
            var c = Data()
            c.append(UInt8((counter >> 24) & 0xff))
            c.append(UInt8((counter >> 16) & 0xff))
            c.append(UInt8((counter >> 8) & 0xff))
            c.append(UInt8(counter & 0xff))
            out.append(Data(Insecure.SHA1.hash(data: seed + c)))
            counter += 1
        }
        return out.prefix(length)
    }

    private static func xor(_ a: Data, _ b: Data) -> Data {
        let ab = [UInt8](a), bb = [UInt8](b)
        let n = min(ab.count, bb.count)
        var out = [UInt8](repeating: 0, count: n)
        for i in 0..<n { out[i] = ab[i] ^ bb[i] }
        return Data(out)
    }

    private static func symmetricKeyBytes(_ count: Int) -> Data {
        var bytes = [UInt8](repeating: 0, count: count)
        _ = SecRandomCopyBytes(kSecRandomDefault, count, &bytes)
        return Data(bytes)
    }

    // MARK: - Key encoding (SPKI ⇄ SecKey)

    /// Build a public `SecKey` from an X.509 SubjectPublicKeyInfo base64
    /// string (what Android publishes — `PublicKey.encoded`).
    static func publicKey(fromSPKIBase64 b64: String) -> SecKey? {
        guard let spki = Data(base64Encoded: b64),
              let pkcs1 = pkcs1(fromSPKI: spki) else { return nil }
        let attrs: [String: Any] = [
            kSecAttrKeyType as String: kSecAttrKeyTypeRSA,
            kSecAttrKeyClass as String: kSecAttrKeyClassPublic,
        ]
        return SecKeyCreateWithData(pkcs1 as CFData, attrs as CFDictionary, nil)
    }

    /// Encode a public `SecKey` as X.509 SPKI base64 (so Android's
    /// `X509EncodedKeySpec` accepts it).
    static func spkiBase64(from publicKey: SecKey) -> String? {
        guard let pkcs1 = SecKeyCopyExternalRepresentation(publicKey, nil) as Data? else { return nil }
        return spki(fromPKCS1: pkcs1).base64EncodedString()
    }

    /// 6-digit SAS over SHA-256 of the SPKI bytes — matches Android's
    /// `fingerprintSAS` for the device-approval comparison.
    static func fingerprintSAS(spkiBase64 b64: String) -> String? {
        guard let raw = Data(base64Encoded: b64) else { return nil }
        let d = [UInt8](SHA256.hash(data: raw))
        let n = (UInt64(d[0]) << 24) | (UInt64(d[1]) << 16) | (UInt64(d[2]) << 8) | UInt64(d[3])
        return String(format: "%06d", n % 1_000_000)
    }

    // MARK: - DER (SPKI ⇄ PKCS#1)

    /// Extract the inner PKCS#1 RSAPublicKey from an SPKI structure:
    /// SEQUENCE { AlgorithmIdentifier SEQUENCE, BIT STRING { RSAPublicKey } }
    private static func pkcs1(fromSPKI der: Data) -> Data? {
        var p = 0
        let b = [UInt8](der)
        func len() -> Int? {
            guard p < b.count else { return nil }
            let first = b[p]; p += 1
            if first & 0x80 == 0 { return Int(first) }
            let n = Int(first & 0x7f)
            guard n > 0, p + n <= b.count else { return nil }
            var v = 0
            for _ in 0..<n { v = (v << 8) | Int(b[p]); p += 1 }
            return v
        }
        guard p < b.count, b[p] == 0x30 else { return nil }; p += 1   // outer SEQUENCE
        _ = len()
        guard p < b.count, b[p] == 0x30 else { return nil }; p += 1   // AlgorithmIdentifier SEQUENCE
        guard let algLen = len() else { return nil }
        p += algLen                                                   // skip algorithm id
        guard p < b.count, b[p] == 0x03 else { return nil }; p += 1   // BIT STRING
        guard let bitLen = len(), p < b.count else { return nil }
        // First content byte of BIT STRING is the unused-bits count (0x00).
        guard b[p] == 0x00 else { return nil }
        let start = p + 1
        let end = p + bitLen
        guard end <= b.count else { return nil }
        return Data(b[start..<end])
    }

    /// Wrap a PKCS#1 RSAPublicKey in the SPKI algorithm-identifier header.
    private static func spki(fromPKCS1 pkcs1: Data) -> Data {
        // AlgorithmIdentifier for rsaEncryption: SEQUENCE { OID, NULL }
        let algId: [UInt8] = [
            0x30, 0x0d, 0x06, 0x09, 0x2a, 0x86, 0x48, 0x86,
            0xf7, 0x0d, 0x01, 0x01, 0x01, 0x05, 0x00,
        ]
        var bitString = Data([0x03])
        bitString.append(derLength(pkcs1.count + 1))
        bitString.append(0x00)                                       // unused bits
        bitString.append(pkcs1)

        var body = Data(algId)
        body.append(bitString)

        var out = Data([0x30])
        out.append(derLength(body.count))
        out.append(body)
        return out
    }

    private static func derLength(_ n: Int) -> Data {
        if n < 0x80 { return Data([UInt8(n)]) }
        var len = n
        var bytes = [UInt8]()
        while len > 0 { bytes.insert(UInt8(len & 0xff), at: 0); len >>= 8 }
        return Data([UInt8(0x80 | bytes.count)] + bytes)
    }
}
