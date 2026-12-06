//
//  MultiAccountStore.swift
//  AllineChat
//
//  Port of Android's multi-account roster (BackdropComponents.kt:155-221) — up
//  to 3 signed-in identities on one device, each with its own bearer token, so
//  switching is a swap of the active pair rather than a re-login.
//
//  The roster lives in the Keychain, the same place the active session's token
//  does: these are credentials, and Android's own comment on why is the same
//  reason here — none of them may touch plaintext disk.
//

import Foundation
import Security

struct SavedAccount: Codable, Identifiable, Hashable {
    let user: User
    let token: String
    var id: String { user.username.lowercased() }
}

enum MultiAccountStore {
    static let maxAccounts = 3

    private static let service = "com.alline.chat.auth"
    private static let rosterAccount = "account_roster_v1"

    // MARK: - Roster

    static func accounts() -> [SavedAccount] {
        guard let data = readRosterData() else { return [] }
        return (try? JSONDecoder().decode([SavedAccount].self, from: data)) ?? []
    }

    private static func writeAccounts(_ list: [SavedAccount]) {
        guard let data = try? JSONEncoder().encode(list) else { return }
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: rosterAccount,
        ]
        SecItemDelete(query as CFDictionary)
        var add = query
        add[kSecValueData as String] = data
        add[kSecAttrAccessible as String] = kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly
        SecItemAdd(add as CFDictionary, nil)
    }

    private static func readRosterData() -> Data? {
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: rosterAccount,
            kSecReturnData as String: true,
            kSecMatchLimit as String: kSecMatchLimitOne,
        ]
        var result: CFTypeRef?
        guard SecItemCopyMatching(query as CFDictionary, &result) == errSecSuccess else { return nil }
        return result as? Data
    }

    /// Adds or refreshes an account. Signing back into a known account
    /// replaces its token. A new identity beyond the cap is silently dropped —
    /// the UI stops offering "Add account" at the cap, so this is only a
    /// backstop against a race.
    static func remember(user: User, token: String) {
        let existing = accounts()
        let without = existing.filter { $0.user.username.caseInsensitiveCompare(user.username) != .orderedSame }
        if without.count >= maxAccounts && without.count == existing.count { return }
        writeAccounts(without + [SavedAccount(user: user, token: token)])
    }

    static func forget(username: String) {
        writeAccounts(accounts().filter { $0.user.username.caseInsensitiveCompare(username) != .orderedSame })
    }

    static func clearAll() {
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: rosterAccount,
        ]
        SecItemDelete(query as CFDictionary)
    }
}
