//
//  AuthStorage.swift
//  AllineChat
//
//  Persists the auth token in the iOS Keychain and the user profile
//  in UserDefaults. UserDefaults is fine for the User struct (it's
//  public profile data); the token is sensitive and lives in Keychain.
//

import Foundation
import Security

enum AuthStorage {
    private static let service = "com.alline.chat.auth"
    private static let tokenAccount = "auth_token"
    private static let userKey = "saved_user_v1"

    // MARK: - Public API

    static func save(user: User, token: String) {
        storeToken(token)
        if let data = try? JSONEncoder().encode(user) {
            UserDefaults.standard.set(data, forKey: userKey)
        }
        // Every successful sign-in also joins the multi-account roster, so the
        // switcher lists it without a separate "add to switcher" step.
        MultiAccountStore.remember(user: user, token: token)
    }

    /// Makes a roster account the active session, WITHOUT touching the
    /// roster itself — switching neither adds nor drops anyone.
    static func switchTo(_ account: SavedAccount) {
        storeToken(account.token)
        if let data = try? JSONEncoder().encode(account.user) {
            UserDefaults.standard.set(data, forKey: userKey)
        }
        // The cached inbox/history/avatars on screen belong to whichever
        // account was active — they must not bleed into the one taking over.
        OfflineStore.clear()
        ImageDiskCache.clear()
        ImageMemoryCache.shared.removeAll()
    }

    /// Signs out of the current session but KEEPS the roster, so the login
    /// screen can add another identity without losing the ones already there.
    static func clearActiveOnly() {
        deleteToken()
        UserDefaults.standard.removeObject(forKey: userKey)
    }

    /// Full sign-out. Also drops THIS account from the multi-account roster
    /// but leaves the others intact — signing out of one identity shouldn't
    /// forget the rest, matching Android's `SessionManager.clear`.
    static func clear() {
        if let data = UserDefaults.standard.data(forKey: userKey),
           let user = try? JSONDecoder().decode(User.self, from: data) {
            MultiAccountStore.forget(username: user.username)
        }
        deleteToken()
        UserDefaults.standard.removeObject(forKey: userKey)
        // The cached inbox / histories / avatars belong to the account that
        // just left. Whoever signs in next must not see any of it.
        OfflineStore.clear()
        ImageDiskCache.clear()
        ImageMemoryCache.shared.removeAll()
        Task { @MainActor in
            StoryFeedState.shared.resetForSignOut()
            PrivacySettings.shared.clear()
            SecuritySettings.shared.clear()
            AgeVerificationState.shared.clear()
            FamilyState.shared.clear()
            SecretChatStore.shared.clear()
        }
    }

    /// Called from AllineChatApp.init(). If we have a valid stored
    /// session, push it into AppState so RootView jumps straight to
    /// HomeView without flashing the login screen.
    static func restore(into appState: AppState) {
        guard
            let token = loadToken(),
            let data = UserDefaults.standard.data(forKey: userKey),
            let user = try? JSONDecoder().decode(User.self, from: data)
        else { return }
        MediaAuth.shared.set(token)
        appState.session = .signedIn(user, token: token)
    }

    // MARK: - Keychain

    private static func storeToken(_ token: String) {
        // Image requests need this too — /images is gated and 403s without it.
        MediaAuth.shared.set(token)
        let data = Data(token.utf8)
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: tokenAccount,
        ]
        SecItemDelete(query as CFDictionary)
        var addQuery = query
        addQuery[kSecValueData as String] = data
        addQuery[kSecAttrAccessible as String] = kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly
        SecItemAdd(addQuery as CFDictionary, nil)
    }

    private static func loadToken() -> String? {
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: tokenAccount,
            kSecReturnData as String: true,
            kSecMatchLimit as String: kSecMatchLimitOne,
        ]
        var result: CFTypeRef?
        guard SecItemCopyMatching(query as CFDictionary, &result) == errSecSuccess,
              let data = result as? Data,
              let token = String(data: data, encoding: .utf8)
        else { return nil }
        return token
    }

    private static func deleteToken() {
        MediaAuth.shared.set(nil)
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: tokenAccount,
        ]
        SecItemDelete(query as CFDictionary)
    }
}
