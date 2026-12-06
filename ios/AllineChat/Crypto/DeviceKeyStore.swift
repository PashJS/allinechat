//
//  DeviceKeyStore.swift
//  AllineChat
//
//  This install's RSA-2048 identity for E2E — the iOS counterpart to
//  Android's CryptoKeyStore. The private key lives in the Keychain (never
//  leaves the device); the deviceId is a stable per-install UUID.
//
//  The public key is published to the server as X.509 SPKI base64 (the
//  same encoding Android's `PublicKey.encoded` produces) so peers can wrap
//  message keys to us, and challenge signatures use SHA-256/PKCS#1 v1.5 —
//  matching Android's "SHA256withRSA".
//

import Foundation
import Security

enum DeviceKeyStore {
    private static let keyTag = "com.alline.chat.e2e.devicekey".data(using: .utf8)!
    private static let deviceIdKey = "alline_e2e_device_id"

    /// Stable random id for this install (new on reinstall / data clear).
    static var deviceId: String {
        if let id = UserDefaults.standard.string(forKey: deviceIdKey) { return id }
        let id = UUID().uuidString
        UserDefaults.standard.set(id, forKey: deviceIdKey)
        return id
    }

    static func privateKey() -> SecKey? {
        load() ?? generate()
    }

    static func publicKey() -> SecKey? {
        guard let priv = privateKey() else { return nil }
        return SecKeyCopyPublicKey(priv)
    }

    /// X.509 SPKI base64 — what we publish + what Android decodes.
    static func publicKeySPKIBase64() -> String? {
        guard let pub = publicKey() else { return nil }
        return E2ECrypto.spkiBase64(from: pub)
    }

    /// Sign a base64 server nonce with SHA-256/PKCS#1 v1.5 (== Android's
    /// "SHA256withRSA"). Returns the signature base64.
    static func signChallenge(_ nonceB64: String) -> String? {
        guard let priv = privateKey(), let nonce = Data(base64Encoded: nonceB64) else { return nil }
        var error: Unmanaged<CFError>?
        guard let sig = SecKeyCreateSignature(
            priv, .rsaSignatureMessagePKCS1v15SHA256, nonce as CFData, &error
        ) else { return nil }
        return (sig as Data).base64EncodedString()
    }

    static func ownFingerprint() -> String? {
        guard let spki = publicKeySPKIBase64() else { return nil }
        return E2ECrypto.fingerprintSAS(spkiBase64: spki)
    }

    // MARK: - Keychain

    private static func load() -> SecKey? {
        let query: [String: Any] = [
            kSecClass as String: kSecClassKey,
            kSecAttrApplicationTag as String: keyTag,
            kSecAttrKeyType as String: kSecAttrKeyTypeRSA,
            kSecReturnRef as String: true,
        ]
        var item: CFTypeRef?
        guard SecItemCopyMatching(query as CFDictionary, &item) == errSecSuccess else { return nil }
        // Force-cast is safe: kSecReturnRef on a key class returns a SecKey.
        return (item as! SecKey)
    }

    private static func generate() -> SecKey? {
        let attrs: [String: Any] = [
            kSecAttrKeyType as String: kSecAttrKeyTypeRSA,
            kSecAttrKeySizeInBits as String: 2048,
            kSecPrivateKeyAttrs as String: [
                kSecAttrIsPermanent as String: true,
                kSecAttrApplicationTag as String: keyTag,
            ],
        ]
        var error: Unmanaged<CFError>?
        return SecKeyCreateRandomKey(attrs as CFDictionary, &error)
    }
}
